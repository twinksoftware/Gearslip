package app.seb3thehacker.gearslip.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Credentials never enter AppSettings, diagnostic exports, or a printable config object. */
object AssistantSettings {
    private lateinit var context: Context
    private val current = MutableStateFlow(AssistantConfig())
    val config = current.asStateFlow()
    private val prefs get() = context.getSharedPreferences("home_assistant", Context.MODE_PRIVATE)
    var revision: Long = 0; private set

    fun init(context: Context) {
        this.context = context.applicationContext
        current.value = decode(prefs.getString("config", null))
    }

    suspend fun save(config: AssistantConfig, replacementToken: String? = null) = withContext(Dispatchers.IO) {
        // Encrypt first: failed key access must never silently discard a working credential.
        val encrypted = replacementToken?.let { if (it.isBlank()) "" else encrypt(it.trim()) }
        val edit = prefs.edit().putString("config", encode(config))
        if (encrypted != null) edit.putString("credential", encrypted)
        check(edit.commit()) { "Could not save assistant settings." }
        withContext(Dispatchers.Main) {
            revision++
            current.value = config
            app.seb3thehacker.gearslip.car.CarAssistant.cancel()
            AssistantSession.reset()
        }
    }

    fun token(): String = try {
        val stored = prefs.getString("credential", "").orEmpty()
        if (stored.isBlank()) "" else decrypt(stored)
    } catch (_: Exception) {
        throw AssistantFailure("Unlock the phone and enter your Home Assistant token again.")
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("gearslip.home_assistant", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("gearslip.home_assistant", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun decrypt(text: String): String {
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        require(bytes.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        }
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }

    internal fun encode(c: AssistantConfig): String = JSONObject().apply {
        put("mode", c.mode.name); put("url", c.url); put("agent", c.agent); put("language", c.language)
        put("prefix", c.prefix); put("memory", c.memory); put("followUp", c.followUp)
        put("sessionMinutes", c.sessionMinutes); put("voice", c.voice.name); put("pipeline", c.pipeline)
    }.toString()

    internal fun decode(raw: String?): AssistantConfig = try {
        val j = JSONObject(raw ?: "{}")
        AssistantConfig(
            mode = AssistantMode.valueOf(j.optString("mode", "BUILT_IN")), url = j.optString("url"),
            agent = j.optString("agent", "conversation.home_assistant"), language = j.optString("language", "en"),
            prefix = j.optString("prefix", "GLaDOS"), memory = j.optBoolean("memory", true),
            followUp = j.optBoolean("followUp", false), sessionMinutes = j.optInt("sessionMinutes", 5).coerceIn(1, 60),
            voice = AssistantVoice.valueOf(j.optString("voice", "ANDROID")), pipeline = j.optString("pipeline"),
        )
    } catch (_: Exception) { AssistantConfig() }
}
