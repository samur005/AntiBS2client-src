package net.antibs.client.deploy

import android.content.Context
import com.jcraft.jsch.Session
import org.json.JSONObject
import java.io.File

class DeployCancelledException : Exception("Деплой отменён")

/**
 * Downloads the official installer, copies it over SSH and runs it.
 * Cancel disconnects SSH and does not roll back already applied steps. Credentials are never written to the log.
 */
class DeployRunner(
    context: Context,
    private val onLog: (String) -> Unit = {},
    private val onStep: (Int, String) -> Unit = { _, _ -> },
    @Volatile var cancelled: Boolean = false,
) {
    private val app = context.applicationContext
    private val known = KnownHostsStore(app)
    private val ssh = SshClient(known)
    private var session: Session? = null

    fun trust(host: String, port: Int, fingerprint: String) = known.trust(host, port, fingerprint)

    fun run(req: DeployRequest): DeployResult {
        cancelled = false
        try {
            if (!req.auth.keyPem.isNullOrBlank() || !req.auth.password.isNullOrBlank()) {
                // ok
            } else error("Укажите пароль SSH или файл ключа")
            if (req.trustFingerprint != null) trust(req.auth.host, req.auth.port, req.trustFingerprint)
            onStep(5, "Подключение по SSH")
            checkCancel()
            val sess = ssh.connect(req.auth)
            session = sess
            onLog("SSH: соединение установлено")
            val result = when (req.kind) {
                DeployKind.Qwdtt -> deployQwdtt(sess, req)
                DeployKind.Csqtt -> deployCsqtt(sess, req)
                DeployKind.WdttPlus -> deployWdttPlus(sess, req)
                DeployKind.Mrtt -> deployMrtt(sess, req)
                DeployKind.WdttPanel -> deployPanel(sess, req)
                DeployKind.FreeTurn -> deployFreeTurn(sess, req)
            }
            return result
        } catch (e: HostKeyUntrustedException) {
            throw e
        } catch (e: DeployCancelledException) {
            return DeployResult(false, "", message = e.message.orEmpty())
        } catch (e: Exception) {
            return DeployResult(false, "", message = e.message ?: "Ошибка деплоя")
        } finally {
            disconnect()
        }
    }

    fun disconnect() {
        cancelled = true
        try { session?.disconnect() } catch (_: Exception) {}
        session = null
    }

    private fun checkCancel() {
        if (cancelled) throw DeployCancelledException()
    }

    private fun exec(sess: Session, cmd: String, timeoutMs: Long, sudo: String?): Pair<Int, String> {
        checkCancel()
        return ssh.exec(sess, cmd, timeoutMs, sudo)
    }

    private fun cacheFile(name: String) = File(app.cacheDir, "deploy-$name")

    private fun download(art: DeployArtifact, name: String): File {
        onStep(15, "Загрузка официального установщика")
        if (art.licenseNote.isNotBlank()) onLog(art.licenseNote)
        if (art.unpinnedFollowUp.isNotBlank()) onLog(art.unpinnedFollowUp)
        return DeployDownload.download(art, cacheFile(name)) { _, _ -> checkCancel() }
    }

    private fun requireSuccess(kind: DeployKind, code: Int, out: String) {
        val markers = DeployCatalog.successMarkers(kind)
        val ok = markers.isEmpty() || markers.any { out.contains(it) }
        if (code != 0 && !ok) error(trimOutput(out).ifBlank { "Код выхода $code" })
        if (markers.isNotEmpty() && !ok) error("Установщик не вернул признак успешного завершения")
    }

    private fun extractLink(out: String): String {
        val m = Regex("""(?:qwdtt|csqtt|mrtt|wdttplus|freeturn)://[^\s"']+""", RegexOption.IGNORE_CASE).find(out)
        return m?.value.orEmpty()
    }

    private fun deployQwdtt(sess: Session, req: DeployRequest): DeployResult {
        onStep(20, "Проверка архитектуры сервера")
        val (unameCode, uname) = exec(sess, "uname -m", 30_000, req.sudoPassword)
        if (unameCode != 0 || !uname.contains("x86_64")) error("qWDTT-сервер поддерживается только на x86_64 (сейчас: ${uname.trim().ifBlank { "неизвестно" }})")
        val apk = download(DeployCatalog.qwdttApk, "qwdtt.apk")
        val script = DeployDownload.zipEntry(apk, "assets/deploy.sh")
        val binary = DeployDownload.zipEntry(apk, "assets/server")
        if (DeployDownload.unsafeLegacyWgServer(binary)) error("Бинарник сервера похож на устаревший (wg0 /etc/wireguard без wdtt0)")
        onStep(40, "Загрузка файлов на VPS")
        ssh.sftpPut(sess, script, "/tmp/antibs-qwdtt-deploy.sh", "0700")
        ssh.sftpPut(sess, binary, "/tmp/antibs-qwdtt-server", "0700")
        val env = buildString {
            append("env WDTT_PEER_PORT=${req.ports.peer} WDTT_WG_PORT=${req.ports.wg} ")
            append("WDTT_LOCAL_PORT=${req.ports.local} WDTT_ADMIN_PORT=${req.ports.extra} ")
            append("WDTT_DNS=${SshClient.shellQuote(req.dns)}")
            if (req.adminId.isNotBlank()) append(" ADMIN_ID=${SshClient.shellQuote(req.adminId)}")
        }
        onStep(60, "Запуск официального install-скрипта")
        val (code, out) = exec(
            sess,
            "$env bash /tmp/antibs-qwdtt-deploy.sh /tmp/antibs-qwdtt-server",
            30 * 60_000L,
            req.sudoPassword,
        )
        requireSuccess(DeployKind.Qwdtt, code, out)
        onStep(100, "Установка завершена")
        return DeployResult(true, trimOutput(out), extractLink(out), "qWDTT установлен")
    }

    private fun deployCsqtt(sess: Session, req: DeployRequest): DeployResult {
        val apk = download(DeployCatalog.csqttApk, "csqtt.apk")
        val script = runCatching { DeployDownload.zipEntry(apk, "assets/deploy.sh") }.getOrElse {
            error("В официальном APK CSQTT нет assets/deploy.sh")
        }
        val names = listOf("assets/server", "assets/csqtt", "assets/csqtt-linux-amd64", "assets/csqtt-linux-x86_64")
        val binary = names.firstNotNullOfOrNull { n -> runCatching { n to DeployDownload.zipEntry(apk, n) }.getOrNull() }
            ?: error("В официальном APK CSQTT нет серверного бинарника")
        onStep(40, "Загрузка файлов на VPS")
        ssh.sftpPut(sess, script, "/tmp/antibs-csqtt-deploy.sh", "0700")
        ssh.sftpPut(sess, binary.second, "/tmp/antibs-csqtt-server", "0700")
        val env = "env CSQTT_PEER_PORT=${req.ports.peer} CSQTT_WG_PORT=${req.ports.wg} CSQTT_DNS=${SshClient.shellQuote(req.dns)}"
        onStep(60, "Запуск официального install-скрипта")
        val (code, out) = exec(sess, "$env bash /tmp/antibs-csqtt-deploy.sh /tmp/antibs-csqtt-server", 30 * 60_000L, req.sudoPassword)
        requireSuccess(DeployKind.Csqtt, code, out)
        onStep(100, "Установка завершена")
        return DeployResult(true, trimOutput(out), extractLink(out), "CSQTT установлен. Клиент CSQTT в этом приложении пока не подключается — ссылку можно сохранить.")
    }

    private fun deployWdttPlus(sess: Session, req: DeployRequest): DeployResult {
        val apk = download(DeployCatalog.wdttPlusApk, "wdtt-plus.apk")
        val script = DeployDownload.zipEntry(apk, "assets/deploy.sh")
        val binary = DeployDownload.zipEntry(apk, "assets/server")
        if (DeployDownload.unsafeLegacyWgServer(binary)) error("Бинарник WDTT Plus похож на устаревший (wg0 /etc/wireguard без wdtt0)")
        onStep(40, "Загрузка файлов на VPS")
        ssh.sftpPut(sess, script, "/tmp/antibs-wdttplus-deploy.sh", "0700")
        ssh.sftpPut(sess, binary, "/tmp/antibs-wdttplus-server", "0700")
        val env = "env WDTT_PEER_PORT=${req.ports.peer} WDTT_WG_PORT=${req.ports.wg} WDTT_LOCAL_PORT=${req.ports.local} WDTT_DNS=${SshClient.shellQuote(req.dns)}"
        onStep(60, "Запуск официального install-скрипта")
        val (code, out) = exec(sess, "$env bash /tmp/antibs-wdttplus-deploy.sh /tmp/antibs-wdttplus-server", 30 * 60_000L, req.sudoPassword)
        requireSuccess(DeployKind.WdttPlus, code, out)
        onStep(100, "Установка завершена")
        return DeployResult(true, trimOutput(out), extractLink(out), "WDTT Plus установлен. Клиент WDTT Plus в этом приложении пока не подключается — ссылку можно сохранить.")
    }

    private fun deployMrtt(sess: Session, req: DeployRequest): DeployResult {
        val tar = download(DeployCatalog.mrttServer, "mrtt-server.tar.gz")
        onStep(40, "Загрузка архива на VPS")
        ssh.sftpPutFile(sess, tar, "/tmp/antibs-mrtt-server.tar.gz", "0600")
        val prepare = """
            set -e
            rm -rf /tmp/antibs-mrtt && mkdir -p /tmp/antibs-mrtt
            tar -xzf /tmp/antibs-mrtt-server.tar.gz -C /tmp/antibs-mrtt
            SCRIPT=$(find /tmp/antibs-mrtt -type f -name 'deploy.sh' | head -n 1)
            test -n "${'$'}SCRIPT"
            echo "${'$'}SCRIPT"
        """.trimIndent()
        val (pCode, pOut) = exec(sess, prepare, 120_000L, req.sudoPassword)
        if (pCode != 0) error("Не удалось распаковать официальный архив MRTT")
        val script = pOut.lineSequence().map { it.trim() }.lastOrNull { it.endsWith("deploy.sh") }
            ?: error("В архиве MRTT нет deploy.sh")
        val env = "env MRTT_PEER_PORT=${req.ports.peer} MRTT_SSH_PORT=${req.auth.port} MRTT_WEB_PORT=${req.ports.web} " +
            "MRTT_PUBLIC_IP=${SshClient.shellQuote(req.auth.host)} MRTT_DEPLOY_MODE=${if (req.mrttDocker) "docker" else "systemd"}"
        onStep(60, "Запуск официального install-скрипта")
        val (code, out) = exec(sess, "$env bash ${SshClient.shellQuote(script)} install", 30 * 60_000L, req.sudoPassword)
        requireSuccess(DeployKind.Mrtt, code, out)
        onStep(100, "Установка завершена")
        return DeployResult(true, trimOutput(out), extractLink(out), "MRTT установлен. Клиент MRTT в этом приложении пока не подключается — ссылку можно сохранить.")
    }

    private fun deployPanel(sess: Session, req: DeployRequest): DeployResult {
        val sh = download(DeployCatalog.panelInstaller, "wdtt-panel-install.sh")
        onStep(40, "Загрузка установщика на VPS")
        ssh.sftpPutFile(sess, sh, "/tmp/antibs-wdtt-panel-install.sh", "0700")
        val mode = req.panelMode.ifBlank { "combined" }.lowercase().let { if (it in setOf("panel", "node", "combined")) it else "combined" }
        onStep(60, "Запуск официального install.sh")
        val (code, out) = exec(sess, "bash /tmp/antibs-wdtt-panel-install.sh $mode", 30 * 60_000L, req.sudoPassword)
        val softOk = out.contains("Установка завершена", ignoreCase = true) || out.contains("install complete", ignoreCase = true) ||
            out.contains("WDTT_PANEL_OK") || (code == 0)
        if (!softOk) error(trimOutput(out).ifBlank { "Установщик панели завершился с ошибкой" })
        onStep(100, "Установка завершена")
        return DeployResult(true, trimOutput(out), extractLink(out), "WDTT Panel: установка завершена (режим $mode)")
    }

    private fun deployFreeTurn(sess: Session, req: DeployRequest): DeployResult {
        val sh = download(DeployCatalog.freeTurnInstaller, "freeturn-install.sh")
        onStep(40, "Загрузка установщика на VPS")
        ssh.sftpPutFile(sess, sh, "/tmp/antibs-freeturn-install.sh", "0700")
        val args = argsQuoted(req)
        onStep(60, "Запуск официального install.sh")
        val cmd = "bash /tmp/antibs-freeturn-install.sh $args"
        val (code, out) = exec(sess, cmd, 30 * 60_000L, req.sudoPassword)
        val data = parseFreeTurn(out)
        if (code != 0 && data == null) error(trimOutput(out).ifBlank { "Установщик FreeTurn не вернул ответ" })
        val link = data?.optString("link").orEmpty().ifBlank { extractLink(out) }
        onStep(100, "Установка завершена")
        return DeployResult(true, trimOutput(out), link, "FreeTurn установлен. Клиент FreeTurn в этом приложении пока не подключается — ссылку можно сохранить.")
    }

    private fun argsQuoted(req: DeployRequest): String {
        val list = buildList {
            add("--method=${req.ftMethod.ifBlank { "docker" }}")
            add("--backend=${req.ftBackend.ifBlank { "new" }}")
            add("--host=${req.auth.host}")
            add("--listen-port=${req.ports.peer}")
            if (req.ftBackend == "external") {
                add("--connect=${req.ftConnect}")
                add("--mode=${req.ftMode.ifBlank { "udp" }}")
            } else add("--wg-port=${req.ports.wg}")
            add("--obf-profile=${req.ftObf.ifBlank { "rtpopus3" }}")
            add("--version=${DeployCatalog.FREETURN_VERSION}")
        }
        return list.joinToString(" ") { SshClient.shellQuote(it) }
    }

    private fun parseFreeTurn(output: String): JSONObject? {
        val line = output.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("{\"proto\"") } ?: return null
        val json = JSONObject(line)
        if (json.optString("result") != "ok") {
            val msg = json.optString("msg").ifBlank { json.optString("code") }
            error(msg.ifBlank { "Установщик FreeTurn вернул ошибку" })
        }
        return json.optJSONObject("data") ?: JSONObject()
    }

    private fun trimOutput(out: String): String {
        // Keep the last part for the UI; never try to pretty-print secrets.
        return out.takeLast(8_000)
    }
}
