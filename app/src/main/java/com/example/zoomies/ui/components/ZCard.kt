package com.example.zoomies.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.RollingText
import com.example.zoomies.ui.alive.glass

/** The shared panel surface: smoked glass over the night road. */
fun Modifier.zCard(): Modifier = glass()

/** Small muted heading at the top of a card. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        color = SwitchbackMuted
    )
}

/**
 * One value-over-label stat cell. The unit sits right after the value and is omitted
 * when the value is "—" (unknown is never shown with a unit, and never as 0).
 */
@Composable
fun StatCellView(cell: StatCell, modifier: Modifier = Modifier, valueColor: androidx.compose.ui.graphics.Color? = null) {
    val resolvedColor = valueColor ?: if (cell.alert) SwitchbackAlert else SwitchbackInk
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            RollingText(
                text = cell.value,
                style = LocalTextStyle.current.copy(fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
                color = resolvedColor
            )
            if (cell.unit.isNotEmpty() && cell.value != "—") {
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    text = cell.unit,
                    fontSize = 13.sp,
                    color = SwitchbackMuted,
                    maxLines = 1
                )
            }
        }
        Text(
            text = cell.label,
            fontSize = 13.sp,
            color = SwitchbackMuted,
            maxLines = 1
        )
    }
}
