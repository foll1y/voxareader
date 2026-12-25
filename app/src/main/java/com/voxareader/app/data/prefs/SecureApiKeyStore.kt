package com.voxareader.app.data.prefs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.voxareader.app.util.AtomicFileWriter
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores sensitive API keys in `noBackupFilesDir` so they never enter Android Auto Backup
 * or device-to-device transfers. Uses AndroidKeyStore AES-256-GCM when available, with a
 * plain `noBackupFilesDir` fallback if the keystore is unavailable (e.g. JVM tests or broken OEM TEE).
 */
class SecureApiKeyStore(
    storageDir: File,
    private val enableKeystore: Boolean = true,
) {
    constructor(context: Context) : this(context.noBackupFilesDir, enableKeystore = true)

    private val keyFile = File(storageDir, FILE_NAME)

    fun read(): String {
        if (!keyFile.exists() || !keyFile.isFile) return ""
        val bytes = runCatching { keyFile.readBytes() }.getOrNull() ?: return ""
        if (bytes.isEmpty()) return ""

        return when (bytes[0]) {
            FORMAT_PLAIN -> {
                String(bytes, 1, bytes.size - 1, Charsets.UTF_8).trim()
            }
            FORMAT_KEYSTORE_GCM -> {
                if (!enableKeystore || bytes.size < 2) return ""
                val ivLen = bytes[1].toInt() and 0xFF
                if (ivLen <= 0 || bytes.size <= 2 + ivLen) return ""
                val iv = bytes.copyOfRange(2, 2 + ivLen)
                val cipherText = bytes.copyOfRange(2 + ivLen, bytes.size)
                runCatching {
                    val key = getOrCreateKey()
                    val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                    String(cipher.doFinal(cipherText), Charsets.UTF_8).trim()
                }.getOrDefault("")
            }
            else -> ""
        }
    }

    fun write(value: String) {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            clear()
            return
        }
        val plainBytes = trimmed.toByteArray(Charsets.UTF_8)
        val payload = if (enableKeystore) {
            runCatching { encryptWithKeystore(plainBytes) }.getOrElse { encodePlain(plainBytes) }
        } else {
            encodePlain(plainBytes)
        }
        AtomicFileWriter.writeAtomically(keyFile) { tempFile ->
            tempFile.writeBytes(payload)
        }
    }

    fun clear() {
        if (keyFile.exists()) {
            keyFile.delete()
        }
    }

    private fun encodePlain(plainBytes: ByteArray): ByteArray {
        val out = ByteArray(1 + plainBytes.size)
        out[0] = FORMAT_PLAIN
        System.arraycopy(plainBytes, 0, out, 1, plainBytes.size)
        return out
    }

    private fun encryptWithKeystore(plainBytes: ByteArray): ByteArray {
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv.size in 1..255) { "Unexpected GCM IV length: ${iv.size}" }
        val cipherText = cipher.doFinal(plainBytes)
        val out = ByteArray(2 + iv.size + cipherText.size)
        out[0] = FORMAT_KEYSTORE_GCM
        out[1] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 2, iv.size)
        System.arraycopy(cipherText, 0, out, 2 + iv.size, cipherText.size)
        return out
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val FILE_NAME = "voxa_google_api_key.bin"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "voxareader_google_api_key_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val FORMAT_PLAIN: Byte = 0x00
        private const val FORMAT_KEYSTORE_GCM: Byte = 0x01
    }
}
