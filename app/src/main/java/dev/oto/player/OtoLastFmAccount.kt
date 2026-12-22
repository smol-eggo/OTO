package dev.oto.player

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Deliberately not a data class: do not stringify or log account secrets. */
class OtoLastFmAccount(
    val username: String,
    val apiKey: String,
    val sharedSecret: String,
    val sessionKey: String
)

class OtoLastFmAccountStore private constructor(
    private val path: File,
    private val alias: String
) {
    constructor(context: Context) : this(
        File(context.noBackupFilesDir, "oto_lastfm_account.enc"), "oto_lastfm_account_v1"
    )

    private val file = AtomicFile(path)

    private fun keyStore(): KeyStore =
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey {
        val existing = keyStore().getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        check(create) { "Account key unavailable" }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    fun load(): OtoLastFmAccount? = synchronized(LOCK) {
        val bytes = try {
            file.readFully()
        } catch (e: FileNotFoundException) {
            if (path.exists() || File(path.path + ".bak").exists()) throw e
            return@synchronized null
        }
        val envelope = JSONObject(String(bytes, Charsets.UTF_8))
        check(envelope.getInt("version") == 1)
        val iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)
        check(iv.size == 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, iv))
        cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
        val plain = cipher.doFinal(Base64.decode(envelope.getString("data"), Base64.NO_WRAP))
        val json = JSONObject(String(plain, Charsets.UTF_8))
        plain.fill(0)
        OtoLastFmAccount(
            json.getString("username"), json.getString("apiKey"),
            json.getString("sharedSecret"), json.getString("sessionKey")
        )
    }

    fun save(account: OtoLastFmAccount) = synchronized(LOCK) {
        val json = JSONObject().put("username", account.username)
            .put("apiKey", account.apiKey).put("sharedSecret", account.sharedSecret)
            .put("sessionKey", account.sessionKey)
        val plain = json.toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
        val encrypted = try { cipher.doFinal(plain) } finally { plain.fill(0) }
        val envelope = JSONObject().put("version", 1)
            .put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .put("data", Base64.encodeToString(encrypted, Base64.NO_WRAP))
        val stream = file.startWrite()
        try {
            stream.write(envelope.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
        val restored = load()
        check(restored != null && restored.username == account.username &&
            restored.apiKey == account.apiKey && restored.sharedSecret == account.sharedSecret &&
            restored.sessionKey == account.sessionKey)
    }

    fun clear() = synchronized(LOCK) {
        keyStore().deleteEntry(alias)
        file.delete()
    }

    companion object {
        private val LOCK = Any()

        fun diagnostics(context: Context): List<String> {
            val suffix = UUID.randomUUID().toString()
            val path = File(context.noBackupFilesDir, "oto_lastfm_test_" + suffix + ".enc")
            val store = OtoLastFmAccountStore(path, "oto_lastfm_test_" + suffix)
            val lines = mutableListOf<String>()
            try {
                val fake = OtoLastFmAccount("fake-user", "fake-api-key", "fake-secret", "fake-session")
                store.save(fake)
                val raw = path.readText()
                check(!raw.contains(fake.sharedSecret) && !raw.contains(fake.sessionKey))
                lines.add("Encrypted storage: OK")
                val restored = OtoLastFmAccountStore(path, store.alias).load()
                check(restored != null && restored.sessionKey == fake.sessionKey && restored.sharedSecret == fake.sharedSecret)
                lines.add("Read-back: OK")
                store.clear()
                check(store.load() == null)
                lines.add("Local removal: OK")
            } catch (_: Exception) {
                lines.add("Storage test: FAILED")
            } finally {
                try { store.clear() } catch (_: Exception) { lines.add("Cleanup: FAILED") }
            }
            return lines
        }
    }
}
