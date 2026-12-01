/**
 * 文件作用：用 Android Keystore 加密保存机器凭证、设置与事件游标。
 */
package com.dshmobile.app.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import com.dshmobile.app.core.model.StoredState
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 状态只写入 `noBackupFilesDir`，并且使用 Android Keystore 中不可导出的 AES 密钥加密；
 * 卸载 App 或清除数据后密钥与文件一起失效。
 */
class SecureStore(
    context: Context,
    private val json: Json,
) {
    private val file = File(context.noBackupFilesDir, "dsh_mobile_state.bin")
    private val atomicFile = AtomicFile(file)

    @Synchronized
    fun load(): StoredState? {
        if (!file.exists()) return null
        return try {
            val encrypted = atomicFile.readFully()
            if (encrypted.isEmpty()) return null
            val text = String(encrypted, Charsets.UTF_8)
            val separator = text.indexOf(':')
            if (separator <= 0) throw SecureStoreException("状态文件格式无效")
            val iv = Base64.decode(text.substring(0, separator), Base64.NO_WRAP)
            val payload = Base64.decode(text.substring(separator + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(payload)
            json.decodeFromString(StoredState.serializer(), String(plain, Charsets.UTF_8))
        } catch (error: SecureStoreException) {
            throw error
        } catch (error: Exception) {
            throw SecureStoreException("无法解密本地状态，请清除数据后重新配对", error)
        }
    }

    @Synchronized
    fun save(state: StoredState) {
        val payload = json.encodeToString(StoredState.serializer(), state).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(payload)
        val text = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) +
            ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        val output = atomicFile.startWrite()
        try {
            output.write(text.toByteArray(Charsets.UTF_8))
            atomicFile.finishWrite(output)
        } catch (error: Exception) {
            atomicFile.failWrite(output)
            throw error
        }
    }

    @Synchronized
    fun clear() {
        runCatching { atomicFile.delete() }
        runCatching {
            KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(KEY_ALIAS)
        }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "dshmobile_state"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

