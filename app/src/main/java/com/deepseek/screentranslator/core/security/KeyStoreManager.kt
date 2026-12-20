package com.deepseek.screentranslator.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.deepseek.screentranslator.core.model.AppConfig
import com.deepseek.screentranslator.core.model.GlossaryEntry
import com.deepseek.screentranslator.core.model.RoiRect
import com.deepseek.screentranslator.core.model.SourceLanguage
import com.deepseek.screentranslator.core.model.TargetLanguage
import com.deepseek.screentranslator.core.model.TranslationMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.appConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "deepseek_screen_translator_prefs"
)

/**
 * 安全存储管理器：使用 Android Keystore（AES-256-GCM）加密 API Key，
 * 并通过 Jetpack DataStore 持久化所有配置项（替代已弃用的 EncryptedSharedPreferences）。
 */
class KeyStoreManager(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val ENCRYPTED_API_KEY = stringPreferencesKey("encrypted_api_key")
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL_NAME = stringPreferencesKey("model_name")
        val SOURCE_LANG = stringPreferencesKey("source_lang")
        val TARGET_LANG = stringPreferencesKey("target_lang")
        val TRANSLATION_MODE = stringPreferencesKey("translation_mode")
        val SAMPLE_INTERVAL_MS = longPreferencesKey("sample_interval_ms")
        val DIFF_THRESHOLD = doublePreferencesKey("diff_threshold")
        val STABLE_DELAY_MS = longPreferencesKey("stable_delay_ms")
        val CONTEXT_WINDOW_TURNS = intPreferencesKey("context_window_turns")
        val ROI_RECT_JSON = stringPreferencesKey("roi_rect_json")
        val GLOSSARY_JSON = stringPreferencesKey("glossary_json")
    }

    /** 实时观测最新应用配置 */
    val configFlow: Flow<AppConfig> = context.appConfigDataStore.data.map { prefs ->
        val encryptedKey = prefs[Keys.ENCRYPTED_API_KEY].orEmpty()
        val decryptedKey = if (encryptedKey.isNotBlank()) decrypt(encryptedKey) else ""

        val roiRect = prefs[Keys.ROI_RECT_JSON]?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString<RoiRect>(it) }.getOrNull()
        }
        val glossary = prefs[Keys.GLOSSARY_JSON]?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString<List<GlossaryEntry>>(it) }.getOrNull()
        }.orEmpty()

        AppConfig(
            apiKey = decryptedKey,
            baseUrl = prefs[Keys.BASE_URL]?.takeIf { it.isNotBlank() } ?: AppConfig.DEFAULT_BASE_URL,
            modelName = prefs[Keys.MODEL_NAME]?.takeIf { it.isNotBlank() } ?: AppConfig.DEFAULT_MODEL_NAME,
            sourceLanguage = prefs[Keys.SOURCE_LANG]?.let { name ->
                SourceLanguage.entries.firstOrNull { it.name == name }
            } ?: SourceLanguage.ENGLISH,
            targetLanguage = prefs[Keys.TARGET_LANG]?.let { name ->
                TargetLanguage.entries.firstOrNull { it.name == name }
            } ?: TargetLanguage.SIMPLIFIED_CHINESE,
            translationMode = prefs[Keys.TRANSLATION_MODE]?.let { name ->
                TranslationMode.entries.firstOrNull { it.name == name }
            } ?: TranslationMode.IN_PLACE_OVERLAY,
            sampleIntervalMs = prefs[Keys.SAMPLE_INTERVAL_MS] ?: 350L,
            diffThreshold = prefs[Keys.DIFF_THRESHOLD] ?: 8.0,
            stableDelayMs = prefs[Keys.STABLE_DELAY_MS] ?: 220L,
            contextWindowTurns = prefs[Keys.CONTEXT_WINDOW_TURNS] ?: 3,
            roiRect = roiRect,
            glossary = glossary
        )
    }

    suspend fun getConfig(): AppConfig = configFlow.first()

    suspend fun saveConfig(config: AppConfig) {
        context.appConfigDataStore.edit { prefs ->
            if (config.apiKey.isBlank()) {
                prefs.remove(Keys.ENCRYPTED_API_KEY)
            } else {
                prefs[Keys.ENCRYPTED_API_KEY] = encrypt(config.apiKey.trim())
            }
            prefs[Keys.BASE_URL] = config.baseUrl.trim().ifBlank { AppConfig.DEFAULT_BASE_URL }
            prefs[Keys.MODEL_NAME] = config.modelName.trim().ifBlank { AppConfig.DEFAULT_MODEL_NAME }
            prefs[Keys.SOURCE_LANG] = config.sourceLanguage.name
            prefs[Keys.TARGET_LANG] = config.targetLanguage.name
            prefs[Keys.TRANSLATION_MODE] = config.translationMode.name
            prefs[Keys.SAMPLE_INTERVAL_MS] = config.sampleIntervalMs.coerceIn(200L, 1500L)
            prefs[Keys.DIFF_THRESHOLD] = config.diffThreshold.coerceIn(1.0, 30.0)
            prefs[Keys.STABLE_DELAY_MS] = config.stableDelayMs.coerceIn(100L, 1000L)
            prefs[Keys.CONTEXT_WINDOW_TURNS] = config.contextWindowTurns.coerceIn(0, 5)
            if (config.roiRect != null && config.roiRect.isValid) {
                prefs[Keys.ROI_RECT_JSON] = json.encodeToString(config.roiRect)
            } else {
                prefs.remove(Keys.ROI_RECT_JSON)
            }
            prefs[Keys.GLOSSARY_JSON] = json.encodeToString(config.glossary)
        }
    }

    suspend fun saveRoiRect(roiRect: RoiRect?) {
        context.appConfigDataStore.edit { prefs ->
            if (roiRect != null && roiRect.isValid) {
                prefs[Keys.ROI_RECT_JSON] = json.encodeToString(roiRect)
            } else {
                prefs.remove(Keys.ROI_RECT_JSON)
            }
        }
    }

    suspend fun saveTranslationMode(mode: TranslationMode) {
        context.appConfigDataStore.edit { prefs ->
            prefs[Keys.TRANSLATION_MODE] = mode.name
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existingKey = (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (existingKey != null) return existingKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LENGTH) return ""
            val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
            val cipherBytes = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), spec)
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrDefault("")
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "deepseek_screen_translator_aes_gcm_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
    }
}
