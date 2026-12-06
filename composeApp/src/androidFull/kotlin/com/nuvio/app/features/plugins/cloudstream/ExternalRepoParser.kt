package com.nuvio.app.features.plugins.cloudstream

import android.util.Log
import com.nuvio.app.features.addons.AddonHttpClientProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "ExternalRepoParser"

@Serializable
data class ExternalRepoManifest(
    val name: String,
    val description: String? = null,
    val manifestVersion: Int = 1,
    val pluginLists: List<String>,
)

@Serializable
data class ExternalPluginEntry(
    val name: String,
    val internalName: String,
    val description: String? = null,
    val version: Int = 1,
    val apiVersion: Int = 1,
    val status: Int = 1,
    val authors: List<String>? = null,
    val tvTypes: List<String>? = null,
    val iconUrl: String? = null,
    val url: String,
    val fileSize: Long? = null,
    val repositoryUrl: String? = null,
    val language: String? = null,
)

data class ExternalRepoParseResult(
    val name: String,
    val description: String?,
    val plugins: List<ExternalPluginEntry>,
    val complete: Boolean = true,
)

object ExternalRepoParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val refusedStatus = ConcurrentHashMap<String, Int>()

    fun refusedStatus(url: String): Int? = refusedStatus[url]

    suspend fun parseRepoUrl(url: String): ExternalRepoParseResult? = withContext(Dispatchers.IO) {
        val body = fetchString(url) ?: return@withContext null
        val trimmed = body.trim()

        if (trimmed.startsWith("[")) {
            val plugins = runCatching {
                json.decodeFromString<List<ExternalPluginEntry>>(trimmed)
            }.getOrNull() ?: return@withContext null
            val name = url.substringAfter("://").substringBefore("/").ifBlank { "External Repo" }
            return@withContext ExternalRepoParseResult(
                name = name,
                description = null,
                plugins = plugins,
            )
        }

        val manifest = runCatching {
            json.decodeFromString<ExternalRepoManifest>(trimmed)
        }.getOrNull() ?: return@withContext null

        val listResults = coroutineScope {
            manifest.pluginLists.map { listUrl ->
                async {
                    val listBody = fetchString(listUrl) ?: return@async null
                    runCatching {
                        json.decodeFromString<List<ExternalPluginEntry>>(listBody.trim())
                    }.getOrNull()
                }
            }.awaitAll()
        }

        val allPlugins = listResults.filterNotNull().flatten()
        val complete = listResults.none { it == null }

        ExternalRepoParseResult(
            name = manifest.name,
            description = manifest.description,
            plugins = allPlugins,
            complete = complete,
        )
    }

    private fun fetchString(url: String): String? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .build()
            AddonHttpClientProvider.get().newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    refusedStatus[url] = response.code
                    Log.w(TAG, "HTTP ${response.code} fetching $url")
                    return null
                }
                refusedStatus.remove(url)
                response.body?.string()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed fetching $url: ${e.message}")
            null
        }
    }
}
