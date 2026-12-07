package com.nuvio.app.features.player

import kotlinx.coroutines.flow.StateFlow

data class SmartSubtitleUiConfig(
    val enabled: Boolean = true,
    val rtlRleEnabled: Boolean = true,
    val removeAds: Boolean = true,
    val removeHi: Boolean = false,
    val aiTranslateEnabled: Boolean = false,
    val subdlApiKey: String = "",
    val subsourceApiKey: String = "",
    val openSubtitlesApiKey: String = "",
    val openSubtitlesUser: String = "",
    val openSubtitlesPass: String = "",
    val deepSeekApiKey: String = "",
)

expect object SmartSubtitleSettingsStore {
    val config: StateFlow<SmartSubtitleUiConfig>
    fun update(transform: (SmartSubtitleUiConfig) -> SmartSubtitleUiConfig)
    fun smartDpiLearnedCount(): Int
    fun clearSmartDpiLearned()
    suspend fun testApiKeys(): Map<String, String>
}
