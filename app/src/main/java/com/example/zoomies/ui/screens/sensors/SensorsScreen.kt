package com.example.zoomies.ui.screens.sensors

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.example.zoomies.ui.components.zCard
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.PidCategory
import com.example.zoomies.data.model.SensorReading
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackRedBright
import com.example.zoomies.ui.alive.GlassSwitch
import com.example.zoomies.ui.alive.GlassTabs
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.PillShape
import com.example.zoomies.ui.alive.glass
import com.example.zoomies.ui.alive.riseIn
import com.example.zoomies.ui.components.SwitchbackHeader
import com.example.zoomies.ui.components.horizontalSafeArea
import com.example.zoomies.ui.components.isLandscapeCompact

/**
 * Every PID the app knows: search, filter by group, see the live value, switch polling on or off.
 */
@Composable
fun SensorsScreen(
    repository: TelemetryRepository,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val profile by repository.vehicleProfile.collectAsState()
    val readings by repository.sensorReadings.collectAsState()
    val enabledPids by repository.pollingScheduler.enabledPids.collectAsState()

    // Survives rotation and dark-mode recreation: a typed filter is easy to lose otherwise.
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf<PidCategory?>(null) }

    val compact = isLandscapeCompact()
    val allPids = remember { ObdPid.values().toList() }
    val filteredPids = allPids.filter { pid ->
        val matchesCategory = selectedCategory == null || pid.category == selectedCategory
        val matchesSearch = searchQuery.isBlank() ||
                pid.pidName.contains(searchQuery, ignoreCase = true) ||
                pid.code.contains(searchQuery, ignoreCase = true)
        matchesCategory && matchesSearch
    }

    Box(
        modifier = modifier
            .fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .horizontalSafeArea()
        ) {
            SwitchbackHeader(
                title = "Sensors",
                onBack = onBack,
                compact = compact,
                subtitle = "${enabledPids.size} of ${allPids.size} polled".takeIf { !compact }
            )

            if (compact) {
                // Landscape: search and category chips share one row, leaving height for the grid.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SensorSearchBar(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        modifier = Modifier.weight(0.9f)
                    )
                    CategoryChips(
                        allPids = allPids,
                        selectedCategory = selectedCategory,
                        onSelect = { selectedCategory = it },
                        modifier = Modifier.weight(1.4f)
                    )
                }
            } else {
                SensorSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .riseIn(0)
                        .padding(horizontal = 14.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                CategoryChips(
                    allPids = allPids,
                    selectedCategory = selectedCategory,
                    onSelect = { selectedCategory = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .riseIn(1)
                        .padding(horizontal = 14.dp)
                )
            }

            Spacer(modifier = Modifier.height(if (compact) 6.dp else 12.dp))

            // Sensors list: one column in portrait, two columns in landscape.
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .riseIn(2),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = LocalNavSpace.current),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (compact) {
                    items(filteredPids.chunked(2), key = { row -> row.first().code }) { rowPids ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowPids.forEach { pid ->
                                val reading = readings[pid]
                                val isEnabled = enabledPids.contains(pid)
                                SensorItemCard(
                                    pid = pid,
                                    reading = reading,
                                    unitSystem = profile.unitSystem,
                                    isEnabled = isEnabled,
                                    onToggle = { repository.setPidEnabled(pid, !isEnabled) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (rowPids.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                } else {
                    items(filteredPids, key = { it.code }) { pid ->
                        val reading = readings[pid]
                        val isEnabled = enabledPids.contains(pid)

                        SensorItemCard(
                            pid = pid,
                            reading = reading,
                            unitSystem = profile.unitSystem,
                            isEnabled = isEnabled,
                            onToggle = { repository.setPidEnabled(pid, !isEnabled) }
                        )
                    }
                }
            }
        }
    }
}

/** A glass slot to type in. */
@Composable
private fun SensorSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.height(48.dp).glass(PillShape).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(Icons.Default.Search, contentDescription = "Search", tint = SwitchbackMuted, modifier = Modifier.size(20.dp))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            textStyle = LocalTextStyle.current.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk),
            cursorBrush = SolidColor(SwitchbackRedBright),
            singleLine = true,
            modifier = Modifier.weight(1f),
            decorationBox = { innerTextField ->
                if (query.isEmpty()) Text("Search PIDs, e.g. RPM or 010D", fontSize = 16.sp, color = SwitchbackMuted, maxLines = 1)
                innerTextField()
            }
        )
    }
}

@Composable
private fun CategoryChips(
    allPids: List<ObdPid>,
    selectedCategory: PidCategory?,
    onSelect: (PidCategory?) -> Unit,
    modifier: Modifier = Modifier
) {
    val categories = PidCategory.values()
    GlassTabs(
        labels = listOf("All ${allPids.size}") + categories.map { cat -> "${cat.title} ${allPids.count { it.category == cat }}" },
        selected = selectedCategory?.let { it.ordinal + 1 } ?: 0,
        onSelect = { onSelect(if (it == 0) null else categories[it - 1]) },
        modifier = modifier,
        scrolls = true
    )
}

@Composable
private fun SensorItemCard(
    pid: ObdPid,
    reading: SensorReading?,
    unitSystem: com.example.zoomies.data.model.UnitSystem,
    isEnabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth().zCard().padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val dim = if (isEnabled) 1f else 0.5f
        Column(Modifier.weight(1f).alpha(dim)) {
            Text(pid.pidName, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
            Text("${pid.code} · ${pid.priority.name.lowercase()} priority", fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted)
        }
        Row(Modifier.alpha(dim), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                reading?.formatDisplayValue(unitSystem) ?: "—",
                fontSize = 23.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold,
                color = if (reading == null) SwitchbackMuted else SwitchbackInk
            )
            val unit = reading?.getUnit(unitSystem).orEmpty()
            if (unit.isNotEmpty()) Text(unit, fontSize = 13.sp, color = SwitchbackMuted, modifier = Modifier.padding(bottom = 3.dp))
        }
        GlassSwitch(checked = isEnabled, onCheckedChange = { onToggle() })
    }
}
