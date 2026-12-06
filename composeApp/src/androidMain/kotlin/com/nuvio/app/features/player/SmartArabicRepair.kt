package com.nuvio.app.features.player

import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

/**
 * Extracts SRT/VTT from ZIP/raw bytes, repairs Arabic encoding (UTF-8 / CP1256 / UTF-16),
 * removes ads/credits, optionally strips HI tags, and fixes RTL punctuation + RLE marks.
 */
internal object SmartArabicRepair {

    private val ARABIC_RE = Regex("""[\u0600-\u06FF\u0750-\u077F\uFB50-\uFDFF\uFE70-\uFEFF]""")
    private val LATIN_RE = Regex("""[A-Za-z]""")
    private val BIDI_MARKS = charArrayOf('\u200E', '\u200F', '\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066', '\u2067', '\u2068', '\u2069', '\u061C')
    private const val RLE = "\u202B"

    private val AD_RE = Regex(
        """(?i)(https?://|www\.|opensubtitles|subscene|subdl|subsource|yts|yify|osdb\.link|advertise your product|support us and become vip|تيليجرام|تلغرام|انستقرام|إنستغرام|تابعونا|للاعلان|للإعلان|اشترك في القناة)"""
    )
    private val CREDIT_RE = Regex(
        """(?im)^\s*(?:ترجمة|ترجمه|تعريب|تدقيق|مراجعة|تعديل التوقيت|مزامنة|subtitles?\s+by|translated\s+by|synced\s+by|نتمنى لكم مشاهده|نتمنى لكم مشاهدة)"""
    )
    private val HI_BRACKET_RE = Regex("""\[[^\]]*\]|\([^)]*\)""")
    private val TAGS_RE = Regex("""<[^>]+>|\{[^}]*\}""")
    private val END_PUNCT = setOf('.', '!', '?', '؟', '،', ',', ':', ';', '؛', '…')
    private val LEAD_PUNCT_RE = Regex("""^((?:<[^>]+>)*)([.!?؟،,:;؛…"'»«]+)\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
    private val TRAIL_DASH_RE = Regex("""^(.*?\S)\s*-\s*((?:</[^>]+>)*)$""", RegexOption.DOT_MATCHES_ALL)

    data class Cue(
        val index: Int,
        val timing: String,
        var text: String
    )

    data class ProcessReport(
        val bytes: ByteArray,
        val adsRemoved: Int,
        val rtlFixed: Boolean,
        val cueCount: Int,
        val durationLabel: String? = null
    )

    fun extractSubtitleBytes(
        raw: ByteArray,
        filenameHint: String = "",
        season: Int? = null,
        episode: Int? = null
    ): ByteArray {
        if (raw.size >= 2 && raw[0] == 'P'.code.toByte() && raw[1] == 'K'.code.toByte()) {
            val candidates = ArrayList<Pair<String, ByteArray>>()
            ZipInputStream(ByteArrayInputStream(raw)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory) {
                        val lower = entry.name.lowercase()
                        if (lower.endsWith(".srt") || lower.endsWith(".vtt") || lower.endsWith(".ass") || lower.endsWith(".ssa") || lower.endsWith(".sub")) {
                            candidates += entry.name to zis.readBytes()
                        }
                    }
                    zis.closeEntry()
                }
            }
            if (candidates.isNotEmpty()) {
                val hintTokens = releaseTokens(filenameHint)
                val epPattern = episode?.let { ep ->
                    val ep2 = ep.toString().padStart(2, '0')
                    val sPattern = season?.let { s ->
                        val s2 = s.toString().padStart(2, '0')
                        "(?:s0?$s|s$s2)[ ._-]?e0?$ep\\b|(?:0?$s)x0?$ep\\b|"
                    }.orEmpty()
                    Regex("""(?:$sPattern\be(?:p(?:isode)?)?[ ._-]?0?$ep\b|(?:^|[\s._\-\[\(])0?$ep2?(?:[\s._\-\]\)]|\.srt|\.ass|\.vtt|$))""", RegexOption.IGNORE_CASE)
                }
                val anyEpRe = Regex("""(?:s\d{1,2}[ ._-]?e(\d{1,3})|\bep?(?:isode)?[ ._-]?(\d{1,3})\b)""", RegexOption.IGNORE_CASE)
                val anySeasonRe = Regex("""\b(?:s|season[ ._-]?)(0?\d{1,2})\b""", RegexOption.IGNORE_CASE)
                val best = candidates.maxByOrNull { (name, _) ->
                    val lowerName = name.lowercase()
                    val srtBonus = if (lowerName.endsWith(".srt")) 100 else 0
                    val overlap = if (hintTokens.isNotEmpty()) (hintTokens intersect releaseTokens(name)).size * 5 else 0
                    val seasonPenalty = if (season != null && season > 1) {
                        val sMatches = anySeasonRe.findAll(lowerName).mapNotNull { it.groupValues[1].toIntOrNull() }.toSet()
                        when {
                            sMatches.isEmpty() -> 0
                            season in sMatches -> 400
                            else -> -1000
                        }
                    } else 0
                    val epBonus = if (episode != null && epPattern != null) {
                        if (epPattern.containsMatchIn(lowerName)) 1000
                        else {
                            val m = anyEpRe.find(lowerName)
                            val foundEp = m?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()
                            if (foundEp != null && foundEp != episode) -1000 else 0
                        }
                    } else 0
                    srtBonus + overlap + seasonPenalty + epBonus
                }
                if (best != null) return best.second
            }
        }
        return raw
    }

    fun releaseTokens(name: String): Set<String> =
        Regex("""[a-z0-9]+""").findAll(name.lowercase()).map { it.value }.filter { it.length >= 2 }.toSet()

    fun decodeBytes(data: ByteArray): String {
        if (data.size >= 3 && data[0] == 0xEF.toByte() && data[1] == 0xBB.toByte() && data[2] == 0xBF.toByte()) {
            return String(data, 3, data.size - 3, Charsets.UTF_8)
        }
        if (data.size >= 2 && data[0] == 0xFF.toByte() && data[1] == 0xFE.toByte()) {
            return String(data, 2, data.size - 2, Charsets.UTF_16LE)
        }
        if (data.size >= 2 && data[0] == 0xFE.toByte() && data[1] == 0xFF.toByte()) {
            return String(data, 2, data.size - 2, Charsets.UTF_16BE)
        }
        val utf8 = String(data, Charsets.UTF_8)
        if (!utf8.contains('\uFFFD')) return utf8
        val cp1256 = runCatching { String(data, Charset.forName("windows-1256")) }.getOrNull()
        if (cp1256 != null && ARABIC_RE.containsMatchIn(cp1256)) return cp1256
        return utf8
    }

    fun parseSrt(text: String): MutableList<Cue> {
        val norm = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        val blocks = Regex("""\n\s*\n+""").split(norm)
        val cues = ArrayList<Cue>(blocks.size)
        var nextIdx = 1
        for (block in blocks) {
            val lines = block.lines().filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            val timingIdx = lines.indexOfFirst { it.contains("-->") }
            if (timingIdx < 0) continue
            val timing = lines[timingIdx].trim()
            val body = lines.drop(timingIdx + 1).joinToString("\n").trim()
            if (body.isNotEmpty()) {
                cues += Cue(nextIdx++, timing, body)
            }
        }
        return cues
    }

    fun toSrt(cues: List<Cue>): String {
        val sb = StringBuilder(cues.size * 64)
        cues.forEachIndexed { idx, cue ->
            sb.append(idx + 1).append('\n')
            sb.append(cue.timing).append('\n')
            sb.append(cue.text.trim()).append("\n\n")
        }
        return sb.toString()
    }

    fun processToSrt(
        rawBytes: ByteArray,
        filenameHint: String,
        rtlRle: Boolean,
        removeAds: Boolean,
        removeHi: Boolean,
        season: Int? = null,
        episode: Int? = null
    ): ByteArray = processToSrtDetailed(
        rawBytes = rawBytes,
        filenameHint = filenameHint,
        rtlRle = rtlRle,
        removeAds = removeAds,
        removeHi = removeHi,
        season = season,
        episode = episode
    ).bytes

    fun processToSrtDetailed(
        rawBytes: ByteArray,
        filenameHint: String,
        rtlRle: Boolean,
        removeAds: Boolean,
        removeHi: Boolean,
        season: Int? = null,
        episode: Int? = null
    ): ProcessReport {
        val subBytes = extractSubtitleBytes(rawBytes, filenameHint, season, episode)
        val text = decodeBytes(subBytes)
        val cues = parseSrt(text)
        if (cues.isEmpty()) return ProcessReport(text.toByteArray(Charsets.UTF_8), 0, false, 0)
        val beforeCount = cues.size
        val fixed = fixCues(cues, rtlRle, removeAds, removeHi)
        val adsRemoved = (beforeCount - fixed.size).coerceAtLeast(0)
        val durationLabel = fixed.lastOrNull()?.timing
            ?.substringAfter("-->", "")
            ?.trim()
            ?.substringBefore(',')
            ?.substringBefore('.')
            ?.takeIf { it.isNotBlank() }
        return ProcessReport(
            bytes = toSrt(fixed).toByteArray(Charsets.UTF_8),
            adsRemoved = adsRemoved,
            rtlFixed = rtlRle && fixed.isNotEmpty(),
            cueCount = fixed.size,
            durationLabel = durationLabel
        )
    }

    fun fixCues(
        cues: List<Cue>,
        rtlRle: Boolean = true,
        removeAds: Boolean = true,
        removeHi: Boolean = false
    ): List<Cue> {
        val n = cues.size
        val reversedPunct = detectReversedPunct(cues)
        val out = ArrayList<Cue>(cues.size)
        for ((idx, cue) in cues.withIndex()) {
            var body = cue.text
            if (removeAds) {
                val plain = TAGS_RE.replace(body, "")
                val nearEdge = idx < 8 || idx >= n - 8
                if (AD_RE.containsMatchIn(plain) || (nearEdge && CREDIT_RE.containsMatchIn(plain) && plain.length < 140)) {
                    continue
                }
            }
            if (removeHi) {
                body = HI_BRACKET_RE.replace(body, "").trim()
                if (body.isEmpty()) continue
            }
            val fixedLines = body.lines().mapNotNull { line ->
                val repaired = fixLine(line, rtlRle, reversedPunct)
                repaired.takeIf { it.trim(*BIDI_MARKS, ' ').isNotEmpty() }
            }
            if (fixedLines.isEmpty()) continue
            cue.text = fixedLines.joinToString("\n")
            out += cue
        }
        return out
    }

    private fun detectReversedPunct(cues: List<Cue>): Boolean {
        var lead = 0
        var trail = 0
        for (cue in cues) {
            for (raw in cue.text.lines()) {
                var line = TAGS_RE.replace(raw, "")
                for (m in BIDI_MARKS) line = line.replace(m.toString(), "")
                line = line.trim()
                if (line.length < 3 || !ARABIC_RE.containsMatchIn(line)) continue
                val core = line.trim('-', ' ')
                if (core.isNotEmpty() && core.first() in END_PUNCT) lead++
                if (core.isNotEmpty() && core.last() in END_PUNCT) trail++
            }
        }
        return lead >= 3 && lead > trail * 1.5
    }

    private fun fixLine(rawLine: String, rtlRle: Boolean, reversedPunct: Boolean): String {
        var line = rawLine
        for (m in BIDI_MARKS) line = line.replace(m.toString(), "")
        line = line.trim()
        if (line.isEmpty()) return line

        val dashMatch = TRAIL_DASH_RE.find(line)
        if (dashMatch != null && ARABIC_RE.containsMatchIn(line)) {
            line = "- ${dashMatch.groupValues[1].trim()}${dashMatch.groupValues[2]}"
        }
        if (reversedPunct) {
            val leadMatch = LEAD_PUNCT_RE.find(line)
            if (leadMatch != null) {
                val tags = leadMatch.groupValues[1]
                val punct = leadMatch.groupValues[2]
                val rest = leadMatch.groupValues[3].trim()
                if (rest.isNotEmpty()) line = "$tags$rest$punct"
            }
        }
        if (rtlRle && ARABIC_RE.containsMatchIn(line)) {
            line = RLE + line
        }
        return line
    }
}
