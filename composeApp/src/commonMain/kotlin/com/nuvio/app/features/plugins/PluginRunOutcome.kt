package com.nuvio.app.features.plugins

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.concurrent.Volatile

enum class PluginRunState { FOUND, NO_RESULTS, DOWN, CANT_RUN, STOPPED }

enum class PluginRunReason { TIMEOUT, HTTP, UNREACHABLE, ERROR, NEWER_LIBRARY, DID_NOT_LOAD }

data class PluginRunOutcome(
    val scraperId: String,
    val state: PluginRunState,
    val streams: Int = 0,
    val reason: PluginRunReason? = null,
    val httpCode: Int? = null,
)

data class PluginSearchSummary(
    val total: Int,
    val outcomes: List<PluginRunOutcome>,
) {
    fun count(state: PluginRunState): Int = outcomes.count { it.state == state }

    fun withUnfinishedStopped(scraperIds: List<String>): PluginSearchSummary {
        if (outcomes.size >= total) return this
        val recorded = outcomes.mapTo(HashSet()) { it.scraperId }
        return copy(
            outcomes = outcomes + scraperIds
                .filter { it !in recorded }
                .map { PluginRunOutcome(it, PluginRunState.STOPPED) },
        )
    }
}

fun pluginSearchKey(type: String, videoId: String, season: Int?, episode: Int?): String =
    "${type.lowercase()}:$videoId:${season ?: ""}:${episode ?: ""}"

internal expect fun classifyPluginFailure(error: Throwable): Pair<PluginRunReason, Int?>

internal expect fun currentTimeMs(): Long

/** Collects the first problem a running extension hits, so a run with no results can say why. */
class PluginRunProblems(private val linksDueAtMs: Long? = null) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PluginRunProblems>

    @Volatile var reason: PluginRunReason? = null
        private set
    @Volatile var httpCode: Int? = null
        private set

    fun linkWaitMs(capMs: Long, nowMs: Long = currentTimeMs()): Long =
        linksDueAtMs?.let { (it - nowMs).coerceIn(0L, capMs) } ?: capMs

    fun note(reason: PluginRunReason, httpCode: Int? = null) {
        if (this.reason == null || this.reason == PluginRunReason.ERROR) {
            this.reason = reason
            this.httpCode = httpCode
        }
    }

    fun noteFailure(error: Throwable) {
        val (reason, code) = classifyPluginFailure(error)
        note(reason, code)
    }

    fun outcome(scraperId: String, streams: Int): PluginRunOutcome {
        if (streams > 0) return PluginRunOutcome(scraperId, PluginRunState.FOUND, streams)
        val why = reason ?: return PluginRunOutcome(scraperId, PluginRunState.NO_RESULTS)
        val state = if (why == PluginRunReason.NEWER_LIBRARY || why == PluginRunReason.DID_NOT_LOAD) {
            PluginRunState.CANT_RUN
        } else {
            PluginRunState.DOWN
        }
        return PluginRunOutcome(scraperId, state, 0, why, httpCode)
    }
}
