package app.navinow

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.navinow.core.Nickname
import app.navinow.core.Voiceprint
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Settings, and the API key encrypted by a hardware-backed key that never leaves the phone. */
class Vault(private val context: Context) {
    private val prefs = context.getSharedPreferences("navi", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) = prefs.edit().putBoolean("enabled", v).apply()

    var muted: Boolean
        get() = prefs.getBoolean("muted", false)
        set(v) = prefs.edit().putBoolean("muted", v).apply()

    /** The names the user calls Navi, besides "Navi now". */
    var names: List<Nickname>
        get() = prefs.getString("names", null)?.split('\n')?.filter { it.isNotBlank() }?.map(Nickname::decode).orEmpty()
        set(v) = prefs.edit().putString("names", v.joinToString("\n") { it.encode() }).apply()

    /** Names were added that the user has not said aloud yet. */
    var unsaid: Boolean
        get() = prefs.getBoolean("unsaid", false)
        set(v) = prefs.edit().putBoolean("unsaid", v).apply()

    /** Keeps what was learnt about the names that stay. */
    fun rename(to: List<String>) {
        val old = names.associateBy { it.name }
        names = to.map { old[it] ?: Nickname(it) }
        unsaid = to.isNotEmpty() && (unsaid || to.any { it !in old })
    }

    var voice: String
        get() = prefs.getString("voice", null) ?: VOICES.first().first
        set(v) = prefs.edit().putString("voice", v).apply()

    /** Where the user left the square, as fractions of the screen. */
    var spot: Pair<Float, Float>?
        get() = if (prefs.contains("spotX")) prefs.getFloat("spotX", 0f) to prefs.getFloat("spotY", 0f) else null
        set(v) = prefs.edit().putFloat("spotX", v?.first ?: 0f).putFloat("spotY", v?.second ?: 0f).apply()

    /** Setup pages that expose no readable state (Xiaomi): remembered once opened. */
    fun visits(step: String) = prefs.getInt("visits_$step", 0)
    fun visit(step: String) = prefs.edit().putInt("visits_$step", visits(step) + 1).apply()

    fun hasKey() = prefs.contains("key") || bundled() != null

    fun key(): String? {
        val stored = prefs.getString("key", null) ?: return bundled()?.also(::saveKey)
        return open(stored) ?: bundled()
    }

    fun saveKey(value: String) = prefs.edit().putString("key", seal(value.trim())).apply()

    /** The owner's voice, once learnt. It stays on the phone, encrypted like the key. One learnt by older engines is void. */
    var print: Voiceprint?
        get() = prefs.getString("print", null)?.let(::open)?.let(Voiceprint::decode)?.takeIf { it.size == Listener.SIZE }
        set(v) = prefs.edit().putString("print", v?.let { seal(it.encode()) }).apply()

    private fun seal(value: String): String {
        val c = Cipher.getInstance(ALGO)
        c.init(Cipher.ENCRYPT_MODE, secret())
        return Base64.encodeToString(c.iv + c.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    private fun open(sealed: String): String? = runCatching {
        val raw = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance(ALGO)
        c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, raw, 0, 12))
        String(c.doFinal(raw, 12, raw.size - 12))
    }.getOrNull()

    /** Only present in a personal build, never in the published one. */
    private fun bundled(): String? = runCatching { context.assets.open("navi.key").use { String(it.readBytes()).trim() } }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    companion object {
        private const val ALIAS = "navi"
        private const val ALGO = "AES/GCM/NoPadding"
        val VOICES = listOf("Aoede" to "Claire", "Puck" to "Vive", "Kore" to "Posée", "Charon" to "Grave")
    }
}
