package xyz.whiledo.doagent.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-GCM encryption backed by the Android Keystore; used for SSH passwords and keys. */
object SecretBox {
    private const val ALIAS = "doagent_secret_v1"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    fun decrypt(data: String): String {
        val b = Base64.decode(data, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        return String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
    }
}

object Store {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private lateinit var dir: File
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings
    private val lock = Any()

    fun init(ctx: Context) {
        dir = ctx.filesDir
        File(dir, "chats").mkdirs()
        val f = File(dir, "settings.json")
        if (f.exists()) runCatching { _settings.value = json.decodeFromString<Settings>(f.readText()) }
        // older builds used an external Termux or SSH preset; the built-in terminal is the default now
        val c = _settings.value.connection
        if (c.preset == "termux" || (c.preset == "ssh" && c.host.isBlank())) _settings.value = _settings.value.copy(connection = c.copy(preset = "local"))
    }

    fun update(block: (Settings) -> Settings) {
        _settings.update(block)
        synchronized(lock) {
            runCatching {
                val tmp = File(dir, "settings.json.tmp")
                tmp.writeText(json.encodeToString(_settings.value))
                tmp.renameTo(File(dir, "settings.json"))
            }
        }
    }

    // ---- secrets (encrypted) ----
    private fun secretsFile() = File(dir, "secrets.json")

    @Synchronized
    private fun readSecrets(): MutableMap<String, String> =
        runCatching { json.decodeFromString<Map<String, String>>(secretsFile().readText()).toMutableMap() }.getOrDefault(mutableMapOf())

    @Synchronized
    fun putSecret(name: String, value: String?) {
        val m = readSecrets()
        if (value.isNullOrEmpty()) m.remove(name) else m[name] = SecretBox.encrypt(value)
        secretsFile().writeText(json.encodeToString(m as Map<String, String>))
    }

    fun getSecret(name: String): String? = readSecrets()[name]?.let { runCatching { SecretBox.decrypt(it) }.getOrNull() }

    // ---- conversations ----
    private fun chatFile(id: String) = File(File(dir, "chats"), "$id.json")

    fun saveConversation(c: Conversation) {
        runCatching {
            val tmp = File(File(dir, "chats"), "${c.id}.tmp")
            tmp.writeText(json.encodeToString(c))
            tmp.renameTo(chatFile(c.id))
        }
    }

    fun loadConversation(id: String): Conversation? =
        runCatching { json.decodeFromString<Conversation>(chatFile(id).readText()) }.getOrNull()

    fun deleteConversation(id: String) { chatFile(id).delete() }

    fun listConversations(): List<ConversationMeta> =
        File(dir, "chats").listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { f ->
            runCatching {
                val c = json.decodeFromString<Conversation>(f.readText())
                ConversationMeta(c.id, c.title, c.agentId, c.updated)
            }.getOrNull()
        }.sortedByDescending { it.updated }

    val jsonCodec: Json get() = json
}
