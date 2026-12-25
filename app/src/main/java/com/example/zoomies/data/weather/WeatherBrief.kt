package com.example.zoomies.data.weather

import org.json.JSONObject

/**
 * WMO weather interpretation codes, as Open-Meteo reports them. Kept separate from the parsing
 * so the wording can be tested without a network call.
 */
object WeatherCodes {

    fun text(code: Int?): String = when (code) {
        null -> "Unknown"
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 61..67 -> "Rain"
        in 71..77 -> "Snow"
        in 80..82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "Unknown"
    }

    /** True for anything that puts water on the road (rain, drizzle, showers, storms). */
    fun isWet(code: Int?): Boolean = when (code) {
        null -> false
        in 51..67, in 80..82, in 95..99 -> true
        else -> false
    }
}

/**
 * A brief of the weather at the start of a trip: where and when it was taken, the day's range,
 * the conditions and the things that move fuel economy — headwind, rain, air density (pressure
 * and temperature). Every value is nullable: the brief must never invent a number, and a trip
 * whose lookup failed simply carries no weather.
 */
data class WeatherBrief(
    val fetchedAtMs: Long,
    val latitude: Double,
    val longitude: Double,
    /** Air temperature at the moment of the lookup, °C (also drives air density). */
    val temperatureC: Float? = null,
    val minTemperatureC: Float? = null,
    val maxTemperatureC: Float? = null,
    /** Precipitation for the day so far, mm (rolling surfaces and wet-road drag). */
    val precipitationMm: Float? = null,
    val windSpeedKmh: Float? = null,
    /** Meteorological degrees the wind blows *from*. */
    val windDirectionDeg: Float? = null,
    val humidityPercent: Float? = null,
    val pressureHpa: Float? = null,
    val weatherCode: Int? = null,
    val source: String = SOURCE
) {
    val condition: String get() = WeatherCodes.text(weatherCode)

    /** 8-point compass for where the wind comes from, e.g. "SW". */
    val windFrom: String?
        get() = windDirectionDeg?.let { deg ->
            val normalized = ((deg % 360f) + 360f) % 360f
            COMPASS[(((normalized + 22.5f) % 360f) / 45f).toInt().coerceIn(0, 7)]
        }

    /**
     * "Overcast · 6–12 °C · 3.4 mm rain · wind 12 km/h SW" — never an invented value.
     *
     * Built once per instance rather than on every read: the trip screen reads it on each
     * recomposition, and a brief is immutable by definition.
     */
    val brief: String = buildString {
        append(condition)
        val range = if (minTemperatureC != null && maxTemperatureC != null) {
            "%.0f–%.0f °C".format(minTemperatureC, maxTemperatureC)
        } else {
            temperatureC?.let { "%.0f °C".format(it) }
        }
        range?.let { append(" · ").append(it) }
        precipitationMm?.takeIf { it > 0f }?.let { append(" · %.1f mm rain".format(it)) }
        windSpeedKmh?.let {
            append(" · wind %.0f km/h".format(it))
            windFrom?.let { from -> append(' ').append(from) }
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("fetched", fetchedAtMs)
        put("lat", latitude)
        put("lon", longitude)
        temperatureC?.let { put("temp", it.toDouble()) }
        minTemperatureC?.let { put("tmin", it.toDouble()) }
        maxTemperatureC?.let { put("tmax", it.toDouble()) }
        precipitationMm?.let { put("precip", it.toDouble()) }
        windSpeedKmh?.let { put("wind", it.toDouble()) }
        windDirectionDeg?.let { put("winddeg", it.toDouble()) }
        humidityPercent?.let { put("rh", it.toDouble()) }
        pressureHpa?.let { put("press", it.toDouble()) }
        weatherCode?.let { put("code", it) }
        put("src", source)
    }

    companion object {
        const val SOURCE = "Open-Meteo"

        /** Hoisted so [windFrom] does not allocate a list on every read. */
        private val COMPASS = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

        /** Null when the object is not a weather brief (so old files simply have no weather). */
        fun fromJson(obj: JSONObject?): WeatherBrief? {
            if (obj == null) return null
            val fetched = if (obj.has("fetched")) obj.optLong("fetched", 0L) else 0L
            if (fetched <= 0L) return null
            return WeatherBrief(
                fetchedAtMs = fetched,
                latitude = obj.optDouble("lat", 0.0),
                longitude = obj.optDouble("lon", 0.0),
                temperatureC = obj.nullableFloat("temp"),
                minTemperatureC = obj.nullableFloat("tmin"),
                maxTemperatureC = obj.nullableFloat("tmax"),
                precipitationMm = obj.nullableFloat("precip"),
                windSpeedKmh = obj.nullableFloat("wind"),
                windDirectionDeg = obj.nullableFloat("winddeg"),
                humidityPercent = obj.nullableFloat("rh"),
                pressureHpa = obj.nullableFloat("press"),
                weatherCode = if (obj.has("code")) obj.optInt("code") else null,
                source = obj.optString("src", SOURCE)
            )
        }
    }
}

/** A missing (or explicitly null) numeric field parses as null, never as a fake zero. */
private fun JSONObject.nullableFloat(key: String): Float? =
    if (has(key) && !isNull(key)) getDouble(key).toFloat() else null
