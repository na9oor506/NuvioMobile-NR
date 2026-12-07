package com.nuvio.app.features.player

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Self-contained on-device Smart Subtitles engine.
 * Searches SubDL, SubSource, and OpenSubtitles.com directly from the device,
 * serves processed SRTs via a local 127.0.0.1 HTTP server, repairs Arabic RTL/punctuation,
 * removes ads, and translates English subtitles on-demand with DeepSeek AI.
 */
data class SmartSubtitleConfig(
    val subtitlesEnabled: Boolean = true,
    val rtlRleEnabled: Boolean = true,
    val removeAds: Boolean = true,
    val removeHi: Boolean = false,
    val aiTranslateEnabled: Boolean = false,
    val subdlApiKey: String = "",
    val subsourceApiKey: String = "",
    val openSubtitlesApiKey: String = "",
    val openSubtitlesUser: String = "",
    val openSubtitlesPass: String = "",
    val deepSeekApiKey: String = ""
)

actual object BuiltInSmartSubtitleEngine {
    private var appContext: Context? = null
    fun init(context: Context) { appContext = context.applicationContext }
    private val context: Context get() = requireNotNull(appContext) { "BuiltInSmartSubtitleEngine not initialized" }
    const val GROUP_NAME = "Smart Subtitles"
    private const val TAG = "SmartSubtitlesEngine"
    private const val SEARCH_TIMEOUT_MS = 12_000L
    private val IMDB_NUM_RE = Regex("""(\d{5,9})""")
    private val IMDB_TT_RE = Regex("""tt(\d{5,9})""", RegexOption.IGNORE_CASE)
    private val SEASON_EP_RE = Regex("""^([^:]+):(\d+):(\d+)$""")

    private data class SubCandidate(
        val provider: String,
        val id: String,
        val lang: String,
        val release: String,
        val downloadUrl: String,
        val fileId: Long = 0L,
        val score: Double = 0.0,
        val isReleaseMatch: Boolean = false
    )

    private data class RegisteredItem(
        val candidate: SubCandidate,
        val filenameHint: String,
        val aiTranslate: Boolean,
        val settings: SmartSubtitleConfig,
        val season: Int? = null,
        val episode: Int? = null
    )

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun showToast(message: String) {
        mainHandler.post {
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private val client = OkHttpClient.Builder()
        .dns(com.nuvio.app.core.network.dpi.SmartDpiManager.dns)
        .addInterceptor(com.nuvio.app.core.network.dpi.SmartDpiManager.interceptor())
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val items = ConcurrentHashMap<String, RegisteredItem>()
    private val cacheDir: File by lazy {
        File(context.cacheDir, "smart_subtitles").apply { mkdirs() }
    }

    @Volatile private var localPort: Int = 0
    @Volatile private var osToken: String? = null
    @Volatile private var osTokenKey: String = ""

    private fun ensureServerStarted(): Int {
        if (localPort > 0) return localPort
        synchronized(this) {
            if (localPort > 0) return localPort
            val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            localPort = server.localPort
            Thread({
                while (!server.isClosed) {
                    val sock = runCatching { server.accept() }.getOrNull() ?: continue
                    Thread { handleClient(sock) }.apply { isDaemon = true }.start()
                }
            }, "smart-subs-httpd").apply { isDaemon = true }.start()
            Log.i(TAG, "Local Smart Subtitles server started on 127.0.0.1:$localPort")
            return localPort
        }
    }

    private fun handleClient(sock: Socket) {
        runCatching {
            sock.use { s ->
                s.soTimeout = 15_000
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                val reqLine = reader.readLine() ?: return
                while (true) {
                    val h = reader.readLine() ?: break
                    if (h.isEmpty()) break
                }
                val parts = reqLine.split(' ')
                val method = parts.getOrNull(0).orEmpty().uppercase()
                val path = parts.getOrNull(1).orEmpty()
                val token = Regex("""^/sub/([a-f0-9]+)\.srt""").find(path)?.groupValues?.get(1)
                val entry = token?.let { items[it] }
                if (token == null || entry == null) {
                    writeResponse(s, 404, "text/plain", "Not found".toByteArray(), method == "HEAD")
                    return
                }
                try {
                    val cached = File(cacheDir, "$token.srt")
                    val srtBytes = if (cached.exists() && cached.length() > 32) {
                        cached.readBytes()
                    } else {
                        if (method != "HEAD") {
                            if (entry.aiTranslate && entry.settings.deepSeekApiKey.isNotBlank()) {
                                showToast("Smart Subtitles: جاري الترجمة بالذكاء الاصطناعي (DeepSeek)…")
                            } else {
                                showToast("Smart Subtitles: جاري تحميل ومعالجة الترجمة…")
                            }
                        }
                        val raw = downloadCandidate(entry.candidate, entry.settings)
                        val processed = if (entry.aiTranslate && entry.settings.deepSeekApiKey.isNotBlank()) {
                            val out = translateAndFix(raw, entry.filenameHint, entry.settings)
                            if (method != "HEAD") {
                                showToast("Smart Subtitles: تمت الترجمة بالذكاء الاصطناعي وتصحيح العربية ✓")
                            }
                            out
                        } else {
                            val report = SmartArabicRepair.processToSrtDetailed(
                                rawBytes = raw,
                                filenameHint = entry.filenameHint,
                                rtlRle = entry.settings.rtlRleEnabled,
                                removeAds = entry.settings.removeAds,
                                removeHi = entry.settings.removeHi,
                                season = entry.season,
                                episode = entry.episode
                            )
                            if (method != "HEAD") {
                                val notes = buildList {
                                    if (report.rtlFixed) add("تم تصحيح العربية ✓")
                                    if (report.adsRemoved > 0) add("تم حذف ${report.adsRemoved} إعلان ✓")
                                    report.durationLabel?.let { add("⏱ $it") }
                                }
                                if (notes.isNotEmpty()) {
                                    showToast("Smart Subtitles: ${notes.joinToString(" | ")}")
                                }
                            }
                            report.bytes
                        }
                        cached.writeBytes(processed)
                        processed
                    }
                    writeResponse(s, 200, "application/x-subrip; charset=utf-8", srtBytes, method == "HEAD")
                } catch (e: Exception) {
                    Log.w(TAG, "Subtitle serve failed for $token: ${e.message}")
                    runCatching { writeResponse(s, 502, "text/plain", (e.message ?: "Error").toByteArray(), method == "HEAD") }
                }
            }
        }
    }

    private fun writeResponse(s: Socket, code: Int, contentType: String, body: ByteArray, headOnly: Boolean = false) {
        val statusText = if (code == 200) "OK" else "Error"
        val headers = "HTTP/1.1 $code $statusText\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Connection: close\r\n\r\n"
        val out = s.getOutputStream()
        out.write(headers.toByteArray(Charsets.US_ASCII))
        if (!headOnly) out.write(body)
        out.flush()
    }

    actual suspend fun search(
        type: String,
        videoId: String,
        filenameHint: String?
    ): List<AddonSubtitle> = withContext(Dispatchers.IO) {
        if (appContext == null) return@withContext emptyList()
        val id = videoId
        val filename = filenameHint
        val settings = loadConfig()
        if (!settings.subtitlesEnabled) return@withContext emptyList()

        val rawId = videoId
        val epMatch = SEASON_EP_RE.find(rawId)
        val imdbRaw = epMatch?.groupValues?.get(1) ?: rawId
        val imdb = IMDB_TT_RE.find(imdbRaw)?.groupValues?.get(1)?.let { "tt" + it.padStart(7, '0') }
            ?: runCatching {
                val tmdbId = com.nuvio.app.features.tmdb.TmdbService.ensureTmdbId(imdbRaw, type)?.toIntOrNull()
                if (tmdbId != null) com.nuvio.app.features.tmdb.TmdbService.tmdbToImdb(tmdbId, type) else null
            }.getOrNull()
            ?: run {
                Log.w(TAG, "Could not resolve IMDb ID for type=$type videoId=$videoId")
                return@withContext emptyList()
            }
        val season = epMatch?.groupValues?.get(2)?.toIntOrNull()
        val episode = epMatch?.groupValues?.get(3)?.toIntOrNull()
        val isSeries = type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true) || epMatch != null

        val aiReady = settings.aiTranslateEnabled && settings.deepSeekApiKey.isNotBlank()
        val langs = if (aiReady) listOf("ar", "en") else listOf("ar")

        val all = coroutineScope {
            listOf(
                async { if (settings.subdlApiKey.isNotBlank()) withTimeoutOrNull(SEARCH_TIMEOUT_MS) { searchSubdl(imdb, isSeries, season, episode, langs, settings.subdlApiKey) } ?: emptyList() else emptyList() },
                async { if (settings.subsourceApiKey.isNotBlank()) withTimeoutOrNull(SEARCH_TIMEOUT_MS) { searchSubsource(imdb, isSeries, season, episode, langs, settings.subsourceApiKey) } ?: emptyList() else emptyList() },
                async { if (settings.openSubtitlesApiKey.isNotBlank()) withTimeoutOrNull(SEARCH_TIMEOUT_MS) { searchOpenSubtitles(imdb, isSeries, season, episode, langs, settings.openSubtitlesApiKey) } ?: emptyList() else emptyList() }
            ).awaitAll().flatten()
        }

        val hintRaw = filename.orEmpty()
        val hintTokens = SmartArabicRepair.releaseTokens(hintRaw)
        val absEp = Regex("""(?:\b(?:ep?|episode)[ ._-]?|-\s+|\bs0?1[ ._-]?e)(\d{2,4})\b""", RegexOption.IGNORE_CASE)
            .find(hintRaw)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { it > 24 || season == null || season == 1 }
        val effectiveEp = absEp ?: episode
        val zipSeason = if (absEp != null) null else season
        val rangeRe = Regex("""\[(\d{1,4})\s*[-–]\s*(\d{1,4})\]""")
        val seasonTagRe = Regex("""\b(?:s|season[ ._-]?)(0?\d{1,2})\b""", RegexOption.IGNORE_CASE)
        val groupRe = Regex("""-([a-z0-9]{2,14})(?:\.[a-z0-9]{2,4})?$""", RegexOption.IGNORE_CASE)
        val hintGroup = groupRe.find(hintRaw.trim())?.groupValues?.getOrNull(1)?.lowercase()
        val ranked = all.mapNotNull { c ->
            val rt = SmartArabicRepair.releaseTokens(c.release)
            val sharedCount = if (hintTokens.isNotEmpty()) (hintTokens intersect rt).size else 0
            val candGroup = groupRe.find(c.release.trim())?.groupValues?.getOrNull(1)?.lowercase()
            val groupMatched = hintGroup != null && candGroup != null && hintGroup == candGroup
            var rangeBonus = 0.0
            var rangeMatched = false
            if (effectiveEp != null) {
                val rMatch = rangeRe.find(c.release)
                if (rMatch != null) {
                    val start = rMatch.groupValues[1].toIntOrNull()
                    val end = rMatch.groupValues[2].toIntOrNull()
                    if (start != null && end != null && start <= end) {
                        if (effectiveEp in start..end) {
                            rangeBonus = 80.0
                            rangeMatched = true
                        } else {
                            return@mapNotNull null
                        }
                    }
                }
            }
            var seasonBonus = 0.0
            if (season != null) {
                val candSeasons = seasonTagRe.findAll(c.release).mapNotNull { it.groupValues[1].toIntOrNull() }.toSet()
                if (candSeasons.isNotEmpty()) {
                    if (season in candSeasons) {
                        seasonBonus = 60.0
                    } else if (!rangeMatched) {
                        return@mapNotNull null
                    }
                }
            }
            val syncMatched = groupMatched || rangeMatched || sharedCount >= 3
            val overlap = sharedCount * 15.0 + (if (groupMatched) 45.0 else 0.0) + seasonBonus + rangeBonus
            c.copy(
                score = c.score + overlap + if (c.lang == "ar") 100.0 else 0.0,
                isReleaseMatch = syncMatched
            )
        }.sortedByDescending { it.score }

        val arItems = ranked.filter { it.lang == "ar" }.take(25)
        val enItems = if (aiReady) ranked.filter { it.lang == "en" }.take(2) else emptyList()
        val port = ensureServerStarted()

        val out = ArrayList<AddonSubtitle>(arItems.size + enItems.size)
        val epBadge = absEp?.let { "[EP$it] " } ?: ""
        arItems.forEachIndexed { idx, item ->
            val tok = register(item, filename.orEmpty(), aiTranslate = false, settings = settings, season = zipSeason, episode = effectiveEp)
            val syncTag = if (item.isReleaseMatch) "🎯 " else ""
            val labelText = "${idx + 1}. 🇸🇦 $syncTag$epBadge[${item.provider}] ${item.release.take(120)}"
            out += AddonSubtitle(
                id = labelText,
                url = "http://127.0.0.1:$port/sub/$tok.srt",
                language = "ara",
                display = labelText,
                addonName = GROUP_NAME,
                label = labelText,
                title = item.release
            )
        }
        enItems.forEachIndexed { idx, item ->
            val tok = register(item, filename.orEmpty(), aiTranslate = true, settings = settings, season = zipSeason, episode = effectiveEp)
            val syncTag = if (item.isReleaseMatch) "🎯 " else ""
            val labelText = "AI-${idx + 1}. 🤖 $syncTag$epBadge[DeepSeek -> AR] ${item.release.take(120)}"
            out += AddonSubtitle(
                id = labelText,
                url = "http://127.0.0.1:$port/sub/$tok.srt",
                language = "ara",
                display = labelText,
                addonName = GROUP_NAME,
                label = labelText,
                title = item.release
            )
        }
        Log.i(TAG, "search $imdb S$season E$episode -> ar=${arItems.size}, ai=${enItems.size}")
        out
    }

    suspend fun testApiKeys(settings: SmartSubtitleConfig): Map<String, String> = withContext(Dispatchers.IO) {
        coroutineScope {
            val subdl = async {
                val key = settings.subdlApiKey.trim()
                if (key.isEmpty()) "غير مضبوط"
                else withTimeoutOrNull(6_000L) {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://api.subdl.com/api/v1/subtitles?api_key=${URLEncoder.encode(key, "UTF-8")}&imdb_id=tt0111161&languages=EN")
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful && !resp.body.string().contains("\"status\":false")) "متصل ✓" else "خطأ (${resp.code})"
                        }
                    }.getOrElse { "خطأ اتصال" }
                } ?: "انتهت المهلة"
            }
            val subsource = async {
                val key = settings.subsourceApiKey.trim()
                if (key.isEmpty()) "غير مضبوط"
                else withTimeoutOrNull(6_000L) {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://api.subsource.net/api/v1/movies/search?searchType=imdb&imdb=tt0111161")
                            .header("X-API-Key", key)
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) "متصل ✓" else "خطأ (${resp.code})"
                        }
                    }.getOrElse { "خطأ اتصال" }
                } ?: "انتهت المهلة"
            }
            val opensubtitles = async {
                val key = settings.openSubtitlesApiKey.trim()
                if (key.isEmpty()) "غير مضبوط"
                else withTimeoutOrNull(6_000L) {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://api.opensubtitles.com/api/v1/infos/languages")
                            .header("Api-Key", key)
                            .header("User-Agent", "NuvioTV-SmartSubtitles v1.0")
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) "متصل ✓" else "خطأ (${resp.code})"
                        }
                    }.getOrElse { "خطأ اتصال" }
                } ?: "انتهت المهلة"
            }
            val deepseek = async {
                val key = settings.deepSeekApiKey.trim()
                if (key.isEmpty()) "غير مضبوط"
                else withTimeoutOrNull(6_000L) {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://api.deepseek.com/models")
                            .header("Authorization", "Bearer $key")
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) "متصل ✓" else "خطأ (${resp.code})"
                        }
                    }.getOrElse { "خطأ اتصال" }
                } ?: "انتهت المهلة"
            }
            mapOf(
                "subdl" to subdl.await(),
                "subsource" to subsource.await(),
                "opensubtitles" to opensubtitles.await(),
                "deepseek" to deepseek.await()
            )
        }
    }

    private fun register(
        candidate: SubCandidate,
        filenameHint: String,
        aiTranslate: Boolean,
        settings: SmartSubtitleConfig,
        season: Int? = null,
        episode: Int? = null
    ): String {
        val raw = "${candidate.provider}|${candidate.id}|${candidate.lang}|${candidate.release}|$aiTranslate|${settings.rtlRleEnabled}|${settings.removeAds}|${settings.removeHi}|$season|$episode"
        val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray(Charsets.UTF_8))
        val tok = digest.joinToString("") { "%02x".format(it) }.take(20)
        if (items.size > 1500) items.clear()
        items[tok] = RegisteredItem(candidate, filenameHint, aiTranslate, settings, season, episode)
        return tok
    }

    private fun searchSubdl(
        imdb: String,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        langs: List<String>,
        apiKey: String
    ): List<SubCandidate> {
        val langStr = langs.joinToString(",") { if (it == "ar") "AR" else "EN" }
        val sb = StringBuilder("https://api.subdl.com/api/v1/subtitles?api_key=")
            .append(URLEncoder.encode(apiKey, "UTF-8"))
            .append("&imdb_id=").append(imdb)
            .append("&languages=").append(langStr)
            .append("&subs_per_page=30&releases=1")
        if (isSeries && season != null && episode != null) {
            sb.append("&type=tv&season_number=").append(season).append("&episode_number=").append(episode)
        }
        val req = Request.Builder().url(sb.toString()).header("User-Agent", "SmartSubtitles/1.0").build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "SubDL HTTP ${resp.code} for $imdb")
                return emptyList()
            }
            val arr = JSONObject(resp.body.string()).optJSONArray("subtitles") ?: return emptyList()
            val out = ArrayList<SubCandidate>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val dl = o.optString("url", "").trim()
                if (dl.isEmpty()) continue
                val rawLang = o.optString("lang", "").lowercase()
                val lang = if (rawLang.startsWith("ar")) "ar" else "en"
                val rel = o.optString("release_name", o.optString("name", "SubDL")).trim()
                val fullUrl = when {
                    dl.startsWith("http") -> dl
                    dl.startsWith("/") -> "https://dl.subdl.com$dl"
                    else -> "https://dl.subdl.com/$dl"
                }
                out += SubCandidate("SubDL", dl, lang, rel, fullUrl)
            }
            out
        }
    }

    private fun searchSubsource(
        imdb: String,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        langs: List<String>,
        apiKey: String
    ): List<SubCandidate> {
        val searchUrl = "https://api.subsource.net/api/v1/movies/search?searchType=imdb&imdb=$imdb"
        val req = Request.Builder().url(searchUrl).header("X-API-Key", apiKey).header("Accept", "application/json").build()
        val movieId = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "SubSource search HTTP ${resp.code} for $imdb")
                return emptyList()
            }
            val data = JSONObject(resp.body.string()).optJSONArray("data") ?: return emptyList()
            if (data.length() == 0) return emptyList()
            data.optJSONObject(0)?.optString("movieId")?.takeIf { it.isNotBlank() }
                ?: data.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }?.toString()
                ?: return emptyList()
        }

        val out = ArrayList<SubCandidate>()
        for (reqLang in langs.distinct()) {
            val langName = if (reqLang == "ar") "arabic" else "english"
            val subsUrl = buildString {
                append("https://api.subsource.net/api/v1/subtitles?movieId=").append(movieId)
                append("&language=").append(langName)
                if (isSeries && season != null) append("&season=").append(season)
                if (isSeries && episode != null) append("&episode=").append(episode)
            }
            val req2 = Request.Builder().url(subsUrl).header("X-API-Key", apiKey).header("Accept", "application/json").build()
            client.newCall(req2).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "SubSource subs HTTP ${resp.code} for $movieId ($langName)")
                    return@use
                }
                val data = JSONObject(resp.body.string()).optJSONArray("data") ?: return@use
                for (i in 0 until data.length()) {
                    val o = data.optJSONObject(i) ?: continue
                    val sid = o.optString("subtitleId", o.optString("id", "")).trim()
                    if (sid.isEmpty()) continue
                    val l = o.optString("language", "").lowercase()
                    val lang = if (l.startsWith("ar")) "ar" else "en"
                    val rel = o.optJSONArray("releaseInfo")?.optString(0) ?: o.optString("releaseName", "SubSource")
                    out += SubCandidate(
                        provider = "SubSource",
                        id = sid,
                        lang = lang,
                        release = rel.trim(),
                        downloadUrl = "https://api.subsource.net/api/v1/subtitles/$sid/download"
                    )
                }
            }
        }
        return out
    }

    private fun searchOpenSubtitles(
        imdb: String,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        langs: List<String>,
        apiKey: String
    ): List<SubCandidate> {
        val imdbNum = IMDB_NUM_RE.find(imdb)?.groupValues?.get(1)?.toIntOrNull() ?: return emptyList()
        val sb = StringBuilder("https://api.opensubtitles.com/api/v1/subtitles?")
        if (isSeries && season != null && episode != null) {
            sb.append("parent_imdb_id=").append(imdbNum).append("&season_number=").append(season).append("&episode_number=").append(episode)
        } else {
            sb.append("imdb_id=").append(imdbNum)
        }
        sb.append("&languages=").append(langs.joinToString(","))
        val req = Request.Builder()
            .url(sb.toString())
            .header("Api-Key", apiKey)
            .header("User-Agent", "SmartSubtitles v1.0")
            .header("Accept", "application/json")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val data = JSONObject(resp.body.string()).optJSONArray("data") ?: return emptyList()
            val out = ArrayList<SubCandidate>(data.length())
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val attr = o.optJSONObject("attributes") ?: continue
                val files = attr.optJSONArray("files") ?: continue
                val fileId = files.optJSONObject(0)?.optLong("file_id", 0L) ?: 0L
                if (fileId <= 0L) continue
                val lang = if (attr.optString("language", "").lowercase().startsWith("ar")) "ar" else "en"
                val rel = attr.optString("release", "OpenSubtitles").trim()
                out += SubCandidate("OpenSubtitles", fileId.toString(), lang, rel, "", fileId = fileId)
            }
            out
        }
    }

    private fun downloadCandidate(c: SubCandidate, settings: SmartSubtitleConfig): ByteArray {
        return when (c.provider) {
            "SubDL" -> {
                val req = Request.Builder().url(c.downloadUrl).header("User-Agent", "SmartSubtitles/1.0").build()
                client.newCall(req).execute().use { it.body.bytes() }
            }
            "SubSource" -> {
                val req = Request.Builder().url(c.downloadUrl).header("X-API-Key", settings.subsourceApiKey).build()
                client.newCall(req).execute().use { it.body.bytes() }
            }
            "OpenSubtitles" -> {
                val token = getOsToken(settings)
                val body = JSONObject().put("file_id", c.fileId).toString()
                    .toRequestBody("application/json".toMediaType())
                val reqB = Request.Builder()
                    .url("https://api.opensubtitles.com/api/v1/download")
                    .post(body)
                    .header("Api-Key", settings.openSubtitlesApiKey)
                    .header("User-Agent", "SmartSubtitles v1.0")
                    .header("Accept", "application/json")
                if (!token.isNullOrBlank()) reqB.header("Authorization", "Bearer $token")
                val link = client.newCall(reqB.build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("OpenSubtitles HTTP ${resp.code}")
                    JSONObject(resp.body.string()).optString("link", "")
                }
                if (link.isBlank()) throw IllegalStateException("Empty OpenSubtitles download link")
                client.newCall(Request.Builder().url(link).build()).execute().use { it.body.bytes() }
            }
            else -> throw IllegalArgumentException("Unknown provider: ${c.provider}")
        }
    }

    private fun getOsToken(settings: SmartSubtitleConfig): String? {
        if (settings.openSubtitlesUser.isBlank() || settings.openSubtitlesPass.isBlank()) return null
        val key = "${settings.openSubtitlesUser}\n${settings.openSubtitlesPass}"
        if (osTokenKey == key && !osToken.isNullOrBlank()) return osToken
        return runCatching {
            val body = JSONObject()
                .put("username", settings.openSubtitlesUser)
                .put("password", settings.openSubtitlesPass)
                .toString()
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url("https://api.opensubtitles.com/api/v1/login")
                .post(body)
                .header("Api-Key", settings.openSubtitlesApiKey)
                .header("User-Agent", "SmartSubtitles v1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null
                else JSONObject(resp.body.string()).optString("token", "").takeIf { it.isNotBlank() }?.also {
                    osToken = it
                    osTokenKey = key
                }
            }
        }.getOrNull()
    }

    private fun translateAndFix(raw: ByteArray, filenameHint: String, settings: SmartSubtitleConfig): ByteArray {
        val subBytes = SmartArabicRepair.extractSubtitleBytes(raw, filenameHint)
        val cues = SmartArabicRepair.parseSrt(SmartArabicRepair.decodeBytes(subBytes))
        if (cues.isEmpty()) return subBytes

        val prompt = "You are a professional Arabic movie subtitle translator. Translate each line into natural, idiomatic Arabic. " +
            "Keep speaker dashes '-', keep HTML tags like <i>, keep '|' line breaks. Return ONLY a JSON array: [{\"i\": index, \"t\": \"Arabic text\"}]."

        val batchSize = 85
        val batches = (cues.indices step batchSize).map { start ->
            cues.subList(start, minOf(start + batchSize, cues.size))
        }
        val totalBatches = batches.size
        val completedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val successCount = java.util.concurrent.atomic.AtomicInteger(0)
        val lastErrorCode = java.util.concurrent.atomic.AtomicInteger(0)

        kotlinx.coroutines.runBlocking {
            val semaphore = kotlinx.coroutines.sync.Semaphore(3)
            coroutineScope {
                batches.map { slice ->
                    async(Dispatchers.IO) {
                        semaphore.acquire()
                        try {
                            val inputArr = JSONArray()
                            for (c in slice) {
                                inputArr.put(JSONObject().put("i", c.index).put("t", c.text.replace("\n", " | ")))
                            }
                            val payload = JSONObject()
                                .put("model", "deepseek-chat")
                                .put("temperature", 0.2)
                                .put("messages", JSONArray()
                                    .put(JSONObject().put("role", "system").put("content", prompt))
                                    .put(JSONObject().put("role", "user").put("content", inputArr.toString()))
                                )
                            val req = Request.Builder()
                                .url("https://api.deepseek.com/chat/completions")
                                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                                .header("Authorization", "Bearer ${settings.deepSeekApiKey}")
                                .build()
                            runCatching {
                                client.newCall(req).execute().use { resp ->
                                    if (!resp.isSuccessful) {
                                        lastErrorCode.set(resp.code)
                                        Log.w(TAG, "DeepSeek AI HTTP ${resp.code}")
                                        return@use
                                    }
                                    val content = JSONObject(resp.body.string())
                                        .getJSONArray("choices").getJSONObject(0)
                                        .getJSONObject("message").getString("content")
                                    val jsonStart = content.indexOf('[')
                                    val jsonEnd = content.lastIndexOf(']')
                                    if (jsonStart >= 0 && jsonEnd > jsonStart) {
                                        val outArr = JSONArray(content.substring(jsonStart, jsonEnd + 1))
                                        val map = HashMap<Int, String>(outArr.length())
                                        for (j in 0 until outArr.length()) {
                                            val o = outArr.optJSONObject(j) ?: continue
                                            map[o.optInt("i")] = o.optString("t")
                                        }
                                        for (c in slice) {
                                            val tr = map[c.index]
                                            if (!tr.isNullOrBlank()) {
                                                c.text = tr.split('|').joinToString("\n") { it.trim() }
                                            }
                                        }
                                        successCount.incrementAndGet()
                                    }
                                }
                            }.onFailure { err ->
                                Log.w(TAG, "DeepSeek AI batch error: ${err.message}")
                            }
                        } finally {
                            semaphore.release()
                            val done = completedCount.incrementAndGet()
                            if (totalBatches > 2 && done < totalBatches && done % 3 == 0) {
                                showToast("Smart Subtitles: جاري الترجمة ($done/$totalBatches)…")
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        if (successCount.get() == 0 && totalBatches > 0) {
            val code = lastErrorCode.get()
            val reason = when (code) {
                401 -> "مفتاح DeepSeek غير صالح (401)"
                402 -> "رصيد DeepSeek غير كافٍ (402)"
                429 -> "تم تجاوز حد طلبات DeepSeek (429)"
                in 400..599 -> "خطأ من خادم DeepSeek ($code)"
                else -> "تعذر الاتصال بخدمة DeepSeek"
            }
            showToast("Smart Subtitles: $reason")
            error(reason)
        }

        val fixed = SmartArabicRepair.fixCues(cues, settings.rtlRleEnabled, settings.removeAds, settings.removeHi)
        return SmartArabicRepair.toSrt(fixed).toByteArray(Charsets.UTF_8)
    }

    private fun loadConfig(): SmartSubtitleConfig {
        val prefs = appContext?.getSharedPreferences("nuvio_smart_subtitles", Context.MODE_PRIVATE)
        return SmartSubtitleConfig(
            subtitlesEnabled = prefs?.getBoolean("enabled", true) ?: true,
            rtlRleEnabled = prefs?.getBoolean("rtl_rle", true) ?: true,
            removeAds = prefs?.getBoolean("remove_ads", true) ?: true,
            removeHi = prefs?.getBoolean("remove_hi", false) ?: false,
            aiTranslateEnabled = prefs?.getBoolean("ai_translate", false) ?: false,
            subdlApiKey = com.nuvio.app.core.security.AndroidKeystoreCipher.decrypt(prefs?.getString("subdl_key", "")),
            subsourceApiKey = com.nuvio.app.core.security.AndroidKeystoreCipher.decrypt(prefs?.getString("subsource_key", "")),
            openSubtitlesApiKey = com.nuvio.app.core.security.AndroidKeystoreCipher.decrypt(prefs?.getString("opensubtitles_key", "")),
            openSubtitlesUser = com.nuvio.app.core.security.AndroidKeystoreCipher.decrypt(prefs?.getString("opensubtitles_user", "")),
            openSubtitlesPass = com.nuvio.app.core.security.AndroidKeystoreCipher.decrypt(prefs?.getString("opensubtitles_pass", "")),
            deepSeekApiKey = com.nuvio.app.core.security.AndroidKeystoreCipher.decrypt(prefs?.getString("deepseek_key", ""))
        )
    }

    fun currentConfigSnapshot(): SmartSubtitleConfig = loadConfig()
}
