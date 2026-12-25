package com.example.zoomies.ui.components

/** One value-over-label stat on a dashboard card. Pure data so JVM tests can use it. */
data class StatCell(
    val label: String,
    val value: String,
    val unit: String = "",
    val alert: Boolean = false
)
