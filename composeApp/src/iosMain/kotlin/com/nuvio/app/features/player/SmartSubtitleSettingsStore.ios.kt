package com.nuvio.app.features.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

actual object SmartSubtitleSettingsStore {
    private val _config = MutableStateFlow(SmartSubtitleUiConfig())
    actual val config: StateFlow<SmartSubtitleUiConfig> = _config.asStateFlow()

    actual fun update(transform: (SmartSubtitleUiConfig) -> SmartSubtitleUiConfig) {
        _config.update(transform)
    }

    actual fun smartDpiLearnedCount(): Int = 0

    actual fun clearSmartDpiLearned() = Unit

    actual suspend fun testApiKeys(): Map<String, String> = emptyMap()
}
