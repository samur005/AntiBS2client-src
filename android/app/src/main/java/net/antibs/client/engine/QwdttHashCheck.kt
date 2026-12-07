package net.antibs.client.engine

import android.annotation.SuppressLint
import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * «Проверить хеши» (Ядра и протоколы → qWDTT): for every VK call hash, the bundled Go core runs
 * `-check-hashes` — it joins the call and asks VK/OK for TURN credentials exactly as a real connection
 * would, then prints `HASH_CHECK|<n>|<hash>|<status>|<message>`. Credentials themselves are never printed
 * (the core reports only the TURN URL count) and we scrub long tokens from messages anyway.
 *
 * Auth used for the check:
 *  - VK Teams (default) / anonymous: anonymous VK Calls guest joins the call by its hash.
 *    Note: in VK Teams mode the tunnel itself does not use these hashes (it creates its own Teams call);
 *    they matter for VK аккаунт mode, older profiles and the subscription fallback.
 *  - VK аккаунт: the core asks for creds over stdin; we answer with [net.antibs.client.vk.VkAccountTurn.join].
 *  - MAX: hashes are not used; [checkMax] verifies the MAX session can obtain TURN instead.
 */
object QwdttHashCheck {
    enum class Status { OK, DEAD, AUTH, CAPTCHA, LIMITED, NETWORK, INVALID, ERROR }

    data class Result(val hash: String, val status: Status, val reason: String = "") {
        val label: String get() = label(status)
        /** Hash shortened for display: first 8 + last 4 characters. */
        val short: String get() = if (hash.length <= 14) hash else hash.take(8) + "…" + hash.takeLast(4)
    }

    fun label(s: Status): String = when (s) {
        Status.OK -> "рабочий"
        Status.DEAD -> "звонок завершён/не найден"
        Status.AUTH -> "ошибка авторизации"
        Status.CAPTCHA -> "VK просит капчу"
        Status.LIMITED -> "VK ограничил запросы"
        Status.NETWORK -> "сетевая ошибка"
        Status.INVALID -> "неверный формат хеша"
        Status.ERROR -> "ошибка"
    }

    private val tsPrefix = Regex("^\\d{4}/\\d{2}/\\d{2}\\s\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?\\s")
    private val longToken = Regex("[A-Za-z0-9_\\-]{24,}")

    fun scrub(text: String): String = longToken.replace(text, "<…>").take(160)

    /** Unique hashes from the field (comma/space separated) and optionally from subscription profiles. */
    fun collect(field: String, subscription: List<String> = emptyList()): List<String> =
        (field.split(Regex("[,;\\s]+")) + subscription).map { it.trim() }.filter { it.isNotEmpty() }
            .map { net.antibs.client.vk.VkHash.fromJoinLink(it) ?: it }.distinct()

    /** Map the core's status word (+ message) to a [Status]. */
    fun classify(status: String, message: String): Status {
        val m = message.lowercase()
        return when (status.trim().lowercase()) {
            "ok" -> Status.OK
            "dead" -> Status.DEAD
            "captcha" -> Status.CAPTCHA
            "limited" -> Status.LIMITED
            "network" -> Status.NETWORK
            else -> when {
                m.contains("auth") || m.contains("token") || m.contains("unavailable for link") || m.contains("авториз") ||
                    m.contains("access denied") || m.contains("error_code:5") -> Status.AUTH
                m.contains("not found") || m.contains("закрыт") -> Status.DEAD
                else -> Status.ERROR
            }
        }
    }

    /** Parse one `HASH_CHECK|n|hash|status|message` line, null for anything else. */
    fun parseLine(raw: String): Result? {
        val line = raw.replace(tsPrefix, "").trim()
        if (!line.startsWith("HASH_CHECK|")) return null
        val parts = line.removePrefix("HASH_CHECK|").split("|", limit = 4)
        if (parts.size < 3) return null
        val hash = parts[1].trim()
        val status = parts[2]
        val msg = parts.getOrNull(3).orEmpty()
        val st = classify(status, msg)
        val reason = if (st == Status.OK) msg.replace(Regex("TURN urls=(\\d+)"), "TURN выдан, адресов: $1") else scrub(msg)
        return Result(hash, st, reason)
    }

    fun args(bin: String, hashes: List<String>, auth: String, dns: String, deviceId: String): List<String> {
        val mode = if (QwdttOptions.normalizeAuth(auth) == QwdttOptions.AUTH_ACCOUNT) "account" else "anonymous"
        return listOf(
            bin, "-check-hashes",
            "-vk", hashes.joinToString(","),
            "-vk-auth", mode,
            "-vk-anon-path", "vkcalls",
            "-captcha-mode", "auto",
            "-device-id", deviceId,
            "-go-dns", dns,
        )
    }

    /** Blocking. [onResult] is called for each hash as soon as it is checked. */
    @SuppressLint("HardwareIds")
    fun run(ctx: Context, hashes: List<String>, auth: String, dns: String, onResult: (Result) -> Unit = {}): List<Result> {
        val out = mutableListOf<Result>()
        val valid = hashes.filter { net.antibs.client.vk.VkHash.isValid(it) }
        hashes.filterNot { net.antibs.client.vk.VkHash.isValid(it) }.forEach {
            Result(it, Status.INVALID, "нужно ≥${net.antibs.client.vk.VkHash.MIN_LEN} символов: буквы, цифры, _ и -").also { r -> out += r; onResult(r) }
        }
        if (valid.isEmpty()) return out
        val mode = QwdttOptions.normalizeAuth(auth)
        if (mode == QwdttOptions.AUTH_ACCOUNT) {
            val acc = net.antibs.client.vk.VkAccountStore.get(ctx).snapshot()
            if (acc == null || acc.expired(System.currentTimeMillis())) {
                valid.forEach { Result(it, Status.AUTH, "аккаунт VK не привязан или токен истёк").also { r -> out += r; onResult(r) } }
                return out
            }
        }
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libqwdtt.so")
        if (!bin.exists()) {
            valid.forEach { Result(it, Status.ERROR, "нет ядра qWDTT").also { r -> out += r; onResult(r) } }
            return out
        }
        val deviceId = android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: "unknown"
        val pb = ProcessBuilder(args(bin.absolutePath, valid, mode, dns, deviceId)).directory(ctx.filesDir).redirectErrorStream(true)
        pb.environment()["LD_LIBRARY_PATH"] = ctx.applicationInfo.nativeLibraryDir
        val p = try { pb.start() } catch (e: Exception) {
            valid.forEach { Result(it, Status.ERROR, scrub(e.message.orEmpty())).also { r -> out += r; onResult(r) } }
            return out
        }
        val seen = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val reader = thread(name = "qwdtt-hashcheck", isDaemon = true) {
            try {
                p.inputStream.bufferedReader().forEachLine { l ->
                    val line = l.replace(tsPrefix, "")
                    when {
                        line.startsWith("HASH_CHECK|") -> parseLine(line)?.let { r ->
                            synchronized(out) { out += r }; seen += r.hash; onResult(r)
                        }
                        // Never pop a captcha window for a check: decline, the hash is reported as «капча».
                        line.startsWith("CAPTCHA_SOLVE|") -> try { p.outputStream.apply { write("CAPTCHA_RESULT|error:check\n".toByteArray()); flush() } } catch (_: Exception) {}
                        line.startsWith("VK_AUTH_REQUIRED|") -> {
                            val h = line.removePrefix("VK_AUTH_REQUIRED|").trim()
                            thread(isDaemon = true) { QwdttPing.supplyCreds(ctx, mode, h, p) }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        val limitMs = (valid.size * 95_000L).coerceAtMost(10 * 60_000L)
        try {
            if (!p.waitFor(limitMs, TimeUnit.MILLISECONDS)) { p.destroy(); if (!p.waitFor(500, TimeUnit.MILLISECONDS)) p.destroyForcibly() }
        } catch (_: InterruptedException) { p.destroyForcibly(); Thread.currentThread().interrupt() }
        reader.join(1000)
        valid.filterNot { it in seen }.forEach { Result(it, Status.NETWORK, "проверка не завершилась за отведённое время").also { r -> synchronized(out) { out += r }; onResult(r) } }
        return synchronized(out) { out.toList() }
    }

    /** MAX mode: hashes are not used; check that the MAX session yields TURN credentials (not shown). */
    fun checkMax(ctx: Context): Result = try {
        val c = net.antibs.client.vk.MaxTurn.credentials(ctx)
        Result("MAX", Status.OK, "TURN выдан, адресов: ${c.urls.size}")
    } catch (e: net.antibs.client.vk.MaxSessionExpired) {
        Result("MAX", Status.AUTH, scrub(e.message.orEmpty()))
    } catch (e: Exception) {
        Result("MAX", if (e is java.io.IOException) Status.NETWORK else Status.ERROR, scrub(e.message.orEmpty()))
    }
}
