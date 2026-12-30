package net.antibs.client.deploy

import android.content.Context
import com.jcraft.jsch.Session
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
                DeployKind.WdttPanel -> deployPanel(sess, req)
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
        return ssh.exec(sess, cmd, timeoutMs, sudo) { chunk -> onLog(chunk) }
    }

    private fun cacheFile(name: String) = File(app.cacheDir, "deploy-$name")

    private fun download(art: DeployArtifact, name: String): File {
        onStep(15, "Загрузка официального установщика")
        if (art.licenseNote.isNotBlank()) onLog(art.licenseNote)
        if (art.unpinnedFollowUp.isNotBlank()) onLog(art.unpinnedFollowUp)
        return DeployDownload.download(art, cacheFile(name)) { _, _ -> checkCancel() }
    }

    private fun extractLink(out: String): String {
        val m = Regex("""(?:qwdtt|wdttplus)://[^\s"']+""", RegexOption.IGNORE_CASE).find(out)
        return m?.value.orEmpty()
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

    private fun trimOutput(out: String): String {
        // Keep the last part for the UI; never try to pretty-print secrets.
        return out.takeLast(8_000)
    }
}
