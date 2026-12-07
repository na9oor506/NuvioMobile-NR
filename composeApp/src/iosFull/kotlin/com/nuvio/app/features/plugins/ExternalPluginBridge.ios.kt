package com.nuvio.app.features.plugins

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

internal actual fun pendingExternalExtensionHashFor(scraperId: String): String? = null

internal actual suspend fun acceptPendingExternalExtensionHash(scraper: PluginScraper): Boolean = false
