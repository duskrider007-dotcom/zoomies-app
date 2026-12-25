package com.example.zoomies

import com.example.zoomies.data.hypermiling.TelemetrySample
import com.example.zoomies.data.hypermiling.TripRecorder
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.weather.WeatherBrief
import com.example.zoomies.data.weather.WeatherCodes
import com.example.zoomies.data.weather.WeatherService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Every trip carries a brief of the day's weather, because weather is a real input to fuel
 * economy (cold air is denser, rain raises rolling resistance, headwind adds load). These tests
 * cover the wording, the Open-Meteo parsing, the round-trip through the trip file, and the two
 * ways a brief reaches a trip: during recording, or patched in afterwards for a short drive.
 */
class WeatherBriefTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** A trimmed but realistic Open-Meteo response. */
    private val sampleResponse = """
        {
          "latitude": 51.23,
          "longitude": -121.23,
          "timezone": "America/Vancouver",
          "current": {
            "time": "2026-11-03T06:00",
            "temperature_2m": 6.4,
            "relative_humidity_2m": 91,
            "weather_code": 61,
            "wind_speed_10m": 18.5,
            "wind_direction_10m": 232,
            "pressure_msl": 1004.6
          },
          "daily": {
            "time": ["2026-11-03"],
            "weather_code": [63],
            "temperature_2m_max": [8.9],
            "temperature_2m_min": [3.1],
            "precipitation_sum": [12.4]
          }
        }
    """.trimIndent()

    private fun brief(fetchedAtMs: Long = 1_700_000_000_000L): WeatherBrief =
        WeatherService.parse(sampleResponse, 51.2345, -121.2345, fetchedAtMs)!!

    // --- Wording ---------------------------------------------------------------------------

    @Test
    fun wmoCodesReadLikeWeather() {
        assertEquals("Clear", WeatherCodes.text(0))
        assertEquals("Overcast", WeatherCodes.text(3))
        assertEquals("Rain", WeatherCodes.text(61))
        assertEquals("Rain showers", WeatherCodes.text(80))
        assertEquals("Thunderstorm", WeatherCodes.text(95))
        assertEquals("Unknown", WeatherCodes.text(null))
        assertTrue(WeatherCodes.isWet(61))
        assertFalse(WeatherCodes.isWet(0))
        assertFalse(WeatherCodes.isWet(null))
    }

    @Test
    fun briefIsOneShortLine() {
        assertEquals(
            "Rain · 3–9 °C · 12.4 mm rain · wind 19 km/h SW",
            brief().brief
        )
    }

    // --- Parsing ---------------------------------------------------------------------------

    @Test
    fun parsesAnOpenMeteoResponse() {
        val w = brief()
        assertEquals(6.4f, w.temperatureC!!, 0.001f)
        assertEquals(3.1f, w.minTemperatureC!!, 0.001f)
        assertEquals(8.9f, w.maxTemperatureC!!, 0.001f)
        assertEquals(12.4f, w.precipitationMm!!, 0.001f)
        assertEquals(18.5f, w.windSpeedKmh!!, 0.001f)
        assertEquals(91f, w.humidityPercent!!, 0.001f)
        assertEquals(1004.6f, w.pressureHpa!!, 0.001f)
        assertEquals("Rain", w.condition)
        assertEquals(WeatherBrief.SOURCE, w.source)
    }

    @Test
    fun currentOnlyResponseStillParses() {
        val json = """
            {"current":{"temperature_2m":2.0,"weather_code":0,"wind_speed_10m":4.0}}
        """.trimIndent()
        val w = WeatherService.parse(json, 45.0, -75.0, 123L)!!
        assertEquals("Clear", w.condition)
        assertEquals(2.0f, w.temperatureC!!, 0.001f)
        assertNull("A missing daily range stays null, never 0", w.minTemperatureC)
        assertNull(w.precipitationMm)
    }

    @Test
    fun anEmptyResponseIsNoWeather() {
        assertNull(WeatherService.parse("{}", 45.0, -75.0, 1L))
        assertNull(WeatherService.parse("""{"current":{}}""", 45.0, -75.0, 1L))
    }

    @Test
    fun theServiceUsesTheKeylessOpenMeteoEndpoint() {
        val url = WeatherService.url(51.234512, -121.234577)
        assertTrue(url.startsWith(WeatherService.ENDPOINT))
        assertTrue("coordinates must be sent", url.contains("latitude=51.234512"))
        assertTrue(url.contains("longitude=-121.234577"))
        assertTrue("the day's summary is what the trip needs", url.contains("daily="))
    }

    @Test
    fun aFailedLookupReturnsNullInsteadOfThrowing() = runBlocking {
        val service = WeatherService(fetch = { null })
        assertNull(service.dailyBrief(49.0, -122.0))
        val offline = WeatherService(fetch = { error("no network") })
        assertNull(offline.dailyBrief(49.0, -122.0))
    }

    // --- Storage ---------------------------------------------------------------------------

    @Test
    fun theBriefSurvivesTheTripFile() {
        val trip = TripSession(
            id = "weather-trip",
            startTime = 1_000_000L,
            endTime = 1_600_000L,
            distanceKm = 12.4f,
            weather = brief()
        )
        val parsed = TripSession.fromJsonString(trip.toJsonString())!!
        assertNotNull(parsed.weather)
        assertEquals("Rain · 3–9 °C · 12.4 mm rain · wind 19 km/h SW", parsed.weather!!.brief)

        // The summary sidecar carries it too, so the list entry knows the weather.
        val summary = TripSession.fromJsonString(trip.toSummaryJsonString())!!
        assertEquals("Rain", summary.weather?.condition)
    }

    @Test
    fun aTripWithoutWeatherStaysWithoutWeather() {
        val parsed = TripSession.fromJsonString(TripSession(id = "dry").toJsonString())!!
        assertNull(parsed.weather)
    }

    // --- CSV export ------------------------------------------------------------------------

    private fun csvTrips(weather: WeatherBrief?): List<List<String>> {
        val points = (0 until 3).map { i ->
            TripPoint(
                timestamp = 1_000L + i * 1000L,
                latitude = 49.0 + i * 0.001,
                longitude = -122.0 - i * 0.001,
                speedKmh = 40f,
                isDfcoActive = false
            )
        }
        val trip = TripSession(
            id = "csv", startTime = 1_000L, endTime = 4_000L, points = points, weather = weather
        )
        return trip.toCsvString().trim().lines().map { it.split(",") }
    }

    @Test
    fun theCsvCarriesTheWeatherOnceOnTheFirstRow() {
        val rows = csvTrips(brief())
        val header = rows[0]
        val weatherCol = header.indexOf("Weather")
        assertTrue("the weather columns exist", weatherCol >= 0)
        assertTrue(header.contains("Weather_Precip_mm"))

        // Appending columns must not break the shape of the existing rows.
        rows.forEach { assertEquals("every row has the header's column count", header.size, it.size) }

        assertEquals(
            "Rain · 3–9 °C · 12.4 mm rain · wind 19 km/h SW",
            rows[1][weatherCol]
        )
        assertEquals("6.4", rows[1][header.indexOf("Weather_Temp_C")])
        assertEquals("3.1", rows[1][header.indexOf("Weather_Min_C")])
        assertEquals("8.9", rows[1][header.indexOf("Weather_Max_C")])
        assertEquals("12.4", rows[1][header.indexOf("Weather_Precip_mm")])
        assertEquals("18.5", rows[1][header.indexOf("Weather_Wind_kmh")])
        assertEquals("232.0", rows[1][header.indexOf("Weather_Wind_Dir_deg")])
        assertEquals("91.0", rows[1][header.indexOf("Weather_Humidity_pct")])
        assertEquals("1004.6", rows[1][header.indexOf("Weather_Pressure_hPa")])

        // It is one brief per trip: the per-second rows stay empty.
        assertEquals("", rows[2][weatherCol])
        assertEquals("", rows[3][header.indexOf("Weather_Precip_mm")])
    }

    @Test
    fun theCsvLeavesTheWeatherColumnsBlankWithoutALookup() {
        val rows = csvTrips(weather = null)
        val weatherCol = rows[0].indexOf("Weather")
        assertTrue(weatherCol >= 0)
        rows.drop(1).forEach { assertEquals("", it[weatherCol]) }
    }


    // --- Recording paths -------------------------------------------------------------------

    @Test
    fun weatherRecordedDuringTheTripReachesTheFinishedTrip() {
        val recorder = TripRecorder(tmp.newFolder("trips"), tmp.newFolder("exports"))
        recorder.awaitReady()
        recorder.startTrip()
        recorder.recordSample(
            TelemetrySample(timestampMs = 1_000_000L, obdSpeedKmh = 40f, fuelFlowLph = 3f, rpm = 1500f)
        )
        recorder.recordWeather(brief())
        // A second lookup (e.g. after a re-run) must not replace the first brief.
        recorder.recordWeather(brief().copy(temperatureC = 99f))
        val finished = recorder.finishTrip()
        recorder.flushPendingWrites()

        assertNotNull(finished)
        assertEquals(6.4f, finished!!.weather!!.temperatureC!!, 0.001f)
        val historyEntry = recorder.tripHistory.value.first { it.id == finished.id }
        assertEquals("the list entry knows the weather too", "Rain", historyEntry.weather?.condition)
    }

    @Test
    fun aShortTripCanGetItsWeatherAfterwards() {
        val recorder = TripRecorder(tmp.newFolder("trips"), tmp.newFolder("exports"))
        recorder.awaitReady()
        recorder.startTrip()
        recorder.recordSample(
            TelemetrySample(
                timestampMs = 1_000_000L,
                obdSpeedKmh = 30f,
                gpsSpeedKmh = 30f,
                fuelFlowLph = 2.5f,
                rpm = 1200f,
                latitude = 51.2345,
                longitude = -121.2345,
                horizontalAccuracyM = 4f
            )
        )
        val finished = recorder.finishTrip()!!
        recorder.flushPendingWrites()
        assertNull("the lookup had not landed yet", finished.weather)

        val anchor = finished.geoPoints.first()
        val late = WeatherService.parse(
            sampleResponse, anchor.latitude!!, anchor.longitude!!, 1_700_000_000_000L
        )!!
        assertTrue("the saved trip accepts a late brief", recorder.updateWeather(finished.id, late))

        val reloaded = recorder.loadFullTripBlocking(finished.id)!!
        assertEquals("Rain", reloaded.weather?.condition)
        assertTrue("and the list entry is updated", recorder.tripHistory.value.first { it.id == finished.id }.weather != null)

        assertFalse("an existing brief is never overwritten", recorder.updateWeather(finished.id, late))
    }

    @Test
    fun pointsWithoutACoordinateProvideNoAnchor() {
        val trip = TripSession(
            id = "no-gps",
            points = listOf(
                TripPoint(timestamp = 1L, speedKmh = 10f, isDfcoActive = false)
            )
        )
        assertTrue("no GPS means no place to ask about", trip.geoPoints.isEmpty())
    }
}
