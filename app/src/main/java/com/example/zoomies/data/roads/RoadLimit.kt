package com.example.zoomies.data.roads

/**
 * The speed limit of the road the car is on. [posted] is false when the map has no sign for it
 * and the number is a guess or the pace the driver is keeping.
 */
data class RoadLimit(val kmh: Int, val posted: Boolean)
