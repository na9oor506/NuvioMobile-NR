package com.nuvio.app.features.player

expect object BuiltInSmartSubtitleEngine {
    suspend fun search(
        type: String,
        videoId: String,
        filenameHint: String? = null,
    ): List<AddonSubtitle>
}
