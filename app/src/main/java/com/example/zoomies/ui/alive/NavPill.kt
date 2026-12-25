package com.example.zoomies.ui.alive

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted

/** Room a page must leave under its last item so the floating bar never covers it. */
val LocalNavSpace = compositionLocalOf { 0.dp }

class NavItem(val label: String, val icon: ImageVector)

private val BarShape = RoundedCornerShape(26.dp)
val NAV_BAR_HEIGHT = 66.dp
val NAV_RAIL_WIDTH = 74.dp

/** The floating page bar. The red glass slides to the page you pick, or just appears there while driving. */
@Composable
fun NavPill(items: List<NavItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, vertical: Boolean = false) {
    val slides = LocalMotion.current == MotionLevel.FULL
    val at by animateFloatAsState(selected.toFloat(), if (slides) Motion.snap() else snap(), label = "navAt")
    BoxWithConstraints(
        (if (vertical) modifier.width(NAV_RAIL_WIDTH).fillMaxHeight() else modifier.fillMaxWidth().height(NAV_BAR_HEIGHT))
            .glass(BarShape, solid = true)
            .padding(6.dp)
    ) {
        val slot: Dp = (if (vertical) maxHeight else maxWidth) / items.size
        Box(
            Modifier
                .offset(x = if (vertical) 0.dp else slot * at, y = if (vertical) slot * at else 0.dp)
                .size(width = if (vertical) maxWidth else slot, height = if (vertical) slot else maxHeight)
                .redPill(RoundedCornerShape(20.dp))
        )
        val slots: @Composable (Modifier) -> Unit = { each ->
            items.forEachIndexed { i, item -> Slot(item, i == selected, { onSelect(i) }, each) }
        }
        if (vertical) Column(Modifier.fillMaxSize()) { slots(Modifier.weight(1f).fillMaxWidth()) }
        else Row(Modifier.fillMaxSize()) { slots(Modifier.weight(1f).fillMaxHeight()) }
    }
}

@Composable
private fun Slot(item: NavItem, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val ink by animateColorAsState(if (selected) SwitchbackInk else SwitchbackMuted, tween(Motion.QUICK), label = "navInk")
    val lift by animateFloatAsState(if (selected) 1.08f else 1f, if (LocalMotion.current == MotionLevel.FULL) Motion.snap() else snap(), label = "navLift")
    Column(
        modifier.dips(source).selectable(selected, source, null, role = Role.Tab) {
            if (!selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onClick()
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(item.icon, contentDescription = null, tint = ink, modifier = Modifier.size(23.dp).graphicsLayer { scaleX = lift; scaleY = lift })
        Text(item.label, color = ink, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}
