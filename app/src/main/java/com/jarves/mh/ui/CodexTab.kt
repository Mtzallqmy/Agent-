package com.jarves.mh.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.runtime.CodexAction
import com.jarves.mh.runtime.CodexConnection
import com.jarves.mh.runtime.CodexDriver
import com.jarves.mh.runtime.CodexState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CodexTab(driver: CodexDriver, project: String) = key(project) {
    var connection by remember { mutableStateOf<CodexConnection?>(null) }
    var snapshot by remember { mutableStateOf<CodexState?>(null) }
    var address by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    fun accept(client: CodexConnection, next: CodexState) {
        if (connection === client && next.revision >= (snapshot?.revision ?: 0)) snapshot = next
    }

    fun change(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    // Re-entering the tab or reconnecting may read state only. No persisted action queue.
    LaunchedEffect(refresh) {
        busy = true
        failed = false
        snapshot = null
        try {
            connection = withContext(Dispatchers.IO) { driver.configured(project) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            busy = false
        }
    }
    LaunchedEffect(connection, refresh, busy, failed) {
        val client = connection ?: return@LaunchedEffect
        if (busy || failed) return@LaunchedEffect
        try {
            do {
                val next = client.perform(CodexAction.STATE, snapshot)
                accept(client, next)
            } while (!next.canStart && next.status != "disconnected")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(stringResource(R.string.codex_remote), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.codex_notice))
            SelectionContainer { Text("ID   $project", fontFamily = FontFamily.Monospace) }
        }
        val client = connection
        if (failed || snapshot?.status == "disconnected") item {
            Text(stringResource(R.string.codex_error), color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { refresh++ }, enabled = !busy) { Text(stringResource(R.string.action_retry)) }
        }
        if (client == null) {
            item {
                OutlinedTextField(address, { address = it }, label = { Text("https://host:8443") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(token, { token = it }, label = { Text(stringResource(R.string.codex_token)) },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(enabled = !busy && token.isNotBlank() && address.isNotBlank(), onClick = {
                    change {
                        connection = withContext(Dispatchers.IO) { driver.configure(project, address, token) }
                        token = ""
                    }
                }) { Text(stringResource(R.string.rea_connect)) }
            }
        } else {
            val state = snapshot
            item {
                Text(client.origin)
                Text(state?.root.orEmpty(), fontFamily = FontFamily.Monospace)
                if (state == null && !failed || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton(enabled = !busy, onClick = {
                    change {
                        withContext(Dispatchers.IO) { driver.disconnect(project) }
                        connection = null
                        snapshot = null
                        prompt = ""
                    }
                }) { Text(stringResource(R.string.codex_disconnect)) }
            }
            if (state == null || failed) return@LazyColumn
            fun act(action: CodexAction) = change {
                val next = client.perform(action, state, prompt)
                accept(client, next)
                if (action == CodexAction.START) prompt = ""
            }
            item {
                val label = when (state.status) {
                    "approval" -> R.string.vm_waiting_approval
                    "completed" -> R.string.github_actions_completed
                    "failed" -> R.string.github_actions_failure
                    "interrupted" -> R.string.github_actions_cancelled
                    "running" -> R.string.github_actions_running
                    "ready" -> R.string.codex_ready
                    "cancelling" -> R.string.codex_cancelling
                    else -> R.string.github_actions_waiting
                }
                Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
                if (state.result.isNotBlank()) Text(stringResource(R.string.codex_result, state.result))
                if (state.canCancel) OutlinedButton(enabled = !busy, onClick = { act(CodexAction.CANCEL) }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
            items(state.text.chunked(3000)) { SelectionContainer { Text(it) } }
            if (state.diff.isNotBlank()) {
                item { Text(stringResource(R.string.tab_changes), style = MaterialTheme.typography.titleMedium) }
                items(state.diff.chunked(3000)) { SelectionContainer { Text(it, fontFamily = FontFamily.Monospace) } }
            }
            if (state.status == "approval") item {
                OutlinedButton(enabled = !busy, onClick = { act(CodexAction.DECLINE) }) { Text(stringResource(R.string.ws_reject)) }
                Button(enabled = !busy, onClick = { act(CodexAction.ACCEPT) }) { Text(stringResource(R.string.codex_write)) }
            }
            if (state.canStart) item {
                OutlinedTextField(prompt, { prompt = it }, modifier = Modifier.fillMaxWidth(), maxLines = 8,
                    label = { Text(stringResource(R.string.codex_prompt)) })
                Button(enabled = !busy && prompt.isNotBlank() && prompt.length <= 16000,
                    onClick = { act(CodexAction.START) }) { Text(stringResource(R.string.codex_send)) }
            }
        }
    }
}
