package io.github.riquelmechile.clipoteca

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal enum class ScriptEngine(val label: String) {
    MANUAL("Sin IA"), OPENAI("Compatible con OpenAI"), CLAUDE("Claude"), GEMINI("Gemini"),
    NANO("Gemini Nano (experimental)")
}

internal enum class VoiceEngine(val label: String) {
    LOCAL("Supertonic"), ELEVEN("ElevenLabs")
}

internal class EngineSettings(context: Context) {
    private val prefs = context.getSharedPreferences("engines", Context.MODE_PRIVATE)
    private val alias = "clipoteca.engine.keys.v1"

    fun scriptDefault(): ScriptEngine = ScriptEngine.valueOf(
        prefs.getString("script.default", ScriptEngine.MANUAL.name) ?: ScriptEngine.MANUAL.name
    )

    fun voiceDefault(): VoiceEngine = VoiceEngine.valueOf(
        prefs.getString("voice.default", VoiceEngine.LOCAL.name) ?: VoiceEngine.LOCAL.name
    )

    fun clipMode(): ClipMode = ClipMode.valueOf(
        prefs.getString("clips.mode", ClipMode.LIBRARY.name) ?: ClipMode.LIBRARY.name
    )

    fun setClipMode(value: ClipMode) = put("clips.mode", value.name)

    fun setScriptDefault(value: ScriptEngine) = put("script.default", value.name)
    fun setVoiceDefault(value: VoiceEngine) = put("voice.default", value.name)
    fun get(id: String, field: String, fallback: String = ""): String =
        prefs.getString(id + "." + field, fallback) ?: fallback

    private fun put(field: String, value: String) {
        check(prefs.edit().putString(field, value).commit()) { "No se pudo guardar la configuración" }
    }

    fun set(id: String, field: String, value: String) = put(id + "." + field, value)

    private fun encryptionKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                ).setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
            )
            generateKey()
        }
    }

    fun key(id: String): String {
        val stored = get(id, "secret")
        if (stored.isBlank()) return ""
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(id.toByteArray())
            cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
        } catch (_: Exception) {
            throw IllegalArgumentException("No se pudo recuperar la clave. Bórrala y vuelve a ingresarla.")
        }
    }

    fun saveKey(id: String, value: String) {
        require(value.isNotBlank() && value.none { it == '\r' || it == '\n' }) { "Clave inválida" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        cipher.updateAAD(id.toByteArray())
        require(cipher.iv.size == 12)
        val encrypted = cipher.iv + cipher.doFinal(value.toByteArray())
        set(id, "secret", Base64.encodeToString(encrypted, Base64.NO_WRAP))
    }

    fun deleteKey(id: String) {
        check(prefs.edit().remove(id + ".secret").commit()) { "No se pudo borrar la clave" }
    }

    fun base(): String = get("OPENAI", "base", "https://api.openai.com/v1")

    fun saveBase(value: String) {
        val next = secureBase(value)
        if (base() != next) {
            // Never carry an existing credential to a changed endpoint.
            deleteKey("OPENAI")
            set("OPENAI", "base", next)
        }
    }
}

internal fun secureBase(value: String): String {
    val uri = runCatching { URI(value.trim()) }.getOrNull()
    require(uri != null && uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
        uri.userInfo == null && uri.query == null && uri.fragment == null) {
        "Usa una dirección HTTPS válida, sin credenciales ni parámetros"
    }
    return uri.toASCIIString().trimEnd('/')
}

