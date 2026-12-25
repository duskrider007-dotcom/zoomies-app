package com.example.zoomies.ui.screens.trips.fuel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.fuel.receipts.PendingShellReceipt
import com.example.zoomies.data.fuel.receipts.ReviewReason
import com.example.zoomies.data.fuel.receipts.ShellGrades
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.GlassDialog
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.GlassSheet
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShellReceiptReviewSheet(
    pending: List<PendingShellReceipt>,
    onAdd: (PendingShellReceipt) -> Unit,
    onEdit: (PendingShellReceipt) -> Unit,
    onSkip: (PendingShellReceipt) -> Unit,
    onSkipAll: () -> Unit,
    onDismiss: () -> Unit = {}
) {
    val ordered = remember(pending) { pending.sortedByDescending { it.receipt.pumpTimeMs } }
    var showSkipAllConfirm by remember { mutableStateOf(false) }

    GlassSheet(onDismissRequest = onDismiss, tall = true) {
        Box(modifier = Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().fillMaxSize().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Shell receipts", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk)
                        Text("Fills Zoomies couldn't confirm with the fuel gauge.", fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted)
                    }
                }
                if (ordered.isEmpty()) {
                    item {
                        GlassPanel(Modifier.fillMaxWidth()) {
                            Text("No receipts to review.", fontSize = 15.sp, color = SwitchbackMuted)
                        }
                    }
                } else {
                    items(ordered, key = { it.receipt.messageId }) { entry ->
                        ReceiptRow(entry = entry, onAdd = { onAdd(entry) }, onEdit = { onEdit(entry) }, onSkip = { onSkip(entry) })
                    }
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            PillButton("Skip all", { showSkipAllConfirm = true }, kind = PillKind.WARNING)
                        }
                    }
                }
                item { Column(modifier = Modifier.padding(bottom = 16.dp)) {} }
            }
        }
    }

    if (showSkipAllConfirm) {
        GlassDialog(
            onDismissRequest = { showSkipAllConfirm = false },
            title = "Skip all receipts?",
            buttons = {
                PillButton("Cancel", { showSkipAllConfirm = false }, kind = PillKind.QUIET)
                PillButton("Skip all", { showSkipAllConfirm = false; onSkipAll() }, kind = PillKind.WARNING)
            }
        ) {
            Text(
                "This removes ${ordered.size} receipt(s) from the review list without logging them. It does not change the fuel log.",
                color = SwitchbackMuted, fontSize = 14.sp, lineHeight = 19.sp
            )
        }
    }
}

@Composable
private fun ReceiptRow(entry: PendingShellReceipt, onAdd: () -> Unit, onEdit: () -> Unit, onSkip: () -> Unit) {
    val receipt = entry.receipt
    val resolved = ShellGrades.resolve(receipt.gradeText)
    val gradeLabel = resolved?.let { it.grade.displayName(it.octane) } ?: "grade \"${receipt.gradeText}\""
    val detail = listOfNotNull(
        gradeLabel,
        FuelFormat.litres(receipt.litres),
        receipt.pricePerLitre?.let { "$${formatFillUpDecimal(it)}/L" },
        receipt.totalFuel?.let { FuelFormat.money(it) }
    ).joinToString(" · ")

    GlassPanel(Modifier.fillMaxWidth()) {
        Text(
            buildString {
                append(pumpDateTime(receipt.pumpTimeMs))
                receipt.station?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
            },
            fontSize = 13.sp, color = SwitchbackMuted
        )
        Text(detail, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
        Text(reasonText(entry), fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (entry.reason != ReviewReason.UNKNOWN_GRADE) {
                PillButton("Add", onAdd, kind = PillKind.QUIET)
            }
            PillButton("Edit", onEdit, kind = PillKind.QUIET)
            PillButton("Skip", onSkip, kind = PillKind.WARNING)
        }
    }
}

private fun reasonText(entry: PendingShellReceipt): String = when (entry.reason) {
    ReviewReason.NO_GAUGE_DATA ->
        "No fuel-gauge readings around this fill (Zoomies wasn't recording yet?)"
    ReviewReason.GAUGE_DID_NOT_RISE ->
        "The fuel gauge didn't rise then — another vehicle or a jerry can?"
    ReviewReason.GAUGE_MISMATCH -> buildString {
        append("Gauge rose about ")
        val rise = entry.gaugeRiseLitres
        append(if (rise != null) String.format(Locale.US, "%.1f", rise) else "?")
        append(" L; the receipt says ")
        append(String.format(Locale.US, "%.2f", entry.receipt.litres))
        append(" L")
    }
    ReviewReason.UNKNOWN_GRADE ->
        "Unrecognised grade \"${entry.receipt.gradeText}\" — choose it with Edit"
}

private fun pumpDateTime(ms: Long): String =
    SimpleDateFormat("MMM d · HH:mm", Locale.US).format(Date(ms))
