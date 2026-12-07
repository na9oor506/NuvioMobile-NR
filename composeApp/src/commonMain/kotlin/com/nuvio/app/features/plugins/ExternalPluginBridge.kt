package com.nuvio.app.features.plugins

import kotlinx.coroutines.flow.StateFlow

internal expect suspend fun tryFetchExternalRepository(
    manifestUrl: String,
    previousScrapers: Map<String, PluginScraper>,
): Pair<PluginRepositoryItem, List<PluginScraper>>?

internal expect suspend fun executeExternalDexScraper(
    scraper: PluginScraper,
    tmdbId: String,
    mediaType: String,
    season: Int?,
    episode: Int?,
): List<PluginRuntimeResult>

internal expect suspend fun testExternalDexScraper(
    scraper: PluginScraper,
    tmdbId: String,
    mediaType: String,
    season: Int?,
    episode: Int?,
    diagnostics: TestDiagnostics,
): List<PluginRuntimeResult>

internal expect fun preloadExternalDexExtractors(scrapers: List<PluginScraper>)

internal expect fun observePendingExternalExtensionHashes(): StateFlow<Map<String, String>>

internal expect fun pendingExternalExtensionHashFor(scraperId: String): String?

internal expect suspend fun acceptPendingExternalExtensionHash(scraper: PluginScraper): Boolean
