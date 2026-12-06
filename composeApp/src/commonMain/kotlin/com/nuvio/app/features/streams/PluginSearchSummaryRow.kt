package com.nuvio.app.features.streams

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.plugins.PluginRunOutcome
import com.nuvio.app.features.plugins.PluginRunReason
import com.nuvio.app.features.plugins.PluginRunState
import com.nuvio.app.features.plugins.PluginSearchSummary
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.plugin_breakdown_title
import nuvio.composeapp.generated.resources.plugin_status_error
import nuvio.composeapp.generated.resources.plugin_status_found
import nuvio.composeapp.generated.resources.plugin_status_http
import nuvio.composeapp.generated.resources.plugin_status_newer
import nuvio.composeapp.generated.resources.plugin_status_no_results
import nuvio.composeapp.generated.resources.plugin_status_not_loaded
import nuvio.composeapp.generated.resources.plugin_status_retrying
import nuvio.composeapp.generated.resources.plugin_status_stopped
import nuvio.composeapp.generated.resources.plugin_status_timeout
import nuvio.composeapp.generated.resources.plugin_status_unreachable
import nuvio.composeapp.generated.resources.plugin_summary_failed
import nuvio.composeapp.generated.resources.plugin_summary_found
import nuvio.composeapp.generated.resources.plugin_summary_none
import nuvio.composeapp.generated.resources.plugin_summary_running
import nuvio.composeapp.generated.resources.plugin_summary_stopped
import nuvio.composeapp.generated.resources.plugin_summary_title
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun pluginSummaryCounts(summary: PluginSearchSummary): String {
    val failed = summary.count(PluginRunState.DOWN) + summary.count(PluginRunState.CANT_RUN)
    val running = (summary.total - summary.outcomes.size).coerceAtLeast(0)
    return listOfNotNull(
        stringResource(Res.string.plugin_summary_found, summary.count(PluginRunState.FOUND)),
        stringResource(Res.string.plugin_summary_none, summary.count(PluginRunState.NO_RESULTS)),
        stringResource(Res.string.plugin_summary_failed, failed).takeIf { failed > 0 },
        summary.count(PluginRunState.STOPPED).takeIf { it > 0 }?.let { stringResource(Res.string.plugin_summary_stopped, it) },
        running.takeIf { it > 0 }?.let { stringResource(Res.string.plugin_summary_running, it) },
    ).joinToString(", ")
}

@Composable
internal fun pluginOutcomeLabel(outcome: PluginRunOutcome): Pair<String, Color> {
    return when (outcome.state) {
        PluginRunState.FOUND -> stringResource(Res.string.plugin_status_found, outcome.streams) to Color(0xFF4CAF50)
        PluginRunState.NO_RESULTS -> stringResource(Res.string.plugin_status_no_results) to MaterialTheme.colorScheme.onSurfaceVariant
        PluginRunState.STOPPED -> stringResource(Res.string.plugin_status_stopped) to MaterialTheme.colorScheme.onSurfaceVariant
        PluginRunState.CANT_RUN -> when (outcome.reason) {
            PluginRunReason.NEWER_LIBRARY -> stringResource(Res.string.plugin_status_newer)
            else -> stringResource(Res.string.plugin_status_not_loaded)
        } to Color(0xFFFFB74D)
        PluginRunState.DOWN -> when (outcome.reason) {
            PluginRunReason.TIMEOUT -> stringResource(Res.string.plugin_status_timeout)
            PluginRunReason.HTTP -> stringResource(Res.string.plugin_status_http, outcome.httpCode ?: 0)
            PluginRunReason.UNREACHABLE -> stringResource(Res.string.plugin_status_unreachable)
            else -> stringResource(Res.string.plugin_status_error)
        } to MaterialTheme.colorScheme.error
    }
}

@Composable
internal fun PluginSearchSummaryRow(
    summary: PluginSearchSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(Res.string.plugin_summary_title, summary.total),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = pluginSummaryCounts(summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val BREAKDOWN_ORDER = listOf(
    PluginRunState.FOUND,
    PluginRunState.DOWN,
    PluginRunState.CANT_RUN,
    PluginRunState.STOPPED,
    PluginRunState.NO_RESULTS,
)

@Composable
internal fun PluginSearchBreakdownDialog(
    summary: PluginSearchSummary,
    names: Map<String, String>,
    retryingIds: Set<String> = emptySet(),
    onRetryPlugin: (String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val rows = remember(summary, names) {
        summary.outcomes.sortedWith(
            compareBy({ BREAKDOWN_ORDER.indexOf(it.state) }, { names[it.scraperId] ?: it.scraperId }),
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = stringResource(Res.string.plugin_breakdown_title))
                Text(
                    text = pluginSummaryCounts(summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(rows, key = { it.scraperId }) { outcome ->
                    val isRetrying = outcome.scraperId in retryingIds
                    val (label, color) = if (isRetrying) {
                        stringResource(Res.string.plugin_status_retrying) to MaterialTheme.colorScheme.primary
                    } else {
                        pluginOutcomeLabel(outcome)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isRetrying) { onRetryPlugin(outcome.scraperId) }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = names[outcome.scraperId] ?: outcome.scraperId.substringAfterLast(':'),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodySmall,
                            color = color,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1.3f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(Res.string.action_close))
            }
        },
    )
}
