package com.musichub.recommendations

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.YOUTUBE_SESSION_MAX_BYTES
import com.musichub.core.youtubeSessionHeader
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** An app-private, non-backed-up encrypted file. Never put credentials in preferences or logs. */
internal class YouTubeSessionStore(context: Context, name: String = "youtube-home-session") {
    private val alias = "com.musichub.$name"
    internal val path = File(context.noBackupFilesDir, name)
    private val file = AtomicFile(path)
    private val status = context.getSharedPreferences("$name-status", Context.MODE_PRIVATE)
    val expired: Boolean get() = status.getBoolean("expired", false)
    val exists: Boolean get() = !expired && (path.exists() || File(path.path + ".bak").exists())

    fun markExpired() {
        if (!status.edit().putBoolean("expired", true).commit()) throw HomeException(HomeFailure.STORAGE)
    }

    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey {
        val existing = keys().getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        if (!create) throw HomeException(HomeFailure.STORAGE)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    fun read(): String = if (expired) throw HomeException(HomeFailure.SESSION_REJECTED) else storage {
        val encrypted = file.readFully()
        if (encrypted.size !in 29..(YOUTUBE_SESSION_MAX_BYTES + 28)) throw HomeException(HomeFailure.STORAGE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, encrypted.copyOfRange(0, 12)))
        val plain = cipher.doFinal(encrypted, 12, encrypted.size - 12)
        try { youtubeSessionHeader(plain.toString(Charsets.UTF_8)) } finally { plain.fill(0) }
    }

    fun write(header: String) = storage {
        val plain = youtubeSessionHeader(header).toByteArray(Charsets.UTF_8)
        val encrypted = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true))
            check(cipher.iv.size == 12)
            cipher.iv + cipher.doFinal(plain)
        } finally { plain.fill(0) }
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
        if (!status.edit().remove("expired").commit()) throw HomeException(HomeFailure.STORAGE)
    }

    fun clear() = storage {
        file.delete()
        keys().deleteEntry(alias)
        if (path.exists() || File(path.path + ".bak").exists()) throw HomeException(HomeFailure.STORAGE)
        if (!status.edit().remove("expired").commit()) throw HomeException(HomeFailure.STORAGE)
    }

    private inline fun <T> storage(action: () -> T): T = try {
        action()
    } catch (_: Exception) {
        throw HomeException(HomeFailure.STORAGE)
    }
}
