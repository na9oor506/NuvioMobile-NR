package com.nuvio.app.features.player

import android.content.Context
import com.nuvio.app.core.network.dpi.SmartDpiManager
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
        _config.value = readFromPrefs()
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
            subdlApiKey = prefs.getString("subdl_key", "").orEmpty(),
            subsourceApiKey = prefs.getString("subsource_key", "").orEmpty(),
            openSubtitlesApiKey = prefs.getString("opensubtitles_key", "").orEmpty(),
            openSubtitlesUser = prefs.getString("opensubtitles_user", "").orEmpty(),
            openSubtitlesPass = prefs.getString("opensubtitles_pass", "").orEmpty(),
            deepSeekApiKey = prefs.getString("deepseek_key", "").orEmpty(),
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
            .putString("subdl_key", cfg.subdlApiKey.trim())
            .putString("subsource_key", cfg.subsourceApiKey.trim())
            .putString("opensubtitles_key", cfg.openSubtitlesApiKey.trim())
            .putString("opensubtitles_user", cfg.openSubtitlesUser.trim())
            .putString("opensubtitles_pass", cfg.openSubtitlesPass.trim())
            .putString("deepseek_key", cfg.deepSeekApiKey.trim())
            .apply()
    }
}
