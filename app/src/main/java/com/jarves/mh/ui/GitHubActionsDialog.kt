package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.network.GitHubWorkflowRun
import kotlinx.coroutines.CancellationException

@Composable
internal fun GitHubActionsDialog(
    repository: String,
    loadRuns: suspend (String) -> List<GitHubWorkflowRun>,
    onClose: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var refresh by remember(repository) { mutableIntStateOf(0) }
    var runs by remember(repository) { mutableStateOf<List<GitHubWorkflowRun>?>(null) }
    var error by remember(repository) { mutableStateOf<String?>(null) }
    LaunchedEffect(repository, refresh) {
        error = null
        runs = null
        try {
            runs = loadRuns(repository)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message.orEmpty()
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.github_actions_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(repository, style = MaterialTheme.typography.titleSmall)
                val currentError = error
                val currentRuns = runs
                when {
                    currentError != null -> Text(
                        currentError.ifBlank { stringResource(R.string.github_actions_load_failed) },
                        color = MaterialTheme.colorScheme.error,
                    )
                    currentRuns == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    currentRuns.isEmpty() -> Text(stringResource(R.string.github_actions_empty))
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(currentRuns, key = { it.id }) { run ->
                            Text(run.title.ifBlank { run.name }, style = MaterialTheme.typography.titleSmall)
                            val status = workflowStatusLabel(run)
                            Text(listOf(run.branch, status).filter(String::isNotBlank).joinToString(" · "))
                            TextButton(onClick = {
                                uriHandler.openUri("https://github.com/$repository/actions/runs/${run.id}")
                            }) { Text(stringResource(R.string.github_actions_open_logs)) }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) }
        },
        dismissButton = {
            TextButton(enabled = runs != null || error != null, onClick = { refresh++ }) {
                Text(stringResource(R.string.action_refresh))
            }
        },
    )
}

@Composable
private fun workflowStatusLabel(run: GitHubWorkflowRun): String {
    val value = run.conclusion.ifBlank { run.status }
    val label = when (value) {
        "queued", "pending", "requested" -> R.string.github_actions_queued
        "in_progress" -> R.string.github_actions_running
        "waiting", "action_required" -> R.string.github_actions_waiting
        "success" -> R.string.github_actions_success
        "failure", "timed_out", "startup_failure" -> R.string.github_actions_failure
        "cancelled" -> R.string.github_actions_cancelled
        "skipped" -> R.string.github_actions_skipped
        "completed", "neutral" -> R.string.github_actions_completed
        else -> return value.replace('_', ' ')
    }
    return stringResource(label)
}
