package net.antibs.client.vk

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Small AES-GCM blobs in [Context.getNoBackupFilesDir] so tokens are not in backups, settings exports or logs.
 */
internal class SecretFileStore(context: Context, private val fileName: String, private val keyAlias: String) {
    private val file = File(context.applicationContext.noBackupFilesDir, fileName)
    private val lock = Any()

    fun readJson(): JSONObject? = synchronized(lock) {
        if (!file.exists() || file.length() == 0L) return null
        val raw = file.readBytes()
        val nl = raw.indexOf('\n'.code.toByte())
        if (nl <= 0 || nl >= raw.size - 1) return null
        val iv = Base64.decode(raw.copyOfRange(0, nl).toString(Charsets.US_ASCII), Base64.NO_WRAP)
        val ct = Base64.decode(raw.copyOfRange(nl + 1, raw.size).toString(Charsets.US_ASCII).trim(), Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return JSONObject(String(c.doFinal(ct), Charsets.UTF_8))
    }

    fun writeJson(obj: JSONObject) = synchronized(lock) {
        file.parentFile?.mkdirs()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val iv = Base64.encodeToString(c.iv, Base64.NO_WRAP)
        val ct = Base64.encodeToString(c.doFinal(obj.toString().toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(iv + "\n" + ct, Charsets.US_ASCII)
        if (!tmp.renameTo(file)) {
            file.writeBytes(tmp.readBytes())
            tmp.delete()
        }
    }

    fun clear() = synchronized(lock) {
        if (file.exists()) file.delete()
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return gen.generateKey()
    }
}
