package net.antibs.client.deploy

import android.content.Context
import android.util.Base64
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.Properties

class HostKeyUntrustedException(val fingerprintSha256: String) : Exception("Неизвестный ключ хоста")

data class SshAuth(
    val host: String,
    val port: Int = 22,
    val user: String,
    val password: String? = null,
    val keyPem: String? = null,
    val keyPassphrase: String? = null,
)

class KnownHostsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("antibs_ssh_hosts", Context.MODE_PRIVATE)
    fun fingerprint(host: String, port: Int): String? = prefs.getString(key(host, port), null)
    fun trust(host: String, port: Int, fingerprintSha256: String) {
        prefs.edit().putString(key(host, port), fingerprintSha256).apply()
    }
    private fun key(host: String, port: Int) = "${host.trim().lowercase()}|$port"
}

class SshClient(private val known: KnownHostsStore) {
    fun connect(auth: SshAuth, timeoutMs: Int = 25_000): Session {
        require(auth.host.isNotBlank() && auth.user.isNotBlank()) { "Укажите хост и пользователя SSH" }
        val jsch = JSch()
        if (!auth.keyPem.isNullOrBlank()) {
            val keyBytes = auth.keyPem.toByteArray(Charsets.UTF_8)
            jsch.addIdentity("key", keyBytes, null, auth.keyPassphrase?.toByteArray(Charsets.UTF_8))
        }
        jsch.setHostKeyRepository(object : HostKeyRepository {
            override fun check(host: String, key: ByteArray): Int {
                val fp = sha256Fp(key)
                val saved = known.fingerprint(auth.host, auth.port)
                return when {
                    saved == null -> throw HostKeyUntrustedException(fp)
                    saved.equals(fp, ignoreCase = true) -> HostKeyRepository.OK
                    else -> throw HostKeyUntrustedException(fp)
                }
            }
            override fun add(hostkey: HostKey?, ui: UserInfo?) {}
            override fun remove(host: String?, type: String?) {}
            override fun remove(host: String?, type: String?, key: ByteArray?) {}
            override fun getKnownHostsRepositoryID(): String = "antibs"
            override fun getHostKey(): Array<HostKey> = emptyArray()
            override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        })
        val session = jsch.getSession(auth.user, auth.host, auth.port)
        if (!auth.password.isNullOrEmpty()) session.setPassword(auth.password)
        val cfg = Properties()
        cfg["StrictHostKeyChecking"] = "yes"
        cfg["PreferredAuthentications"] = if (!auth.keyPem.isNullOrBlank()) "publickey,password,keyboard-interactive" else "password,keyboard-interactive,publickey"
        session.setConfig(cfg)
        session.userInfo = object : UserInfo {
            override fun getPassphrase(): String? = auth.keyPassphrase
            override fun getPassword(): String? = auth.password
            override fun promptPassword(message: String?) = !auth.password.isNullOrEmpty()
            override fun promptPassphrase(message: String?) = !auth.keyPassphrase.isNullOrEmpty()
            override fun promptYesNo(message: String?) = false
            override fun showMessage(message: String?) {}
        }
        session.timeout = timeoutMs
        try {
            session.connect(timeoutMs)
        } catch (e: Exception) {
            var cur: Throwable? = e
            while (cur != null) {
                if (cur is HostKeyUntrustedException) throw cur
                cur = cur.cause
            }
            throw e
        }
        return session
    }

    fun exec(session: Session, command: String, timeoutMs: Long, sudoPassword: String? = null, onOutput: ((String) -> Unit)? = null): Pair<Int, String> {
        val ch = session.openChannel("exec") as ChannelExec
        val cmd = if (!sudoPassword.isNullOrEmpty() && !command.trimStart().startsWith("sudo ")) {
            "sudo -S -p '' bash -lc ${shellQuote(command)}"
        } else command
        ch.setCommand(cmd)
        val out = java.io.ByteArrayOutputStream()
        val input = java.io.PipedInputStream()
        val output = java.io.PipedOutputStream(input)
        ch.setOutputStream(output)
        ch.setErrStream(output)
        ch.connect()
        if (!sudoPassword.isNullOrEmpty()) {
            ch.outputStream.write((sudoPassword + "\n").toByteArray(Charsets.UTF_8))
            ch.outputStream.flush()
        }
        val start = System.currentTimeMillis()
        val buf = ByteArray(1024)
        val sb = StringBuilder()
        while (!ch.isClosed) {
            if (System.currentTimeMillis() - start > timeoutMs) {
                ch.disconnect()
                error("Команда на сервере превысила время ожидания")
            }
            val avail = input.available()
            if (avail > 0) {
                val n = input.read(buf, 0, minOf(avail, buf.size))
                if (n > 0) {
                    val chunk = String(buf, 0, n, Charsets.UTF_8)
                    sb.append(chunk)
                    onOutput?.invoke(chunk)
                }
            }
            Thread.sleep(100)
        }
        // Drain remaining
        while (input.available() > 0) {
            val n = input.read(buf, 0, minOf(input.available(), buf.size))
            if (n > 0) {
                val chunk = String(buf, 0, n, Charsets.UTF_8)
                sb.append(chunk)
                onOutput?.invoke(chunk)
            }
        }
        val code = ch.exitStatus
        ch.disconnect()
        return code to sb.toString()
    }

    fun sftpPut(session: Session, data: ByteArray, remotePath: String, mode: String = "0600") {
        val ch = session.openChannel("sftp") as ChannelSftp
        ch.connect()
        try {
            ch.put(ByteArrayInputStream(data), remotePath)
            ch.chmod(mode.toInt(8), remotePath)
        } finally {
            ch.disconnect()
        }
    }

    fun sftpPutFile(session: Session, local: File, remotePath: String, mode: String = "0600") {
        sftpPut(session, local.readBytes(), remotePath, mode)
    }

    companion object {
        fun sha256Fp(key: ByteArray): String {
            val md = MessageDigest.getInstance("SHA-256").digest(key)
            return "SHA256:" + Base64.encodeToString(md, Base64.NO_WRAP or Base64.NO_PADDING)
        }

        fun shellQuote(s: String): String = "'" + s.replace("'", "'\"'\"'") + "'"
    }
}
