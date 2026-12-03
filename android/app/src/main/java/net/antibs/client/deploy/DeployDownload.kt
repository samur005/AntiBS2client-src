package net.antibs.client.deploy

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipFile

object DeployDownload {
    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun download(artifact: DeployArtifact, dest: File, onProgress: (Long, Long) -> Unit = { _, _ -> }): File {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, dest.name + ".part")
        val conn = (URL(artifact.url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", "AntiBS2client")
        }
        try {
            if (conn.responseCode !in 200..299) error("Не удалось скачать установщик (HTTP ${conn.responseCode})")
            val total = conn.contentLengthLong
            var read = 0L
            conn.inputStream.use { ins ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        read += n
                        onProgress(read, total)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        val got = sha256(tmp)
        if (!got.equals(artifact.sha256, ignoreCase = true)) {
            tmp.delete()
            error("Контрольная сумма установщика не совпала")
        }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
        return dest
    }

    fun zipEntry(zip: File, name: String, maxBytes: Long = 30_000_000L): ByteArray = ZipFile(zip).use { z ->
        val item = z.getEntry(name) ?: error("В установщике нет файла $name")
        require(item.size in 1..maxBytes) { "Некорректный размер $name" }
        z.getInputStream(item).use { it.readBytes() }
    }

    /** Reject unofficial/legacy server binaries that still write wg0 or /etc/wireguard without wdtt0. */
    fun unsafeLegacyWgServer(binary: ByteArray): Boolean {
        val s = binary.toString(Charsets.ISO_8859_1)
        val legacy = s.contains("/etc/wireguard") || Regex("(?:^|[^A-Za-z0-9_])wg0(?:[^A-Za-z0-9_]|$)").containsMatchIn(s)
        val modern = s.contains("/etc/wdtt") || s.contains("wdtt0")
        return legacy && !modern
    }
}
