package net.antibs.client.engine

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import net.antibs.client.data.QwdttProfile
import net.antibs.client.data.WgConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStreamWriter
import java.security.SecureRandom
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * qWDTT engine: runs the qWDTT Go client (SpaceNeuroX/proxy-turn-vk-android go_client, GPL-3.0) as a child
 * process in "-mode vpn". The client fetches VK TURN credentials, builds DTLS/RTP-obfuscated TURN tunnels to the
 * qWDTT server and exposes a local UDP endpoint (127.0.0.1:<port>) for WireGuard. It prints the WireGuard
 * [Interface]/[Peer] config it received from the server inside a ╔══ WireGuard ══╗ … ╚═╝ box. We then feed that
 * WireGuard config into Xray's wireguard outbound so the same TUN → hev-socks5-tunnel → Xray path is used.
 */
class QwdttEngine(
    private val ctx: Context,
    private val profile: QwdttProfile,
    private val globalHashes: String,
    private val dns: String,
    private val obfs: String,
    private val turnTcp: Boolean,
    private val authMode: String = QwdttOptions.AUTH_TEAMS,
    private val globalWorkers: Int = 9,
    private val onWgConfig: (WgConfig) -> Unit,
    private val onFatal: (String) -> Unit,
) {
    private var process: Process? = null
    private var stdin: OutputStreamWriter? = null
    @Volatile private var stopped = false

    /**
     * Hashes for this launch: link → Settings (global) → hashes saved with the linked VK account.
     * Subscriptions from the panel carry no `hashes` when the panel has none; with a linked account we
     * then create one call ourselves instead of failing.
     */
    fun hashes(): List<String> {
        val own = hashesOf(profile, globalHashes)
        if (own.isNotEmpty()) return own
        val store = net.antibs.client.vk.VkAccountStore.get(ctx)
        val saved = hashesOf(profile, globalHashes, store.hashListRaw())
        if (saved.isNotEmpty()) return saved
        if (!accountAuth()) return emptyList()
        return try {
            val token = store.token() ?: return emptyList()
            val h = net.antibs.client.vk.VkAccountTurn.generateHash(token)
            store.addHash(h)
            VpnState.log("[qWDTT] в профиле нет VK-хеша — создан звонок через привязанный аккаунт")
            listOf(h.hash)
        } catch (e: Exception) {
            VpnState.log("[qWDTT] не удалось создать хеш через аккаунт VK: ${net.antibs.client.vk.VkAccountTurn.scrub(e.message.orEmpty())}")
            emptyList()
        }
    }

    fun accountAuth(): Boolean {
        val acc = net.antibs.client.vk.VkAccountStore.get(ctx).snapshot()
        return acc != null && !acc.expired(System.currentTimeMillis()) && !net.antibs.client.vk.VkAccountStore.get(ctx).token().isNullOrBlank()
    }

    @SuppressLint("HardwareIds")
    fun start() {
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libqwdtt.so")
        if (!bin.exists()) throw IllegalStateException("qWDTT binary missing: ${bin.absolutePath}")
        val auth = QwdttOptions.normalizeAuth(authMode)
        val teams = auth == QwdttOptions.AUTH_TEAMS
        val selfCall = QwdttOptions.selfCall(auth)
        val hs = QwdttOptions.placeholder(auth)?.let { listOf(it) } ?: hashes()
        if (!selfCall && hs.isEmpty()) throw IllegalStateException("Нет VK-хешей: в подписке их нет. Войдите в VK в Ядра и протоколы → qWDTT (хеш создастся сам) или укажите хеши вручную")
        if (auth == QwdttOptions.AUTH_ACCOUNT && !accountAuth()) {
            throw IllegalStateException("Режим «VK аккаунт»: привяжите аккаунт VK в Ядра и протоколы → qWDTT")
        }
        if (auth == QwdttOptions.AUTH_MAX) {
            val max = net.antibs.client.vk.MaxAccountStore.get(ctx).snapshot()
            if (!max.bound) throw IllegalStateException("Режим «MAX»: войдите в MAX в Ядра и протоколы → qWDTT → Аккаунт MAX")
            if (!max.ready) throw IllegalStateException("Режим «MAX»: сессия MAX устарела — войдите заново в Ядра и протоколы → qWDTT")
        }
        if (profile.password.isBlank()) throw IllegalStateException("В профиле qWDTT нет пароля")
        writeCaptchaProfile()
        val deviceId = android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: "unknown"
        val workers = workersFor(QwdttOptions.effectiveWorkers(profile.workers, globalWorkers, auth), hs.size, auth == QwdttOptions.AUTH_ACCOUNT, selfCall)
        val cmd = commandArgs(bin.absolutePath, profile.peer, hs, workers, profile.port, deviceId, profile.password, dns, obfs, turnTcp, auth, File(ctx.filesDir, "teams_creds.json").absolutePath)
        VpnState.log("[qWDTT] запуск: peer=${profile.peer} hashes=${hs.size} workers=$workers port=${profile.port} auth=$auth dns=$dns obfs=$obfs")
        val pb = ProcessBuilder(cmd).directory(ctx.filesDir).redirectErrorStream(true)
        pb.environment()["LD_LIBRARY_PATH"] = ctx.applicationInfo.nativeLibraryDir
        val p = pb.start()
        process = p
        stdin = OutputStreamWriter(p.outputStream)
        thread(name = "qwdtt-log", isDaemon = true) { readLoop(p) }
    }

    private fun readLoop(p: Process) {
        var collecting = false
        val cfg = StringBuilder()
        var lastCfg: String? = null
        try {
            p.inputStream.bufferedReader().forEachLine { raw ->
                val line = raw.replace(Regex("^\\d{4}/\\d{2}/\\d{2}\\s\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?\\s"), "")
                when {
                    line.contains("╔") && line.contains("WireGuard") -> { collecting = true; cfg.clear() }
                    collecting && line.contains("╚") -> {
                        collecting = false
                        val text = cfg.toString()
                        val wg = WgConfig.parse(text)
                        if (wg == null) VpnState.log("[qWDTT] не удалось разобрать WireGuard-конфиг")
                        else if (text != lastCfg) { lastCfg = text; VpnState.log("[qWDTT] получен WireGuard-конфиг (${wg.addresses.joinToString()}, MTU ${wg.mtu})"); onWgConfig(wg) }
                    }
                    collecting -> cfg.appendLine(line.replace("║", "").trim())
                    line.startsWith("CAPTCHA_SOLVE|") -> {
                        val parts = line.removePrefix("CAPTCHA_SOLVE|").split("|")
                        val uri = parts.getOrNull(1).orEmpty()
                        VpnState.log("[qWDTT] VK запросил капчу — откройте уведомление/приложение, чтобы решить")
                        if (uri.isNotEmpty()) { VpnState.setCaptcha(uri); notifyCaptcha(uri) } else submitCaptcha("error:no uri")
                    }
                    line.startsWith("VK_AUTH_REQUIRED|") -> {
                        val hash = line.removePrefix("VK_AUTH_REQUIRED|").trim()
                        if (QwdttOptions.normalizeAuth(authMode) == QwdttOptions.AUTH_MAX) {
                            VpnState.log("[qWDTT] запрошены учётные данные TURN через MAX")
                            thread(name = "qwdtt-max-turn", isDaemon = true) { supplyMaxTurn(hash) }
                        } else {
                            VpnState.log("[qWDTT] запрошены учётные данные аккаунта VK для TURN")
                            thread(name = "qwdtt-vk-turn", isDaemon = true) { supplyAccountTurn(hash) }
                        }
                    }
                    line.contains("FATAL_AUTH") -> { VpnState.log(line); onFatal("qWDTT: ошибка авторизации (пароль/срок/устройство)") }
                    else -> if (!line.contains("STATS|") && line.isNotBlank()) VpnState.log("[qWDTT] ${redactLog(line).take(300)}")
                }
            }
        } catch (_: Exception) {
        }
        val code = try { p.waitFor() } catch (_: Exception) { -1 }
        if (!stopped) onFatal("qWDTT клиент завершился (код $code)")
    }

    private fun notifyCaptcha(uri: String) {
        try {
            val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
            nm.createNotificationChannel(android.app.NotificationChannel("antibs_captcha", "VK captcha", android.app.NotificationManager.IMPORTANCE_HIGH))
            val i = android.content.Intent(ctx, net.antibs.client.vk.CaptchaActivity::class.java)
                .putExtra("uri", uri).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = android.app.PendingIntent.getActivity(ctx, 7, i, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            val n = android.app.Notification.Builder(ctx, "antibs_captcha")
                .setSmallIcon(net.antibs.client.R.drawable.ic_stat_vpn)
                .setContentTitle("qWDTT: VK просит капчу")
                .setContentText("Нажмите, чтобы подтвердить, что вы не робот")
                .setContentIntent(pi).setAutoCancel(true).build()
            nm.notify(7, n)
            try { ctx.startActivity(i) } catch (_: Exception) {}
        } catch (_: Exception) {}
    }

    private fun supplyAccountTurn(hash: String) {
        try {
            val creds = net.antibs.client.vk.VkAccountTurn.join(ctx, hash)
            val line = net.antibs.client.vk.VkAccountTurn.encodeStdin(hash, creds)
            stdin?.apply { write(line + "\n"); flush() }
            VpnState.log("[qWDTT] учётные данные TURN переданы клиенту")
        } catch (e: Exception) {
            try { stdin?.apply { write(net.antibs.client.vk.VkAccountTurn.encodeStdinError(hash) + "\n"); flush() } } catch (_: Exception) {}
            VpnState.log("[qWDTT] не удалось получить TURN по аккаунту VK: ${net.antibs.client.vk.VkAccountTurn.scrub(e.message.orEmpty())}")
        }
    }

    /**
     * MAX mode: the core asks again whenever its injected creds expire (9 min) or a relay rejects them, so
     * every request logs in to MAX afresh (rotated tokens are saved). A rejected session marks the account
     * expired and stops the tunnel with a sign-in hint instead of retrying forever.
     */
    private fun supplyMaxTurn(hash: String) {
        try {
            val creds = net.antibs.client.vk.MaxTurn.credentials(ctx)
            stdin?.apply { write(net.antibs.client.vk.VkAccountTurn.encodeStdin(hash, creds) + "\n"); flush() }
            VpnState.log("[qWDTT] учётные данные TURN (MAX) переданы клиенту")
        } catch (e: Exception) {
            val reason = if (e is net.antibs.client.vk.MaxSessionExpired) "max-session" else "max"
            try { stdin?.apply { write(net.antibs.client.vk.VkAccountTurn.encodeStdinError(hash, reason) + "\n"); flush() } } catch (_: Exception) {}
            val msg = net.antibs.client.vk.VkAccountTurn.scrub(e.message.orEmpty())
            VpnState.log("[qWDTT] не удалось получить TURN через MAX: $msg")
            if (e is net.antibs.client.vk.MaxSessionExpired) onFatal("qWDTT: сессия MAX истекла — войдите в MAX заново (Ядра и протоколы → qWDTT)")
        }
    }

    fun submitCaptcha(result: String) {
        try { ctx.getSystemService(android.app.NotificationManager::class.java).cancel(7) } catch (_: Exception) {}
        try {
            stdin?.apply { write("CAPTCHA_RESULT|$result\n"); flush() }
        } catch (_: Exception) {}
        VpnState.setCaptcha(null)
    }

    fun stop() {
        stopped = true
        try { stdin?.apply { write("STOP\n"); flush() } } catch (_: Exception) {}
        val p = process ?: return
        thread(isDaemon = true) {
            try {
                Thread.sleep(800)
                p.destroy()
                Thread.sleep(700)
                if (p.isAlive) p.destroyForcibly()
            } catch (_: Exception) {}
        }
        process = null
        VpnState.setCaptcha(null)
    }

    /** vk_profile.json for the Go RJS captcha solver (same format as qWDTT VkCaptchaProfile.writeForGo). */
    private fun writeCaptchaProfile() {
        try {
            val chrome = listOf(124, 126, 128, 130, 131, 133).random()
            val ua = "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}; ${Build.MODEL ?: "Unknown"}) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome.0.${Random.nextInt(0, 99)}.0 Mobile Safari/537.36"
            val m = ctx.resources.displayMetrics
            val w = m.widthPixels.coerceAtLeast(320); val h = m.heightPixels.coerceAtLeast(480)
            val device = JSONObject().apply {
                put("screenWidth", w); put("screenHeight", h); put("screenAvailWidth", w); put("screenAvailHeight", h)
                put("innerWidth", w); put("innerHeight", (h * 0.88).toInt()); put("devicePixelRatio", listOf(2.0, 2.5, 3.0).random())
                put("language", "ru-RU"); put("languages", JSONArray(listOf("ru-RU", "ru", "en-US")))
                put("webdriver", false); put("hardwareConcurrency", 8); put("notificationsPermission", "default")
            }
            val fp = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val prof = JSONObject().apply {
                put("user_agent", ua)
                put("sec_ch_ua", "\"Chromium\";v=\"$chrome\", \"Not_A Brand\";v=\"24\", \"Google Chrome\";v=\"$chrome\"")
                put("sec_ch_ua_mobile", "?1"); put("sec_ch_ua_platform", "\"Android\"")
                put("device_json", device.toString()); put("browser_fp", fp)
            }
            File(ctx.filesDir, "vk_profile.json").writeText(prof.toString())
        } catch (_: Exception) {}
    }

    companion object {
        @Volatile var current: QwdttEngine? = null

        private val turnCredsLine = Regex("TURN_CREDS\\|([^|\\s]{0,8})[^|\\s]*\\|(error:[^\\s]*)?\\S*")

        /** Never put TURN credentials or full call hashes into the visible log (older cores echo stdin). */
        fun redactLog(line: String): String = turnCredsLine.replace(line) { m ->
            val err = m.groupValues[2]
            "TURN_CREDS|${m.groupValues[1]}...|" + if (err.isNotEmpty()) err else "<redacted>"
        }

        fun hashesOf(profile: net.antibs.client.data.QwdttProfile, globalHashes: String, accountHashes: String = ""): List<String> =
            (profile.hashes.ifBlank { globalHashes }.ifBlank { accountHashes })
                .split(Regex("[,\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }.take(12)

        fun workersFor(requested: Int, hashCount: Int, account: Boolean, teams: Boolean = false): Int {
            val maxAnonymous = (hashCount.coerceAtLeast(1) * 9 * 3).coerceAtLeast(1)
            // Account quota in this client stays 4 (existing behaviour). Teams/MAX: 9..54, step 9 (Go client).
            val max = when {
                account -> 4
                teams -> 54
                else -> maxAnonymous.coerceAtMost(162)
            }
            return requested.coerceIn(1, max)
        }

        fun commandArgs(
            bin: String,
            peer: String,
            hashes: List<String>,
            workers: Int,
            port: Int,
            deviceId: String,
            password: String,
            dns: String,
            obfs: String,
            turnTcp: Boolean,
            auth: String,
            teamsCache: String,
        ): List<String> {
            val mode = QwdttOptions.normalizeAuth(auth)
            val cmd = mutableListOf(
                bin,
                "-peer", peer,
                "-vk", hashes.joinToString(",").ifBlank { QwdttOptions.placeholder(mode) ?: QwdttOptions.TEAMS_PLACEHOLDER },
                "-n", workers.toString(),
                "-listen", "127.0.0.1:$port",
                "-device-id", deviceId,
                "-password", password,
                "-captcha-mode", "auto",
                "-vk-auth", mode,
                "-vk-anon-path", "vkcalls",
                "-go-dns", dns,
                "-obfs", QwdttOptions.normalizeCall(obfs),
                "-mode", "vpn",
            )
            if (mode == QwdttOptions.AUTH_TEAMS && teamsCache.isNotBlank()) {
                cmd.add("-teams-cache")
                cmd.add(teamsCache)
            }
            if (turnTcp) cmd.add("-turn-tcp")
            return cmd
        }
    }
}
