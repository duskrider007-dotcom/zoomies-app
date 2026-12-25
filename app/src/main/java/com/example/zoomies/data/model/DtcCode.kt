package com.example.zoomies.data.model

enum class DtcSeverity(val label: String) {
    CRITICAL("Critical - Stop Safely"),
    MODERATE("Moderate - Service Needed"),
    MINOR("Minor - Advisory")
}

data class DtcCode(
    val code: String,
    val title: String,
    val system: String,
    val description: String,
    val possibleCauses: List<String> = emptyList(),
    val severity: DtcSeverity = DtcSeverity.MODERATE,
    val isPending: Boolean = false,
    val isPermanent: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

data class ReadinessMonitor(
    val name: String,
    val isAvailable: Boolean,
    val isComplete: Boolean
)

