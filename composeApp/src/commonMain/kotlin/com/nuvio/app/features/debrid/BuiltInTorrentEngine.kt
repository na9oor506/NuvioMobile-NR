package com.nuvio.app.features.debrid

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamClientResolve
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToInt

/**
 * Self-contained built-in torrent scraper running directly on the user's device.
 * Fetches raw infoHash streams from Torrentio / Comet / MediaFusion, filters CAM/foreign dubs
 * and mismatched series/anime episodes, sorts strictly by Resolution DESC then Size DESC,
 * and feeds clean streams into Nuvio's debrid resolvers or P2P engine.
 */
object BuiltInTorrentEngine {
    const val GROUP_NAME = "Smart Torrents"
    const val ADDON_ID = "builtin:smart_torrents"
    private const val SOURCE_TIMEOUT_MS = 10_000L
    private val log = Logger.withTag("BuiltInTorrentEngine")
    private val json = Json { ignoreUnknownKeys = true }

    private val CAM_RE = Regex("""(?i)\b(cam|camrip|hdcam|ts|hdts|telesync|telecine|scr|screener)\b""")
    private val INFOHASH_RE = Regex("""^[a-fA-F0-9]{40}$""")
    private val DUB_ONLY_RE = Regex("""(?i)\b(dub|dubbed|rus|ita|fre|french|ger|german|spa|spanish|ukr|pol|hin|hindi|tam|tel)\b""")
    private val ENG_RE = Regex("""(?i)\b(eng|english|multi|dual)\b""")
    private val AR_RE = Regex("""(?i)(\barabic\b|\bara\b|🇸🇦|🇪🇬|🇦🇪|\bar\b)""")
    private val UHD_RE = Regex("""(?i)\b(2160p|4k|uhd)\b""")
    private val FHD_RE = Regex("""(?i)\b1080p\b""")
    private val HD_RE = Regex("""(?i)\b720p\b""")
    private val REMUX_RE = Regex("""(?i)\b(bdremux|remux)\b""")
    private val BLURAY_RE = Regex("""(?i)\b(bluray|blu-ray|bdrip|brrip)\b""")
    private val WEB_RE = Regex("""(?i)\b(web-dl|webdl|webrip|web)\b""")
    private val DV_RE = Regex("""(?i)(\bdv\b|dovi|dolby[.\s-]*vision)""")
    private val HDR_RE = Regex("""(?i)\b(hdr10\+|hdr10plus|hdr10|hdr|hlg)\b""")
    private val IMAX_RE = Regex("""(?i)\bimax\b""")
    private val ATMOS_RE = Regex("""(?i)\b(truehd|atmos|dts-hd|dtshd|dts:x)\b""")
    private val SIZE_RE = Regex("""(?i)(\d+(?:\.\d+)?)\s*(gb|gib|mb|mib)""")
    private val SXXEYY_RE = Regex("""(?i)\bs(\d{1,2})[.\s_-]*e(\d{1,4})\b""")
    private val SEASON_ONLY_RE = Regex("""(?i)\b(?:season|s)[.\s_-]*(\d{1,2})\b""")
    private val ABS_EP_RE = Regex("""(?i)(?:^|[\s._\-\[\(])(?:ep?|episode)?[.\s_-]*(\d{2,4})(?=$|[\s._\-\]\)(])""")

    private const val COMET_RAW_CFG =
        "eyJtYXhSZXN1bHRzUGVyUmVzb2x1dGlvbiI6MCwibWF4U2l6ZSI6MCwiY2FjaGVkT25seSI6ZmFsc2V9"

    private data class ScoredEntry(
        val source: String,
        val priority: Int,
        val resolutionRank: Int,
        val sizeBytes: Long,
        val qualityTieBreak: Int,
        val stream: StreamItem,
    )

    suspend fun searchGroup(
        type: String,
        videoId: String,
        season: Int? = null,
        episode: Int? = null,
    ): AddonStreamGroup {
        val streams = search(type = type, videoId = videoId, season = season, episode = episode)
        return AddonStreamGroup(
            addonName = GROUP_NAME,
            addonId = ADDON_ID,
            streams = streams,
            isLoading = false,
        )
    }

    suspend fun search(
        type: String,
        videoId: String,
        season: Int? = null,
        episode: Int? = null,
    ): List<StreamItem> = withContext(Dispatchers.Default) {
        val stremioType = if (type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)) {
            "series"
        } else {
            "movie"
        }
        val requestId = if (stremioType == "series" && season != null && episode != null && !videoId.contains(':')) {
            "$videoId:$season:$episode"
        } else {
            videoId
        }
        val encodedId = requestId.replace(" ", "%20")
        val epParts = if (stremioType == "series") Regex("""^[^:]+:(\d+):(\d+)$""").find(requestId) else null
        val reqSeason = season ?: epParts?.groupValues?.getOrNull(1)?.toIntOrNull()
        val reqEpisode = episode ?: epParts?.groupValues?.getOrNull(2)?.toIntOrNull()

        val sources = listOf(
            Triple("Torrentio", 3, "https://torrentio.strem.fun/sort=qualitysize%7Cqualityfilter=scr,cam/stream/$stremioType/$encodedId.json"),
            Triple("Comet", 2, "https://comet.elfhosted.com/$COMET_RAW_CFG/stream/$stremioType/$encodedId.json"),
            Triple("MediaFusion", 1, "https://mediafusion.elfhosted.com/stream/$stremioType/$encodedId.json"),
        )

        val entries = coroutineScope {
            sources.map { (name, priority, url) ->
                async {
                    withTimeoutOrNull(SOURCE_TIMEOUT_MS) {
                        fetchSource(name, priority, url, reqSeason, reqEpisode)
                    }.orEmpty()
                }
            }.awaitAll().flatten()
        }

        val deduped = entries
            .groupBy { it.stream.infoHash?.lowercase().orEmpty() }
            .values
            .mapNotNull { group -> group.maxByOrNull { it.priority } }
            .sortedWith(
                compareByDescending<ScoredEntry> { it.resolutionRank }
                    .thenByDescending { it.sizeBytes }
                    .thenByDescending { it.qualityTieBreak },
            )
            .map { it.stream }

        log.d { "BuiltInTorrentEngine returned ${deduped.size} streams for $stremioType/$requestId" }
        deduped
    }

    private suspend fun fetchSource(
        sourceName: String,
        priority: Int,
        url: String,
        reqSeason: Int?,
        reqEpisode: Int?,
    ): List<ScoredEntry> {
        return try {
            val body = httpGetText(url)
            val root = json.parseToJsonElement(body).jsonObject
            val arr = root["streams"]?.jsonArray ?: return emptyList()
            val list = ArrayList<ScoredEntry>(arr.size)
            for (el in arr) {
                val obj = el.jsonObject
                val infoHash = obj["infoHash"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (!INFOHASH_RE.matches(infoHash)) continue

                val rawName = obj["name"]?.jsonPrimitive?.content?.trim().orEmpty()
                val rawTitle = obj["title"]?.jsonPrimitive?.content?.trim().orEmpty()
                val rawDesc = obj["description"]?.jsonPrimitive?.content?.trim().orEmpty()
                val allText = "$rawName $rawTitle $rawDesc"

                if (CAM_RE.containsMatchIn(allText)) continue
                val isForeignDubOnly = DUB_ONLY_RE.containsMatchIn(allText) && !ENG_RE.containsMatchIn(allText)
                if (isForeignDubOnly) continue

                val fileIdx = obj["fileIdx"]?.jsonPrimitive?.intOrNull
                val hintsObj = obj["behaviorHints"]?.jsonObject
                val hintFilename = hintsObj?.get("filename")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                val cleanFilename = hintFilename ?: rawTitle.lineSequence().firstOrNull()?.trim() ?: "Release"
                if (!matchesRequestedEpisode(cleanFilename, reqSeason, reqEpisode)) continue

                val videoSize = hintsObj?.get("videoSize")?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
                    ?: parseSizeBytes(allText)
                val bingeGroup = hintsObj?.get("bingeGroup")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

                val hasDv = DV_RE.containsMatchIn(allText)
                val hasHdr = HDR_RE.containsMatchIn(allText)
                val isRemux = REMUX_RE.containsMatchIn(allText)
                val isUhd = UHD_RE.containsMatchIn(allText)
                val isFhd = FHD_RE.containsMatchIn(allText)
                val isHd = HD_RE.containsMatchIn(allText)
                val isImax = IMAX_RE.containsMatchIn(allText)
                val hasAtmos = ATMOS_RE.containsMatchIn(allText)
                val hasAr = AR_RE.containsMatchIn(allText)

                val resRank = when {
                    isUhd -> 4
                    isFhd -> 3
                    isHd -> 2
                    else -> 1
                }
                var tieBreak = 0
                if (isRemux) tieBreak += 50 else if (BLURAY_RE.containsMatchIn(allText)) tieBreak += 30 else if (WEB_RE.containsMatchIn(allText)) tieBreak += 20
                if (hasDv) tieBreak += 15
                if (hasHdr) tieBreak += 10
                if (isImax) tieBreak += 5
                if (hasAtmos) tieBreak += 5
                if (hasAr) tieBreak += 10

                val resLbl = when (resRank) {
                    4 -> "4K"
                    3 -> "1080p"
                    2 -> "720p"
                    else -> "SD"
                }
                val tags = buildList {
                    if (isRemux) add("REMUX")
                    if (hasDv && hasHdr) add("DV+HDR") else if (hasDv) add("DV") else if (hasHdr) add("HDR")
                    if (isImax) add("IMAX")
                    if (hasAtmos) add("Atmos/DTS-HD")
                    if (hasAr) add("AR")
                }
                val sizeGb = videoSize?.let { it / (1024.0 * 1024.0 * 1024.0) } ?: 0.0
                val sizeText = if (sizeGb >= 1.0) "${((sizeGb * 10.0).roundToInt() / 10.0)} GB" else null
                val metaLine = (listOfNotNull(sizeText) + tags + sourceName).joinToString(" · ")

                val stream = StreamItem(
                    name = "$GROUP_NAME · $resLbl",
                    title = "$cleanFilename\n$metaLine",
                    description = "$cleanFilename\n$metaLine",
                    infoHash = infoHash,
                    fileIdx = fileIdx,
                    addonName = GROUP_NAME,
                    addonId = ADDON_ID,
                    behaviorHints = StreamBehaviorHints(
                        bingeGroup = bingeGroup,
                        videoSize = videoSize,
                        filename = cleanFilename,
                    ),
                    clientResolve = StreamClientResolve(
                        infoHash = infoHash,
                        fileIdx = fileIdx,
                        filename = cleanFilename,
                    ),
                )
                list += ScoredEntry(
                    source = sourceName,
                    priority = priority,
                    resolutionRank = resRank,
                    sizeBytes = videoSize ?: 0L,
                    qualityTieBreak = tieBreak,
                    stream = stream,
                )
            }
            list
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            log.w { "$sourceName failed: ${e.message}" }
            emptyList()
        }
    }

    internal fun matchesRequestedEpisode(
        filename: String,
        reqSeason: Int?,
        reqEpisode: Int?,
    ): Boolean {
        if (reqSeason == null || reqEpisode == null) return true
        val seMatch = SXXEYY_RE.find(filename)
        if (seMatch != null) {
            val s = seMatch.groupValues[1].toIntOrNull()
            val e = seMatch.groupValues[2].toIntOrNull()
            if (s == reqSeason && e == reqEpisode) return true
            // Support S01E138-style absolute anime numbering when season == 1 and e >= reqEpisode
            if (s == 1 && e != null && e >= reqEpisode && reqSeason > 1) return true
            return false
        }
        val seasonMatch = SEASON_ONLY_RE.find(filename)
        if (seasonMatch != null) {
            val s = seasonMatch.groupValues[1].toIntOrNull()
            if (s != null && s != reqSeason && s != 1) return false
        }
        val absMatch = ABS_EP_RE.find(filename)
        if (absMatch != null) {
            val ep = absMatch.groupValues[1].toIntOrNull()
            if (ep != null && ep < 1900) {
                return ep == reqEpisode || (reqSeason > 1 && ep > reqEpisode)
            }
        }
        return true
    }

    private fun parseSizeBytes(text: String): Long? {
        val m = SIZE_RE.find(text) ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        val unit = m.groupValues[2].lowercase()
        val mult = if (unit.startsWith("g")) 1024.0 * 1024.0 * 1024.0 else 1024.0 * 1024.0
        return (v * mult).toLong()
    }
}
