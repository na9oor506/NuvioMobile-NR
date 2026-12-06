package com.nuvio.app.features.plugins

internal val ANIME_ID_PREFIXES = setOf("kitsu", "mal", "anilist", "anidb")

fun absoluteAnimeEpisodeNumber(videoId: String): Int? {
    val parts = videoId.trim().split(':')
    if (parts.size != 3) return null
    val prefix = parts[0].lowercase()
    if (prefix !in ANIME_ID_PREFIXES) return null
    if (parts[1].isBlank() || parts[1].toLongOrNull() == null) return null
    return parts[2].toIntOrNull()
}

fun resolvePluginSeasonEpisode(
    videoId: String,
    season: Int?,
    episode: Int?,
): Pair<Int?, Int?> {
    val absolute = absoluteAnimeEpisodeNumber(videoId)
    return if (absolute != null) {
        null to absolute
    } else {
        season to episode
    }
}

fun isAnimeGenreList(genres: List<String>): Boolean {
    return genres.any { raw ->
        val g = raw.trim().lowercase()
        g == "animation" || g == "anime" || g.contains("رسوم متحركة") || g.contains("أنمي") || g.contains("انمي")
    }
}

fun computeAbsoluteAnimeEpisode(
    season: Int?,
    episode: Int?,
    seasonEpisodeCounts: Map<Int, Int>,
): Int? {
    if (episode == null || episode <= 0) return null
    if (season == null || season <= 1) return episode
    var offset = 0
    for (s in 1 until season) {
        val count = seasonEpisodeCounts[s]?.takeIf { it > 0 } ?: return null
        offset += count
    }
    return offset + episode
}

fun matchPluginEpisodeIndex(
    entries: List<Pair<Int?, Int?>>,
    season: Int?,
    episode: Int?,
    absoluteAnimeEpisode: Int? = null,
): Int? {
    if (entries.isEmpty() || episode == null) return null

    if (season != null) {
        val exact = entries.indexOfFirst { (s, e) -> s == season && e == episode }
        if (exact >= 0) return exact

        if (absoluteAnimeEpisode != null && absoluteAnimeEpisode > 0) {
            val isFlatCatalog = entries.all { (s, _) -> s == null || s <= 1 }
            if (isFlatCatalog) {
                val seasonlessAbs = entries.indexOfFirst { (s, e) -> (s == null || s == 0) && e == absoluteAnimeEpisode }
                if (seasonlessAbs >= 0) return seasonlessAbs
                val s1Abs = entries.indexOfFirst { (s, e) -> s == 1 && e == absoluteAnimeEpisode }
                if (s1Abs >= 0) return s1Abs
            }
        }
        return null
    }

    val absolute = entries.indexOfFirst { (s, e) -> e == episode && s == null }
    if (absolute >= 0) return absolute
    val anyEpisode = entries.indexOfFirst { (_, e) -> e == episode }
    return anyEpisode.takeIf { it >= 0 }
}

private val TRAILING_OR_BRACKET_YEAR_REGEX = Regex("""(?:\s*[\(\[]\s*((?:19|20)\d{2})\s*[\)\]]|\s+-\s+((?:19|20)\d{2}))\s*$""")
private val URL_YEAR_REGEX = Regex("""(?:^|[-_/])((?:19|20)\d{2})(?:$|[/#?])""")

fun stripTrailingYearForMatching(title: String): String {
    return title.replace(TRAILING_OR_BRACKET_YEAR_REGEX, "").trim()
}

fun extractYearFromTextOrUrl(name: String, url: String): Int? {
    val fromName = TRAILING_OR_BRACKET_YEAR_REGEX.find(name)?.let { match ->
        (match.groupValues[1].ifBlank { match.groupValues[2] }).toIntOrNull()
    }
    if (fromName != null && fromName in 1950..2035) return fromName

    val fromUrl = URL_YEAR_REGEX.findAll(url).lastOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull()
    return fromUrl?.takeIf { it in 1950..2035 }
}
