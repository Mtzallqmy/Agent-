package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.runtime.AntigravitySetupPrompt
import com.jarves.mh.runtime.AntigravitySetupStep

@Composable
internal fun AntigravitySetupDialog(prompt: AntigravitySetupPrompt, respond: (Boolean) -> Unit) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = { respond(false) },
        title = { Text(stringResource(R.string.rt_agy_setup_review)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        when (prompt.step) {
                            AntigravitySetupStep.LICENSE -> R.string.rt_agy_setup_license
                            AntigravitySetupStep.TERMS -> R.string.rt_agy_setup_terms
                            AntigravitySetupStep.TRUST -> R.string.rt_agy_setup_trust
                        },
                    ),
                )
                prompt.details?.let { Text(it) }
                if (prompt.step == AntigravitySetupStep.TERMS) {
                    TextButton(onClick = { uriHandler.openUri("https://antigravity.google/terms") }) {
                        Text(stringResource(R.string.rt_agy_read_terms))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { respond(true) }) { Text(stringResource(R.string.action_continue)) }
        },
        dismissButton = {
            TextButton(onClick = { respond(false) }) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
