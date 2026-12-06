package com.nuvio.app.features.player

actual object BuiltInSmartSubtitleEngine {
    actual suspend fun search(
        type: String,
        videoId: String,
        filenameHint: String?,
    ): List<AddonSubtitle> = emptyList()
}
