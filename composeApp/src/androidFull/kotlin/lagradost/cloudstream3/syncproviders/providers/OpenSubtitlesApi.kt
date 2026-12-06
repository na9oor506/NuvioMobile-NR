package com.lagradost.cloudstream3.syncproviders.providers

/**
 * Compatibility shim for CloudStream extensions that reference
 * `OpenSubtitlesApi.Companion.headers` as a default HTTP header map.
 */
class OpenSubtitlesApi {
    companion object {
        @JvmField
        val headers: Map<String, String> = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        )
    }
}
