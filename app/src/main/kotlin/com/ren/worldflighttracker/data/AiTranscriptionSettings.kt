package com.ren.worldflighttracker.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.ren.worldflighttracker.domain.model.AiProvider
import com.ren.worldflighttracker.domain.model.AiTargetLanguage
import com.ren.worldflighttracker.domain.model.LocalSdrConfig
import com.ren.worldflighttracker.domain.model.UiLanguage
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AiTranscriptionConfig(
    val provider: AiProvider = AiProvider.GEMINI,
    val targetLanguage: AiTargetLanguage = AiTargetLanguage.JA,
    val hasApiKeyForSelectedProvider: Boolean = false,
    val maskedKeyPreview: String = "",
    val hasScheduleApiKey: Boolean = false,
    val maskedScheduleKeyPreview: String = "",
    val localSdr: LocalSdrConfig = LocalSdrConfig()
)

interface AiSettingsStore {
    fun loadConfig(): AiTranscriptionConfig
    fun getApiKey(provider: AiProvider): String
    fun saveSettings(provider: AiProvider, targetLanguage: AiTargetLanguage, newApiKeyIfEdited: String?)
    fun clearApiKey(provider: AiProvider)
    fun getScheduleApiKey(): String = ""
    fun saveScheduleApiKey(newApiKeyIfEdited: String?) {}
    fun clearScheduleApiKey() {}
    fun loadLocalSdrConfig(): LocalSdrConfig = LocalSdrConfig()
    fun saveLocalSdrConfig(config: LocalSdrConfig) {}
    fun loadUiLanguage(): UiLanguage = UiLanguage.JA
    fun saveUiLanguage(language: UiLanguage) {}
}

/**
 * In-memory implementation for unit & Robolectric UI tests (zero hardcoded keys).
 */
class InMemoryAiSettingsStore(
    initialProvider: AiProvider = AiProvider.GEMINI,
    initialLanguage: AiTargetLanguage = AiTargetLanguage.JA,
    initialUiLanguage: UiLanguage = UiLanguage.JA
) : AiSettingsStore {
    private var provider: AiProvider = initialProvider
    private var language: AiTargetLanguage = initialLanguage
    private var uiLanguage: UiLanguage = initialUiLanguage
    private val keys = mutableMapOf<AiProvider, String>()
    private var scheduleApiKey: String = ""
    private var localSdrConfig: LocalSdrConfig = LocalSdrConfig()

    override fun loadConfig(): AiTranscriptionConfig {
        val k = keys[provider].orEmpty()
        return AiTranscriptionConfig(
            provider = provider,
            targetLanguage = language,
            hasApiKeyForSelectedProvider = k.isNotBlank(),
            maskedKeyPreview = maskApiKey(k),
            hasScheduleApiKey = scheduleApiKey.isNotBlank(),
            maskedScheduleKeyPreview = maskApiKey(scheduleApiKey),
            localSdr = localSdrConfig
        )
    }

    override fun getApiKey(provider: AiProvider): String = keys[provider].orEmpty()

    override fun saveSettings(
        provider: AiProvider,
        targetLanguage: AiTargetLanguage,
        newApiKeyIfEdited: String?
    ) {
        this.provider = provider
        this.language = targetLanguage
        if (newApiKeyIfEdited != null) {
            val trimmed = newApiKeyIfEdited.trim()
            if (trimmed.isNotEmpty()) {
                keys[provider] = trimmed
            }
        }
    }

    override fun clearApiKey(provider: AiProvider) {
        keys.remove(provider)
    }

    override fun getScheduleApiKey(): String = scheduleApiKey

    override fun saveScheduleApiKey(newApiKeyIfEdited: String?) {
        val trimmed = newApiKeyIfEdited?.trim().orEmpty()
        if (trimmed.isNotEmpty()) {
            scheduleApiKey = trimmed
        }
    }

    override fun clearScheduleApiKey() {
        scheduleApiKey = ""
    }

    override fun loadLocalSdrConfig(): LocalSdrConfig = localSdrConfig

    override fun saveLocalSdrConfig(config: LocalSdrConfig) {
        localSdrConfig = config.copy(
            adsbJsonUrl = config.adsbJsonUrl.trim(),
            airbandStreamUrl = config.airbandStreamUrl.trim(),
            airbandAirportIcao = config.airbandAirportIcao.trim().uppercase(Locale.US)
        )
    }

    override fun loadUiLanguage(): UiLanguage = uiLanguage

    override fun saveUiLanguage(language: UiLanguage) {
        this.uiLanguage = language
    }
}

/**
 * GitHub-safe BYOK (Bring Your Own Key) local settings store:
 * - Zero embedded/hardcoded API keys in source code or APK resources.
 * - Encrypts user-supplied API keys at rest using Android Hardware/OS Keystore AES-256-GCM
 *   inside app-private SharedPreferences (`Context.MODE_PRIVATE`), excluded from backups/exports.
 */
class AndroidKeystoreAiSettingsStore(context: Context) : AiSettingsStore {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadConfig(): AiTranscriptionConfig {
        val provName = prefs.getString(KEY_PROVIDER, AiProvider.GEMINI.name)
        val provider = runCatching { AiProvider.valueOf(provName!!) }.getOrDefault(AiProvider.GEMINI)
        val defaultTargetLang = if (loadUiLanguage() == UiLanguage.EN) {
            AiTargetLanguage.EN_PLAIN
        } else {
            AiTargetLanguage.JA
        }
        val langName = prefs.getString(KEY_TARGET_LANG, null)
        val lang = if (langName != null) {
            runCatching { AiTargetLanguage.valueOf(langName) }.getOrDefault(defaultTargetLang)
        } else {
            defaultTargetLang
        }
        val rawKey = getApiKey(provider)
        val rawSchedKey = getScheduleApiKey()
        return AiTranscriptionConfig(
            provider = provider,
            targetLanguage = lang,
            hasApiKeyForSelectedProvider = rawKey.isNotBlank(),
            maskedKeyPreview = maskApiKey(rawKey),
            hasScheduleApiKey = rawSchedKey.isNotBlank(),
            maskedScheduleKeyPreview = maskApiKey(rawSchedKey),
            localSdr = loadLocalSdrConfig()
        )
    }

    override fun loadUiLanguage(): UiLanguage {
        val saved = prefs.getString(KEY_UI_LANGUAGE, null)
        if (saved != null) {
            return runCatching { UiLanguage.valueOf(saved) }.getOrDefault(detectDeviceDefaultUiLanguage())
        }
        return detectDeviceDefaultUiLanguage()
    }

    override fun saveUiLanguage(language: UiLanguage) {
        prefs.edit().putString(KEY_UI_LANGUAGE, language.name).apply()
    }

    private fun detectDeviceDefaultUiLanguage(): UiLanguage {
        val primaryLocale = runCatching {
            val locales = appContext.resources.configuration.locales
            if (!locales.isEmpty) locales[0] else Locale.getDefault()
        }.getOrDefault(Locale.getDefault())
        return if (primaryLocale.language.equals("ja", ignoreCase = true)) {
            UiLanguage.JA
        } else {
            UiLanguage.EN
        }
    }

    override fun getApiKey(provider: AiProvider): String {
        val prefKey = secretPrefKey(provider)
        val blob = prefs.getString(prefKey, null) ?: return ""
        return decryptSecret(blob, prefKey).orEmpty()
    }

    override fun saveSettings(
        provider: AiProvider,
        targetLanguage: AiTargetLanguage,
        newApiKeyIfEdited: String?
    ) {
        val editor = prefs.edit()
            .putString(KEY_PROVIDER, provider.name)
            .putString(KEY_TARGET_LANG, targetLanguage.name)

        if (newApiKeyIfEdited != null) {
            val clean = newApiKeyIfEdited.trim()
            if (clean.isNotEmpty()) {
                val encrypted = encryptSecret(clean)
                if (encrypted != null) {
                    editor.putString(secretPrefKey(provider), encrypted)
                }
            }
        }
        editor.apply()
    }

    override fun clearApiKey(provider: AiProvider) {
        prefs.edit().remove(secretPrefKey(provider)).apply()
    }

    override fun getScheduleApiKey(): String {
        val blob = prefs.getString(KEY_ENC_SCHEDULE_API, null) ?: return ""
        return decryptSecret(blob, KEY_ENC_SCHEDULE_API).orEmpty()
    }

    override fun saveScheduleApiKey(newApiKeyIfEdited: String?) {
        val clean = newApiKeyIfEdited?.trim().orEmpty()
        if (clean.isEmpty()) return
        val encrypted = encryptSecret(clean) ?: return
        prefs.edit().putString(KEY_ENC_SCHEDULE_API, encrypted).apply()
    }

    override fun clearScheduleApiKey() {
        prefs.edit().remove(KEY_ENC_SCHEDULE_API).apply()
    }

    override fun loadLocalSdrConfig(): LocalSdrConfig {
        return LocalSdrConfig(
            enabled = prefs.getBoolean(KEY_LOCAL_SDR_ENABLED, false),
            adsbJsonUrl = prefs.getString(KEY_LOCAL_SDR_ADSB_URL, null)?.trim().orEmpty(),
            airbandStreamUrl = prefs.getString(KEY_LOCAL_SDR_AIRBAND_URL, null)?.trim().orEmpty(),
            airbandAirportIcao = prefs.getString(KEY_LOCAL_SDR_AIRPORT_ICAO, null)
                ?.trim()
                ?.uppercase(Locale.US)
                .orEmpty()
        )
    }

    override fun saveLocalSdrConfig(config: LocalSdrConfig) {
        prefs.edit()
            .putBoolean(KEY_LOCAL_SDR_ENABLED, config.enabled)
            .putString(KEY_LOCAL_SDR_ADSB_URL, config.adsbJsonUrl.trim())
            .putString(KEY_LOCAL_SDR_AIRBAND_URL, config.airbandStreamUrl.trim())
            .putString(KEY_LOCAL_SDR_AIRPORT_ICAO, config.airbandAirportIcao.trim().uppercase(Locale.US))
            .apply()
    }

    private fun secretPrefKey(provider: AiProvider): String = "enc_api_key_${provider.name}"

    private fun getOrCreateAesKey(forceRegenerate: Boolean = false): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (forceRegenerate) {
            runCatching { ks.deleteEntry(KEYSTORE_ALIAS) }
        } else {
            val existing = runCatching { ks.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry }.getOrNull()
            if (existing != null) return@runCatching existing.secretKey
            runCatching { ks.deleteEntry(KEYSTORE_ALIAS) }
        }

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        keyGen.generateKey()
    }.getOrNull()

    private fun encryptSecret(plainText: String): String? {
        fun tryEncrypt(forceRegen: Boolean): String? = runCatching {
            val secretKey = getOrCreateAesKey(forceRegenerate = forceRegen) ?: return@runCatching null
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val ctB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
            "$ivB64:$ctB64"
        }.getOrNull()

        return tryEncrypt(forceRegen = false) ?: run {
            // Self-heal invalidated Keystore key (e.g. OS lockscreen reset) so new BYOK saves always succeed
            val editor = prefs.edit()
            AiProvider.entries.forEach { editor.remove(secretPrefKey(it)) }
            editor.remove(KEY_ENC_SCHEDULE_API)
            editor.apply()
            tryEncrypt(forceRegen = true)
        }
    }

    private fun decryptSecret(stored: String, prefKeyToCleanOnCorruption: String): String? {
        val parts = stored.split(':', limit = 2)
        if (parts.size != 2) {
            prefs.edit().remove(prefKeyToCleanOnCorruption).apply()
            return null
        }
        return runCatching {
            val secretKey = getOrCreateAesKey() ?: return@runCatching null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.onFailure {
            prefs.edit().remove(prefKeyToCleanOnCorruption).apply()
        }.getOrNull()
    }

    companion object {
        private const val PREFS_NAME = "wft_ai_byok_secure_prefs"
        private const val KEY_PROVIDER = "selected_ai_provider"
        private const val KEY_TARGET_LANG = "selected_target_language"
        private const val KEY_UI_LANGUAGE = "selected_ui_language"
        private const val KEY_ENC_SCHEDULE_API = "enc_schedule_api_key_AIRLABS"
        private const val KEY_LOCAL_SDR_ENABLED = "local_sdr_enabled"
        private const val KEY_LOCAL_SDR_ADSB_URL = "local_sdr_adsb_json_url"
        private const val KEY_LOCAL_SDR_AIRBAND_URL = "local_sdr_airband_stream_url"
        private const val KEY_LOCAL_SDR_AIRPORT_ICAO = "local_sdr_airband_airport_icao"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "wft_byok_aes256_key"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

fun maskApiKey(raw: String): String {
    val clean = raw.trim()
    if (clean.isEmpty()) return ""
    if (clean.length <= 8) return "••••••••"
    return "${clean.take(4)}••••${clean.takeLast(4)}"
}
