package com.nuvio.app.features.player

import android.content.Context
import com.nuvio.app.core.network.dpi.SmartDpiManager
import com.nuvio.app.core.security.AndroidKeystoreCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

actual object SmartSubtitleSettingsStore {
    private var appContext: Context? = null
    private val _config = MutableStateFlow(SmartSubtitleUiConfig())
    actual val config: StateFlow<SmartSubtitleUiConfig> = _config.asStateFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
        val loaded = readFromPrefs()
        _config.value = loaded
        migratePlaintextIfNeeded(loaded)
    }

    private fun migratePlaintextIfNeeded(cfg: SmartSubtitleUiConfig) {
        val prefs = appContext?.getSharedPreferences("nuvio_smart_subtitles", Context.MODE_PRIVATE) ?: return
        val needs = listOf("subdl_key", "subsource_key", "opensubtitles_key", "opensubtitles_user", "opensubtitles_pass", "deepseek_key")
            .any { AndroidKeystoreCipher.needsMigration(prefs.getString(it, "")) }
        if (needs) {
            writeToPrefs(cfg)
        }
    }

    actual fun update(transform: (SmartSubtitleUiConfig) -> SmartSubtitleUiConfig) {
        val next = transform(_config.value)
        _config.value = next
        writeToPrefs(next)
    }

    actual fun smartDpiLearnedCount(): Int = SmartDpiManager.learnedCount()

    actual fun clearSmartDpiLearned() {
        SmartDpiManager.clearAllLearned()
    }

    actual suspend fun testApiKeys(): Map<String, String> =
        BuiltInSmartSubtitleEngine.testApiKeys(BuiltInSmartSubtitleEngine.currentConfigSnapshot())

    private fun readFromPrefs(): SmartSubtitleUiConfig {
        val prefs = appContext?.getSharedPreferences("nuvio_smart_subtitles", Context.MODE_PRIVATE)
            ?: return SmartSubtitleUiConfig()
        return SmartSubtitleUiConfig(
            enabled = prefs.getBoolean("enabled", true),
            rtlRleEnabled = prefs.getBoolean("rtl_rle", true),
            removeAds = prefs.getBoolean("remove_ads", true),
            removeHi = prefs.getBoolean("remove_hi", false),
            aiTranslateEnabled = prefs.getBoolean("ai_translate", false),
            subdlApiKey = AndroidKeystoreCipher.decrypt(prefs.getString("subdl_key", "")),
            subsourceApiKey = AndroidKeystoreCipher.decrypt(prefs.getString("subsource_key", "")),
            openSubtitlesApiKey = AndroidKeystoreCipher.decrypt(prefs.getString("opensubtitles_key", "")),
            openSubtitlesUser = AndroidKeystoreCipher.decrypt(prefs.getString("opensubtitles_user", "")),
            openSubtitlesPass = AndroidKeystoreCipher.decrypt(prefs.getString("opensubtitles_pass", "")),
            deepSeekApiKey = AndroidKeystoreCipher.decrypt(prefs.getString("deepseek_key", "")),
        )
    }

    private fun writeToPrefs(cfg: SmartSubtitleUiConfig) {
        val prefs = appContext?.getSharedPreferences("nuvio_smart_subtitles", Context.MODE_PRIVATE) ?: return
        prefs.edit()
            .putBoolean("enabled", cfg.enabled)
            .putBoolean("rtl_rle", cfg.rtlRleEnabled)
            .putBoolean("remove_ads", cfg.removeAds)
            .putBoolean("remove_hi", cfg.removeHi)
            .putBoolean("ai_translate", cfg.aiTranslateEnabled)
            .putString("subdl_key", AndroidKeystoreCipher.encrypt(cfg.subdlApiKey))
            .putString("subsource_key", AndroidKeystoreCipher.encrypt(cfg.subsourceApiKey))
            .putString("opensubtitles_key", AndroidKeystoreCipher.encrypt(cfg.openSubtitlesApiKey))
            .putString("opensubtitles_user", AndroidKeystoreCipher.encrypt(cfg.openSubtitlesUser))
            .putString("opensubtitles_pass", AndroidKeystoreCipher.encrypt(cfg.openSubtitlesPass))
            .putString("deepseek_key", AndroidKeystoreCipher.encrypt(cfg.deepSeekApiKey))
            .apply()
    }
}
