package com.example.zoomies.ui.alive

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackPine

/** Sheets and dialogs sit in their own window, so they carry their own dark glass. */
private val SheetGlass = Color(0xFF141619)

/**
 * A bottom sheet in the app's glass, with the red glow of the road along its top edge. [tall] sheets
 * take most of the screen whatever they hold; the height goes on the content, because a height on
 * the sheet itself leaves it hanging above the bottom edge.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlassSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    tall: Boolean = false,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    content: @Composable ColumnScope.() -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = SheetGlass,
        contentColor = SwitchbackInk,
        scrimColor = Color.Black.copy(alpha = 0.62f),
        dragHandle = {
            Box(
                Modifier.fillMaxWidth().drawBehind {
                    drawRect(
                        Brush.radialGradient(
                            listOf(SwitchbackPine.copy(alpha = 0.26f), Color.Transparent),
                            center = Offset(size.width / 2, 0f), radius = size.width * 0.5f
                        ),
                        size = Size(size.width, size.width * 0.5f)
                    )
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.35f), Color.Transparent)),
                        size = Size(size.width, 1.dp.toPx())
                    )
                    drawRoundRect(
                        Color.White.copy(alpha = 0.30f), Offset(size.width / 2 - 18.dp.toPx(), 12.dp.toPx()),
                        Size(36.dp.toPx(), 4.dp.toPx()), CornerRadius(2.dp.toPx())
                    )
                }.heightIn(min = 28.dp)
            )
        }
    ) {
        CompositionLocalProvider(LocalBackdrop provides null) {
            Column(if (tall) Modifier.fillMaxHeight(0.92f) else Modifier, content = content)
        }
    }
}

/** A question in dark glass that grows the last little way into place. Buttons read left to right, main one last. */
@Composable
fun GlassDialog(
    onDismissRequest: () -> Unit,
    title: String,
    buttons: @Composable RowScope.() -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest, properties) {
        val moves = LocalMotion.current == MotionLevel.FULL
        val shown = remember { Animatable(if (moves) 0f else 1f) }
        LaunchedEffect(Unit) { shown.animateTo(1f, Motion.snap()) }
        CompositionLocalProvider(LocalBackdrop provides null) {
            Column(
                Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val k = 0.92f + 0.08f * shown.value
                        scaleX = k; scaleY = k; alpha = shown.value.coerceIn(0f, 1f)
                    }
                    .glass(RoundedCornerShape(26.dp), solid = true)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(title, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk)
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp), content = content
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = buttons
                )
            }
        }
    }
}
