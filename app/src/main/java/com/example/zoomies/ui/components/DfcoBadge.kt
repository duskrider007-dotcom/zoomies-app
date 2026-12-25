package com.example.zoomies.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.theme.SwitchbackOk
import com.example.zoomies.ui.alive.LocalMotion
import com.example.zoomies.ui.alive.Motion
import com.example.zoomies.ui.alive.MotionLevel
import com.example.zoomies.ui.alive.PillShape
import com.example.zoomies.ui.alive.glass

@Composable
fun DfcoBadge(
    isDfcoActive: Boolean,
    modifier: Modifier = Modifier
) {
    val parked = LocalMotion.current == MotionLevel.FULL
    AnimatedVisibility(
        visible = isDfcoActive,
        enter = if (parked) fadeIn(tween(Motion.QUICK)) + expandVertically(tween(Motion.QUICK)) else fadeIn(tween(Motion.QUICK)),
        exit = if (parked) fadeOut(tween(Motion.QUICK / 2)) + shrinkVertically(tween(Motion.QUICK)) else fadeOut(tween(Motion.QUICK / 2)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glass(PillShape)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Bolt,
                contentDescription = "DFCO Active",
                tint = SwitchbackOk,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "Deceleration fuel cut-off active · 0.00 L/h",
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = SwitchbackOk
            )
        }
    }
}
