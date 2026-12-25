package com.voxareader.app.data.prefs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.voxareader.app.util.AtomicFileWriter
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class EncryptedPayload(
    val iv: ByteArray,
    val cipherText: ByteArray,
)

interface KeyCipher {
    fun encrypt(plainBytes: ByteArray): EncryptedPayload
    fun decrypt(iv: ByteArray, cipherText: ByteArray): ByteArray
    fun deleteKey()
}

class KeystoreUnavailableException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

sealed class ApiKeyReadResult {
    data object Empty : ApiKeyReadResult()
    data class Success(val apiKey: String, val isEncrypted: Boolean) : ApiKeyReadResult()
    data class Error(
        val message: String,
        val cause: Throwable? = null,
        val hasEncryptedData: Boolean = false,
    ) : ApiKeyReadResult()
}

internal class AndroidKeyStoreCipher(
    private val keyAlias: String,
) : KeyCipher {
    override fun encrypt(plainBytes: ByteArray): EncryptedPayload {
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv.size in 1..255) { "Unexpected GCM IV length: ${iv.size}" }
        val cipherText = cipher.doFinal(plainBytes)
        return EncryptedPayload(iv = iv, cipherText = cipherText)
    }

    override fun decrypt(iv: ByteArray, cipherText: ByteArray): ByteArray {
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(cipherText)
    }

    override fun deleteKey() {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(keyAlias)) {
            keyStore.deleteEntry(keyAlias)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null)
        if (existing is SecretKey) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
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
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Stores sensitive API keys in `noBackupFilesDir` encrypted with Android Keystore AES-256-GCM.
 * Never silently falls back to plaintext: callers must pass `allowPlaintextFallback = true`
 * only after obtaining explicit user consent.
 */
class SecureApiKeyStore(
    storageDir: File,
    private val keyCipher: KeyCipher?,
) {
    constructor(context: Context) : this(
        storageDir = context.noBackupFilesDir,
        keyCipher = AndroidKeyStoreCipher(KEY_ALIAS),
    )

    private val keyFile = File(storageDir, FILE_NAME)

    fun readResult(): ApiKeyReadResult {
        if (!keyFile.exists() || !keyFile.isFile) return ApiKeyReadResult.Empty
        val bytes = try {
            keyFile.readBytes()
        } catch (e: IOException) {
            return ApiKeyReadResult.Error("Не удалось прочитать файл API-ключа", cause = e)
        }
        if (bytes.isEmpty()) return ApiKeyReadResult.Empty

        return when (bytes[0]) {
            FORMAT_PLAIN -> {
                val key = String(bytes, 1, bytes.size - 1, Charsets.UTF_8).trim()
                if (key.isEmpty()) ApiKeyReadResult.Empty else ApiKeyReadResult.Success(key, isEncrypted = false)
            }
            FORMAT_KEYSTORE_GCM -> {
                if (bytes.size < 2) {
                    return ApiKeyReadResult.Error(
                        "Повреждён заголовок зашифрованного API-ключа",
                        hasEncryptedData = true,
                    )
                }
                val ivLen = bytes[1].toInt() and 0xFF
                if (ivLen <= 0 || bytes.size <= 2 + ivLen) {
                    return ApiKeyReadResult.Error(
                        "Повреждён зашифрованный API-ключ",
                        hasEncryptedData = true,
                    )
                }
                val cipher = keyCipher
                    ?: return ApiKeyReadResult.Error(
                        "Хранилище ключей недоступно",
                        hasEncryptedData = true,
                    )
                val iv = bytes.copyOfRange(2, 2 + ivLen)
                val cipherText = bytes.copyOfRange(2 + ivLen, bytes.size)
                try {
                    val decrypted = cipher.decrypt(iv, cipherText)
                    val value = String(decrypted, Charsets.UTF_8).trim()
                    if (value.isEmpty()) {
                        ApiKeyReadResult.Empty
                    } else {
                        ApiKeyReadResult.Success(value, isEncrypted = true)
                    }
                } catch (e: GeneralSecurityException) {
                    ApiKeyReadResult.Error(
                        "Не удалось расшифровать API-ключ через Android Keystore",
                        cause = e,
                        hasEncryptedData = true,
                    )
                } catch (e: IOException) {
                    ApiKeyReadResult.Error(
                        "Ошибка доступа к Android Keystore при чтении ключа",
                        cause = e,
                        hasEncryptedData = true,
                    )
                } catch (e: IllegalArgumentException) {
                    ApiKeyReadResult.Error(
                        "Некорректный формат зашифрованного API-ключа",
                        cause = e,
                        hasEncryptedData = true,
                    )
                }
            }
            else -> ApiKeyReadResult.Error("Неизвестный формат хранилища API-ключа")
        }
    }

    fun read(): String = (readResult() as? ApiKeyReadResult.Success)?.apiKey.orEmpty()

    fun hasEncryptedFile(): Boolean {
        if (!keyFile.exists() || !keyFile.isFile || keyFile.length() <= 2L) return false
        return try {
            keyFile.inputStream().use { it.read() == FORMAT_KEYSTORE_GCM.toInt() }
        } catch (_: IOException) {
            false
        }
    }

    fun write(value: String, allowPlaintextFallback: Boolean = false) {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            clear()
            return
        }
        val plainBytes = trimmed.toByteArray(Charsets.UTF_8)
        val payload = encryptOrFallback(plainBytes, allowPlaintextFallback)
        AtomicFileWriter.writeAtomically(keyFile) { tempFile ->
            tempFile.writeBytes(payload)
        }
    }

    /**
     * Upgrades an existing legacy plaintext file to Android Keystore encryption in-place.
     * Preserves the existing file untouched if encryption fails.
     */
    fun migratePlaintextToEncrypted(): Boolean {
        val current = readResult()
        if (current !is ApiKeyReadResult.Success || current.isEncrypted) return false
        val cipher = keyCipher ?: return false
        return try {
            val payload = encryptWithSingleKeyRecovery(cipher, current.apiKey.toByteArray(Charsets.UTF_8))
            AtomicFileWriter.writeAtomically(keyFile) { tempFile ->
                tempFile.writeBytes(payload)
            }
            true
        } catch (_: KeystoreUnavailableException) {
            false
        } catch (_: IOException) {
            false
        }
    }

    fun clear() {
        if (keyFile.exists()) {
            keyFile.delete()
        }
    }

    private fun encryptOrFallback(
        plainBytes: ByteArray,
        allowPlaintextFallback: Boolean,
    ): ByteArray {
        val cipher = keyCipher
        if (cipher == null) {
            if (allowPlaintextFallback) return encodePlain(plainBytes)
            throw KeystoreUnavailableException("Android Keystore недоступен")
        }
        return try {
            encryptWithSingleKeyRecovery(cipher, plainBytes)
        } catch (e: KeystoreUnavailableException) {
            if (allowPlaintextFallback) encodePlain(plainBytes) else throw e
        }
    }

    private fun encryptWithSingleKeyRecovery(cipher: KeyCipher, plainBytes: ByteArray): ByteArray {
        val firstError: Throwable = try {
            return encodeEncrypted(cipher.encrypt(plainBytes))
        } catch (e: InvalidKeyException) {
            e
        } catch (e: UnrecoverableKeyException) {
            e
        } catch (e: KeyStoreException) {
            e
        } catch (e: GeneralSecurityException) {
            throw KeystoreUnavailableException("Не удалось зашифровать API-ключ через Android Keystore", e)
        } catch (e: IOException) {
            throw KeystoreUnavailableException("Ошибка доступа к Android Keystore", e)
        }

        // Single safe recovery attempt for a permanently invalidated keystore entry when writing a new key
        try {
            cipher.deleteKey()
            return encodeEncrypted(cipher.encrypt(plainBytes))
        } catch (retryErr: GeneralSecurityException) {
            throw KeystoreUnavailableException(
                "Не удалось зашифровать API-ключ после пересоздания ключа Android Keystore",
                retryErr.apply { addSuppressed(firstError) },
            )
        } catch (retryErr: IOException) {
            throw KeystoreUnavailableException(
                "Ошибка доступа к Android Keystore после пересоздания ключа",
                retryErr.apply { addSuppressed(firstError) },
            )
        }
    }

    private fun encodePlain(plainBytes: ByteArray): ByteArray {
        val out = ByteArray(1 + plainBytes.size)
        out[0] = FORMAT_PLAIN
        System.arraycopy(plainBytes, 0, out, 1, plainBytes.size)
        return out
    }

    private fun encodeEncrypted(payload: EncryptedPayload): ByteArray {
        require(payload.iv.size in 1..255) { "Unexpected GCM IV length: ${payload.iv.size}" }
        val out = ByteArray(2 + payload.iv.size + payload.cipherText.size)
        out[0] = FORMAT_KEYSTORE_GCM
        out[1] = payload.iv.size.toByte()
        System.arraycopy(payload.iv, 0, out, 2, payload.iv.size)
        System.arraycopy(payload.cipherText, 0, out, 2 + payload.iv.size, payload.cipherText.size)
        return out
    }

    companion object {
        private const val FILE_NAME = "voxa_google_api_key.bin"
        private const val KEY_ALIAS = "voxareader_google_api_key_v1"
        private const val FORMAT_PLAIN: Byte = 0x00
        private const val FORMAT_KEYSTORE_GCM: Byte = 0x01
    }
}
