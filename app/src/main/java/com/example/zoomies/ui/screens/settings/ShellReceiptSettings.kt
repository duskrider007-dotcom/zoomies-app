package com.example.zoomies.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.fuel.receipts.ShellReceiptScheduler
import com.example.zoomies.data.fuel.receipts.ShellReceiptServices
import com.example.zoomies.data.fuel.receipts.ShellReceiptSettings
import com.example.zoomies.data.fuel.receipts.ShellSyncStatus
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.FieldShape
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.glassFieldColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Settings → "Shell receipts": the owner's Apps Script link and the last sync result.
 *
 * The link contains the script's secret key, so it is only ever shown masked once saved; the
 * input is trimmed and validated before saving. Removing the link stops the scheduled work but
 * keeps the receipt history, so the next link does not re-import everything.
 */
@Composable
fun ShellReceiptSettingsSection(repository: TelemetryRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember(context) { ShellReceiptServices.settings(context) }
    val store = remember(context) { ShellReceiptServices.store(context) }
    val status by store.status.collectAsState()

    var savedLink by remember { mutableStateOf(settings.load()) }
    var linkInput by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { store.ensureLoaded() }

    SettingsSection("Shell receipts") {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Logs fill-ups from your Shell EasyPay receipt emails through your Google " +
                    "Apps Script link (setup: tools/shell-receipts/README.md).",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = SwitchbackMuted
            )

            if (savedLink == null) {
                OutlinedTextField(
                    value = linkInput,
                    onValueChange = {
                        linkInput = it.trim().take(600)
                        error = null
                    },
                    label = { Text("Link") },
                    supportingText = {
                        Text("Paste the link from showZoomiesLink (it ends in ?key=…).")
                    },
                    singleLine = true,
                    isError = error != null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    shape = FieldShape,
                    colors = glassFieldColors()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PillButton(
                        text = "Save",
                        onClick = {
                            val problem = ShellReceiptSettings.validate(linkInput)
                            if (problem != null) {
                                error = problem
                            } else {
                                settings.save(linkInput)
                                savedLink = settings.load()
                                linkInput = ""
                                error = null
                                scope.launch { ShellReceiptScheduler.ensureScheduled(context) }
                                ShellReceiptScheduler.syncNow(context)
                            }
                        },
                        kind = PillKind.PRIMARY,
                        enabled = linkInput.isNotBlank()
                    )
                }
                error?.let {
                    Text(text = it, fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackAlert)
                }
            } else {
                SettingTitleBlock(
                    Icons.Default.Link,
                    "Link",
                    savedLink?.let { ShellReceiptSettings.maskedLink(it) } ?: ""
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
                    PillButton(text = "Sync now", onClick = { ShellReceiptScheduler.syncNow(context) }, kind = PillKind.QUIET)
                    PillButton(text = "Remove", onClick = {
                        settings.clear()
                        savedLink = null
                        linkInput = ""
                        error = null
                        ShellReceiptScheduler.cancelAll(context)
                    }, kind = PillKind.QUIET)
                }
            }

            Text(
                text = statusText(status),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = if (status?.error != null) SwitchbackAlert else SwitchbackMuted
            )
        }
    }
}

private fun statusText(status: ShellSyncStatus?): String {
    if (status == null) return "Not synced yet."
    status.error?.let { return "Last sync failed: $it" }

    val parts = buildList {
        val logged = status.saved + status.merged
        if (logged > 0) add("$logged logged")
        if (status.toReview > 0) add("${status.toReview} to review")
        if (status.waiting > 0) add("${status.waiting} waiting for gauge")
    }
    val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(status.atMs))
    return if (parts.isEmpty()) {
        "Last sync $time · nothing new"
    } else {
        "Last sync $time · ${parts.joinToString(" · ")}"
    }
}
