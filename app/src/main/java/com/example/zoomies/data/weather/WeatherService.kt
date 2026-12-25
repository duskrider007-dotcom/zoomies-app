package com.example.zoomies.data.weather

import android.util.Log
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Looks up the day's weather for a trip with Open-Meteo.
 *
 * Open-Meteo is keyless and free for non-commercial use, which is why it is used here: a weather
 * lookup must never be the thing that stops a trip from being recorded, so the whole call is
 * best-effort and every failure returns null (a trip without weather is fine; a fake 0 °C is not).
 *
 * The trip only needs one small brief, so this asks for exactly that: the current conditions
 * plus the day's min/max, precipitation and dominant code at the trip's own coordinates.
 */
class WeatherService(
    /** Injected so the parsing/assembly path can be tested without touching the network. */
    private val fetch: suspend (String) -> String? = { url -> httpGet(url) }
) {

    suspend fun dailyBrief(
        latitude: Double,
        longitude: Double,
        fetchedAtMs: Long = System.currentTimeMillis()
    ): WeatherBrief? {
        val body = runCatching { fetch(url(latitude, longitude)) }.getOrNull() ?: return null
        return runCatching { parse(body, latitude, longitude, fetchedAtMs) }
            .onFailure { Log.w(TAG, "Could not parse the weather response", it) }
            .getOrNull()
    }

    companion object {
        private const val TAG = "WeatherService"
        const val ENDPOINT = "https://api.open-meteo.com/v1/forecast"
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 8_000

        /**
         * Request the current conditions and the day's summary. `timezone=auto` makes the daily
         * block cover the driver's own day, not UTC's.
         */
        fun url(latitude: Double, longitude: Double): String = buildString {
            append(ENDPOINT)
            append("?latitude=").append(String.format(Locale.US, "%.6f", latitude))
            append("&longitude=").append(String.format(Locale.US, "%.6f", longitude))
            append("&current=temperature_2m,relative_humidity_2m,weather_code,")
            append("wind_speed_10m,wind_direction_10m,pressure_msl")
            append("&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum")
            append("&timezone=auto&forecast_days=1")
        }

        /**
         * Builds a brief from an Open-Meteo response. The day's code describes the day; when the
         * daily block is missing (e.g. a forecast gap) the current code is used instead. Missing
         * numbers stay null so the card can say "—" rather than a made-up value.
         */
        fun parse(json: String, latitude: Double, longitude: Double, fetchedAtMs: Long): WeatherBrief? {
            val root = JSONObject(json)
            val current = root.optJSONObject("current")
            val daily = root.optJSONObject("daily")

            fun currentFloat(key: String): Float? =
                if (current != null && current.has(key) && !current.isNull(key)) {
                    current.getDouble(key).toFloat()
                } else null

            fun dailyFloat(key: String): Float? {
                val arr = daily?.optJSONArray(key) ?: return null
                if (arr.length() == 0 || arr.isNull(0)) return null
                return arr.getDouble(0).toFloat()
            }

            fun dailyInt(key: String): Int? {
                val arr = daily?.optJSONArray(key) ?: return null
                if (arr.length() == 0 || arr.isNull(0)) return null
                return arr.getInt(0)
            }

            val code = dailyInt("weather_code")
                ?: if (current != null && current.has("weather_code") && !current.isNull("weather_code")) {
                    current.getInt("weather_code")
                } else {
                    null
                }
            val min = dailyFloat("temperature_2m_min")
            val max = dailyFloat("temperature_2m_max")
            val temp = currentFloat("temperature_2m")
            val precip = dailyFloat("precipitation_sum")

            // Nothing usable at all: treat as no data instead of storing an empty shell.
            if (code == null && min == null && max == null && temp == null && precip == null) return null

            return WeatherBrief(
                fetchedAtMs = fetchedAtMs,
                latitude = latitude,
                longitude = longitude,
                temperatureC = temp,
                minTemperatureC = min,
                maxTemperatureC = max,
                precipitationMm = precip,
                windSpeedKmh = currentFloat("wind_speed_10m"),
                windDirectionDeg = currentFloat("wind_direction_10m"),
                humidityPercent = currentFloat("relative_humidity_2m"),
                pressureHpa = currentFloat("pressure_msl"),
                weatherCode = code
            )
        }

        /** Blocking GET; callers run it off the main thread. Null on any failure. */
        private fun httpGet(url: String): String? {
            var connection: HttpURLConnection? = null
            return try {
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "Zoomies/1.0 (OBD trip logging)")
                }
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    Log.w(TAG, "Weather lookup failed with HTTP ${connection.responseCode}")
                    null
                } else {
                    connection.inputStream.bufferedReader().use { it.readText() }
                }
            } catch (e: IOException) {
                Log.w(TAG, "Weather lookup failed", e)
                null
            } finally {
                runCatching { connection?.disconnect() }
            }
        }
    }
}
