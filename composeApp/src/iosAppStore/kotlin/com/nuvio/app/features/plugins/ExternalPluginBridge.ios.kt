package com.nuvio.app.features.plugins

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val emptyPendingHashes: StateFlow<Map<String, String>> = MutableStateFlow(emptyMap())

internal actual suspend fun tryFetchExternalRepository(
    manifestUrl: String,
    previousScrapers: Map<String, PluginScraper>,
): Pair<PluginRepositoryItem, List<PluginScraper>>? = null

internal actual suspend fun executeExternalDexScraper(
    scraper: PluginScraper,
    tmdbId: String,
    mediaType: String,
    season: Int?,
    episode: Int?,
): List<PluginRuntimeResult> = emptyList()

internal actual suspend fun testExternalDexScraper(
    scraper: PluginScraper,
    tmdbId: String,
    mediaType: String,
    season: Int?,
    episode: Int?,
    diagnostics: TestDiagnostics,
): List<PluginRuntimeResult> = emptyList()

internal actual fun preloadExternalDexExtractors(scrapers: List<PluginScraper>) = Unit

internal actual fun observePendingExternalExtensionHashes(): StateFlow<Map<String, String>> = emptyPendingHashes

internal actual fun pendingExternalExtensionHashFor(scraperId: String): String? = null

internal actual suspend fun acceptPendingExternalExtensionHash(scraper: PluginScraper): Boolean = false
