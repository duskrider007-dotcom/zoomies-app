package com.example.zoomies.data.hypermiling

import android.content.Context
import android.util.Log
import com.example.zoomies.data.model.EcuStatusSnapshot
import com.example.zoomies.data.model.MisfireSnapshot
import com.example.zoomies.data.model.Mode06MonitorRecord
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.motion.MotionFrame
import com.example.zoomies.data.weather.WeatherBrief
import org.json.JSONObject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One telemetry sample handed to the trip recorder, stamped with the time its data was read.
 * Nullable values mean "not available or not fresh" and are never integrated.
 */
data class TelemetrySample(
    val timestampMs: Long,
    /** Fresh OBD vehicle speed, already multiplied by the speed correction factor. */
    val obdSpeedKmh: Float?,
    /** Fresh GPS ground speed; used for distance only when OBD speed is unavailable. */
    val gpsSpeedKmh: Float? = null,
    /** Fuel flow in L/h; null when unknown. */
    val fuelFlowLph: Float?,
    val instantLPer100Km: Float = 0f,
    val isDfco: Boolean = false,
    val rpm: Float? = null,
    val load: Float? = null,
    val throttle: Float? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val horizontalAccuracyM: Float? = null,
    val altitudeMslM: Double? = null,
    val altitudeEllipsoidM: Double? = null,
    val verticalAccuracyM: Float? = null,
    val gpsAgeMs: Long? = null,
    val obdAgeMs: Long? = null,
    val ignitionTiming: Float? = null,
    val coolantTempC: Float? = null,
    val intakeAirTempC: Float? = null,
    val shortTermFuelTrim: Float? = null,
    val longTermFuelTrim: Float? = null,
    val commandedLambda: Float? = null,
    val measuredLambda: Float? = null,
    val mafGPerSec: Float? = null,
    val intakeMapKpa: Float? = null,
    val fuelRailPressureBar: Float? = null,
    val knockRetard: Float? = null,
    val isLugging: Boolean = false,
    val isAboutToLug: Boolean = false,
    val fill: Float? = null,
    val fillSource: String? = null,
    val absoluteLoadPercent: Float? = null,
    val baroKpa: Float? = null,
    val pedalPercent: Float? = null,
    val knockFlagged: Boolean = false,
    val fuelSystemStatus: Float? = null,
    val controlModuleVoltage: Float? = null,
    val fuelLevelPercent: Float? = null,
    val ambientAirTempC: Float? = null,
    val catalystTempC: Float? = null,
    val evapPurgePercent: Float? = null,
    val evapVaporPressurePa: Float? = null,
    val motion: MotionFrame? = null,
    val motionSlopePercent: Float? = null,
    val unsupportedPids: List<String> = emptyList()
) {
    val hasFreshObd: Boolean get() = obdSpeedKmh != null || rpm != null
}

/**
 * Records trips from [TelemetrySample]s.
 *
 * Distance and fuel are trapezoidal integrals over consecutive samples using each
 * sample's own timestamp. Intervals longer than [TripMath.MAX_INTEGRATION_GAP_MS] are
 * skipped rather than stretched, and duplicate or out-of-order timestamps add nothing.
 * This replaces the previous per-call accumulator, whose 10 ms minimum step and use of
 * stale values inflated distance and fuel.
 */
class TripRecorder(
    private val tripsDir: File,
    private val exportsDir: File
) {
    constructor(context: Context) : this(File(context.filesDir, "trips"), File(context.cacheDir, "trip_exports"))

    /** Pre-journal crash file (whole trip rewritten every 30 s); still read for recovery. */
    private val legacyActiveTripFile = File(tripsDir, "active_trip.json")
    /**
     * Crash journal, append-only: "S<json>" lines hold the latest summary (no points),
     * "P<json>" lines hold points added since the previous checkpoint. Appending avoids
     * re-serialising the whole trip every 30 s.
     */
    private val journalFile = File(tripsDir, "active_trip.journal")
    /** One small summary per trip, so the history list never has to parse the point logs. */
    private val indexDir = TripFiles.indexDir(tripsDir)
    private var journaledPoints = 0
    private val lock = Any()
    private val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "TripRecorderIO").apply { isDaemon = true } }

    // Startup is asynchronous: parsing 40+ full trip files in a constructor froze the UI for
    // seconds. `recoveryLatch` opens once current-trip recovery (the only startup step that
    // touches mutable trip state) is done; `readyLatch` opens when the history list is loaded.
    private val recoveryLatch = CountDownLatch(1)
    private val readyLatch = CountDownLatch(1)
    @Volatile private var ready = false

    private val currentTripPoints = ArrayList<TripPoint>()

    // Mode 06 misfire counters read during the trip (start + every 5 minutes), plus whether the
    // ECU supports them at all (so a "not supported" trip is distinguishable from too short).
    private val misfireSnapshots = ArrayList<MisfireSnapshot>()
    @Volatile private var misfireSupported: Boolean? = null

    // Quiet ECU status reads (once after start, then 0101 every 15 min) and the daily full
    // Mode 06 monitor read. Both are small and live in the summary sidecar too.
    private val ecuStatus = ArrayList<EcuStatusSnapshot>()
    private var mode06Monitors: List<Mode06MonitorRecord> = emptyList()

    /** The day's weather at the start of this trip; null until the lookup lands (or fails). */
    @Volatile private var weatherBrief: WeatherBrief? = null

    // Knock thresholds come from the vehicle profile (see setKnockThresholds).
    @Volatile private var knockIgnoreDeg = KnockEpisodeTracker.DEFAULT_IGNORE_DEG
    @Volatile private var knockHardPullFill = KnockEpisodeTracker.DEFAULT_HARD_PULL_FILL
    private var knockTracker = KnockEpisodeTracker(knockIgnoreDeg, knockHardPullFill)

    private val _currentTrip = MutableStateFlow<TripSession?>(null)
    val currentTrip: StateFlow<TripSession?> = _currentTrip.asStateFlow()

    /** Copy of the running trip's points, for drawing its route. Empty when nothing is recording. */
    fun currentPoints(): List<TripPoint> = synchronized(lock) {
        if (_currentTrip.value == null) emptyList() else ArrayList(currentTripPoints)
    }

    private val _tripHistory = MutableStateFlow<List<TripSession>>(emptyList())
    /**
     * Completed trips in newest-first order, without point logs (see [TripSession.toSummary]).
     * Use [loadFullTrip] / [loadFullTripBlocking] when the points are needed.
     */
    val tripHistory: StateFlow<List<TripSession>> = _tripHistory.asStateFlow()

    private val _finishedTrips = MutableSharedFlow<TripSession>(extraBufferCapacity = 8)
    /**
     * Completed trips as they are written, so the repository can react (fuel assignment,
     * fill-up detection) without TripRecorder needing to know about those layers.
     */
    val finishedTrips: SharedFlow<TripSession> = _finishedTrips.asSharedFlow()

    /** Ids of trips finalized by crash recovery at startup; full trips are reloaded from disk on demand. */
    private val recoveredAtStartupIds = CopyOnWriteArrayList<String>()

    /**
     * [finishedTrips] plus trips finalized by crash recovery at startup. Recovery runs before any
     * collector can subscribe, so those trips are delivered from a list instead of the shared
     * flow. Each collector receives each recovered trip once (loaded from disk with its points).
     */
    fun finishedTripsIncludingRecovered(): Flow<TripSession> = channelFlow {
        launch(start = CoroutineStart.UNDISPATCHED) { _finishedTrips.collect { send(it) } }
        withContext(Dispatchers.IO) {
            try {
                recoveryLatch.await()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        for (id in recoveredAtStartupIds) {
            loadFullTrip(id)?.let { send(it) }
        }
    }

    /**
     * Invoked after a trip is deleted, on the deleting thread, so owners can drop derived data
     * (the fuel log keeps a per-trip record). TripRecorder stays independent of the fuel layer.
     */
    @Volatile
    var onTripDeleted: ((String) -> Unit)? = null

    // Integration state
    private var prevSampleTime = 0L
    private var prevSpeedKmh: Float? = null
    private var prevFuelLph: Float? = null
    private var prevIdle = false
    private var prevDfco = false
    private var prevRawGpsKmh = 0f
    private var lastActiveSampleTime = 0L

    private var distanceKm = 0.0
    private var fuelKnownDistanceKm = 0.0
    private var fuelLiters = 0.0
    private var idleFuelLiters = 0.0
    private var idleSeconds = 0.0
    private var dfcoSeconds = 0.0
    private var maxSpeedKmh = 0f

    // GPS distance cross-check
    private var gpsAnchorLat: Double? = null
    private var gpsAnchorLon: Double? = null
    private var gpsDistanceKm = 0.0

    // GPS vs OBD speed check (tire calibration)
    private var speedCheckGpsSum = 0.0
    private var speedCheckObdSum = 0.0
    private var speedCheckSamples = 0
    private var speedCheckPrevTime = 0L

    // Tire setting in use (set by the repository from the vehicle profile)
    @Volatile private var tireCorrection = 1f
    @Volatile private var tireLabel: String? = null

    // Acceleration (g) from OBD speed
    private var accelPrevSpeed: Float? = null
    private var accelPrevTime = 0L
    private var accelerationG = 0f

    // Road slope from MSL altitude
    private var slopeBaseAlt: Double? = null
    private var slopeBaseDistanceKm = 0.0
    private var slopePercent = 0f
    @Volatile private var slopeAtMs = 0L

    // Motion frames since the last written point, joined as one longer frame.
    private var pendingMotion: MotionFrame? = null

    private var lastPointTime = 0L
    private var lastPointLugState = 0
    private var lastPointKnockFlag = false
    private var lastPointObdStale = false
    private var pointsTruncated = false
    private var lastEmitTime = 0L
    private var lastAutosaveTime = 0L

    init {
        if (!tripsDir.exists()) tripsDir.mkdirs()
        indexDir.mkdirs()
        // Never on the caller's thread: the repository is constructed from MainActivity.onCreate,
        // from a broadcast receiver and from the foreground service.
        ioExecutor.execute { initialize() }
    }

    /**
     * Crash recovery first (it can change [currentTrip]), then the summary scan. The scan
     * publishes trips one at a time, so an upgrade from point-log-only files fills the list
     * progressively instead of blocking on the whole 39 MB.
     */
    private fun initialize() {
        try {
            recoverActiveTrip()
        } catch (e: Throwable) {
            Log.e(TAG, "Active trip recovery failed", e)
        } finally {
            recoveryLatch.countDown()
        }
        try {
            loadSavedTrips()
            Log.d(TAG, "Trip history ready (${_tripHistory.value.size} trips)")
        } catch (e: Throwable) {
            Log.e(TAG, "Error loading saved trips", e)
        } finally {
            ready = true
            readyLatch.countDown()
        }
    }

    /**
     * Waits for the background startup scan. Blocking callers on the main thread would risk an
     * ANR, so they get a shorter bound; in practice init finishes while the adapter connects.
     */
    private fun ensureRecovered() {
        if (ready) return
        val mainLooper = android.os.Looper.getMainLooper()
        val onMain = mainLooper != null && android.os.Looper.myLooper() == mainLooper
        awaitLatch(recoveryLatch, if (onMain) MAIN_THREAD_READY_TIMEOUT_MS else READY_TIMEOUT_MS)
    }

    /** Like [ensureRecovered], but also waits for the history scan before deletes. */
    private fun ensureReadyForHistoryMutation() {
        if (ready) return
        val mainLooper = android.os.Looper.getMainLooper()
        val onMain = mainLooper != null && android.os.Looper.myLooper() == mainLooper
        awaitLatch(readyLatch, if (onMain) MAIN_THREAD_READY_TIMEOUT_MS else READY_TIMEOUT_MS)
    }

    private fun awaitLatch(latch: CountDownLatch, timeoutMs: Long) {
        try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                Log.w(TAG, "Trip startup still running after ${timeoutMs} ms; continuing")
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * Test-friendly hook: waits until crash recovery and summary loading have finished.
     * Production callers normally never need this (the StateFlow fills in on its own).
     */
    fun awaitReady(timeoutMs: Long = READY_TIMEOUT_MS) = awaitLatch(readyLatch, timeoutMs)

    private fun resetState() {
        currentTripPoints.clear()
        prevSampleTime = 0L; prevSpeedKmh = null; prevFuelLph = null; prevIdle = false; prevDfco = false; prevRawGpsKmh = 0f
        lastActiveSampleTime = 0L
        distanceKm = 0.0; fuelKnownDistanceKm = 0.0; fuelLiters = 0.0; idleFuelLiters = 0.0; idleSeconds = 0.0; dfcoSeconds = 0.0; maxSpeedKmh = 0f
        gpsAnchorLat = null; gpsAnchorLon = null; gpsDistanceKm = 0.0
        speedCheckGpsSum = 0.0; speedCheckObdSum = 0.0; speedCheckSamples = 0; speedCheckPrevTime = 0L
        accelPrevSpeed = null; accelPrevTime = 0L; accelerationG = 0f
        slopeBaseAlt = null; slopeBaseDistanceKm = 0.0; slopePercent = 0f; slopeAtMs = 0L
        pendingMotion = null
        lastPointTime = 0L; lastPointLugState = 0; lastPointKnockFlag = false; lastPointObdStale = false; pointsTruncated = false
        lastEmitTime = 0L; lastAutosaveTime = 0L; journaledPoints = 0
        misfireSnapshots.clear()
        misfireSupported = null
        ecuStatus.clear()
        mode06Monitors = emptyList()
        weatherBrief = null
        knockTracker = KnockEpisodeTracker(knockIgnoreDeg, knockHardPullFill)
    }

    /** Rebuilds the in-progress trip from the journal (or the legacy snapshot file). */
    private fun readCrashJournal(): TripSession? {
        if (journalFile.exists()) {
            var summary: TripSession? = null
            val points = ArrayList<TripPoint>()
            journalFile.forEachLine { line ->
                when {
                    line.startsWith("S") -> TripSession.fromJsonString(line.substring(1))?.let { summary = it }
                    line.startsWith("P") -> TripSession.fromJsonString(line.substring(1))?.let { points.addAll(it.points) }
                }
            }
            return summary?.copy(points = points)
        }
        if (legacyActiveTripFile.exists()) return TripSession.fromJsonString(legacyActiveTripFile.readText())
        return null
    }

    private fun deleteCrashJournal() {
        journalFile.delete()
        legacyActiveTripFile.delete()
    }

    private fun recoverActiveTrip() {
        synchronized(lock) {
            if (!journalFile.exists() && !legacyActiveTripFile.exists()) return
            try {
                val recovered = readCrashJournal()
                if (recovered != null && recovered.points.isNotEmpty()) {
                    val lastTs = recovered.points.last().timestamp
                    if (System.currentTimeMillis() - lastTs > 15 * 60 * 1000L) {
                        val finalized = recovered.copy(
                            endTime = lastTs,
                            elevationGainMeters = TripMath.elevationGainMeters(recovered.points)
                        )
                        saveTripToDisk(finalized)
                        deleteCrashJournal()
                        publishHistory(listOf(finalized.toSummary()))
                        if (!recoveredAtStartupIds.contains(finalized.id)) {
                            recoveredAtStartupIds.add(finalized.id)
                        }
                        Log.d(TAG, "Recovered completed trip from crash journal: ${finalized.id}")
                    } else {
                        resetState()
                        currentTripPoints.addAll(recovered.points)
                        distanceKm = recovered.distanceKm.toDouble()
                        fuelKnownDistanceKm = (recovered.fuelKnownDistanceKm ?: recovered.distanceKm).toDouble()
                        speedCheckSamples = recovered.speedCheckSamples
                        recovered.speedCheckRatio?.let { speedCheckObdSum = 1000.0; speedCheckGpsSum = 1000.0 * it }
                        fuelLiters = recovered.fuelConsumedLiters.toDouble()
                        idleFuelLiters = recovered.idleFuelLiters.toDouble()
                        idleSeconds = recovered.idleTimeSeconds.toDouble()
                        dfcoSeconds = recovered.dfcoTimeSeconds.toDouble()
                        maxSpeedKmh = recovered.maxSpeedKmh
                        gpsDistanceKm = recovered.gpsDistanceKm.toDouble()
                        // Episodes/counters survived in the journal's "S" summary lines; seed the
                        // live tracker so continued recording does not start from zero.
                        knockTracker.seed(recovered.knockEpisodes, recovered.knockEpisodesTruncated)
                        misfireSnapshots.addAll(recovered.misfireSnapshots)
                        misfireSupported = recovered.misfireSupported
                        ecuStatus.addAll(recovered.ecuStatus)
                        mode06Monitors = recovered.mode06Monitors
                        lastActiveSampleTime = lastTs
                        lastPointTime = lastTs
                        _currentTrip.value = recovered.copy(points = emptyList())
                        // Start a fresh journal holding everything recovered so far.
                        val summary = recovered.copy(points = emptyList())
                        val pts = ArrayList(recovered.points)
                        journaledPoints = pts.size
                        ioExecutor.execute {
                            try {
                                deleteCrashJournal()
                                journalFile.appendText("S" + summary.toJsonString() + "\n")
                                if (pts.isNotEmpty()) journalFile.appendText("P" + TripSession(points = pts).toJsonString() + "\n")
                            } catch (e: Exception) { Log.w(TAG, "Could not rewrite crash journal", e) }
                        }
                        Log.d(TAG, "Resumed active trip ${recovered.id} (${recovered.points.size} pts) from crash journal.")
                    }
                } else {
                    deleteCrashJournal()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error during active trip recovery", e)
                deleteCrashJournal()
            }
        }
    }

    fun startTrip(
        title: String = "Trip ${SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())}",
        isManual: Boolean = true
    ) {
        ensureRecovered()
        synchronized(lock) { startTripLocked(title, isManual) }
    }

    /** Starts an automatic trip only if none is running. Atomic, so two callers cannot both start one. */
    fun startTripIfIdle(isManual: Boolean = false): Boolean {
        ensureRecovered()
        synchronized(lock) {
            if (_currentTrip.value != null) return false
            startTripLocked(
                "Trip ${SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())}",
                isManual
            )
            return true
        }
    }

    private fun startTripLocked(title: String, isManual: Boolean) {
        resetState()
        val now = System.currentTimeMillis()
        val newTrip = TripSession(title = title, startTime = now, isManualTrip = isManual)
        _currentTrip.value = newTrip
        // Emit/checkpoint timers start from the first sample's own timestamp (see recordSample),
        // so they never depend on the wall clock matching the sample clock.
        lastEmitTime = 0L
        lastAutosaveTime = 0L
        journaledPoints = 0
        ioExecutor.execute {
            try {
                deleteCrashJournal()
                journalFile.appendText("S" + newTrip.toJsonString() + "\n")
            } catch (e: Exception) { Log.w(TAG, "Could not start crash journal", e) }
        }
    }

    fun recordSample(s: TelemetrySample) {
        // Cheap after startup (a volatile flag check); only the one-time migration can wait.
        ensureRecovered()
        synchronized(lock) {
            val trip = _currentTrip.value ?: return
            val now = s.timestampMs
            if (now <= prevSampleTime) return // duplicate / out-of-order: adds nothing

            // Parked GPS jitters (single fixes up to ~8 km/h in the 2026-09-26 log). Count GPS-only
            // movement only when two consecutive fixes both show at least GPS_MIN_MOVING_KMH.
            val rawGps = s.gpsSpeedKmh
            val gpsSpeed = rawGps?.let { if (it >= GPS_MIN_MOVING_KMH && prevRawGpsKmh >= GPS_MIN_MOVING_KMH) it else 0f }
            prevRawGpsKmh = rawGps ?: 0f
            val speed = s.obdSpeedKmh ?: gpsSpeed
            val isIdle = s.rpm != null && s.rpm > 300f && (s.obdSpeedKmh ?: 99f) < 1.0f

            if (prevSampleTime > 0L) {
                val dtMs = now - prevSampleTime
                if (dtMs <= TripMath.MAX_INTEGRATION_GAP_MS) {
                    val ps = prevSpeedKmh
                    val distInc = if (ps != null && speed != null) TripMath.integrateHourly(ps, prevSampleTime, speed, now) else 0.0
                    distanceKm += distInc
                    val pf = prevFuelLph
                    val f = s.fuelFlowLph
                    if (pf != null && f != null) {
                        // Economy is fuel over the distance where fuel was known, so a GPS-only
                        // stretch (no OBD) does not make the car look more economical.
                        fuelKnownDistanceKm += distInc
                        val inc = TripMath.integrateHourly(pf, prevSampleTime, f, now)
                        fuelLiters += inc
                        if (prevIdle && isIdle) idleFuelLiters += inc
                    }
                    if (prevIdle && isIdle) idleSeconds += dtMs / 1000.0
                    if (prevDfco && s.isDfco) dfcoSeconds += dtMs / 1000.0
                }
            }
            prevSampleTime = now
            prevSpeedKmh = speed
            prevFuelLph = s.fuelFlowLph
            prevIdle = isIdle
            prevDfco = s.isDfco

            s.obdSpeedKmh?.let { maxSpeedKmh = maxOf(maxSpeedKmh, it) }
            if (s.hasFreshObd && ((s.rpm ?: 0f) > 300f || (s.obdSpeedKmh ?: 0f) > 3f)) lastActiveSampleTime = now

            updateGpsDistance(s)
            updateAcceleration(s)
            updateSpeedCheck(s)
            updateSlope(s)
            // Track episodes from every sample, not from the ~1 Hz point log: peaks and short
            // pulls would otherwise be lost.
            knockTracker.add(
                timestampMs = now,
                knockRetard = s.knockRetard,
                fill = s.fill,
                flagged = s.knockFlagged,
                rpm = s.rpm,
                speedKmh = s.obdSpeedKmh,
                timingDeg = s.ignitionTiming,
                coolantC = s.coolantTempC,
                iatC = s.intakeAirTempC
            )
            // Samples arrive faster than points are written, so join the frames until
            // a point takes them. A sample without a frame ends the stretch: averaging
            // across a gap would mix two different moments.
            pendingMotion = s.motion?.let { frame -> pendingMotion?.plus(frame) ?: frame }
            maybeRecordPoint(s, speed)

            if (lastAutosaveTime == 0L) lastAutosaveTime = now
            val unsupported = if (s.unsupportedPids.isEmpty()) trip.unsupportedPids else (trip.unsupportedPids + s.unsupportedPids).distinct()
            if (now - lastEmitTime >= 1000L || unsupported.size != trip.unsupportedPids.size) {
                lastEmitTime = now
                // Screens only need the running totals; the point list stays internal.
                val updated = buildTrip(trip, includePoints = false).copy(unsupportedPids = unsupported)
                _currentTrip.value = updated
                if (now - lastAutosaveTime >= 30_000L) {
                    lastAutosaveTime = now
                    appendCheckpoint(updated)
                }
            }
        }
    }

    private fun updateGpsDistance(s: TelemetrySample) {
        val lat = s.latitude ?: return
        val lon = s.longitude ?: return
        val acc = s.horizontalAccuracyM ?: return
        if (acc > 20f) return
        val aLat = gpsAnchorLat
        val aLon = gpsAnchorLon
        if (aLat == null || aLon == null) {
            gpsAnchorLat = lat; gpsAnchorLon = lon
            return
        }
        val d = TripMath.haversineMeters(aLat, aLon, lat, lon)
        // Only count movement clearly larger than the fix uncertainty, so standing still adds nothing.
        if (d >= maxOf(10.0, acc.toDouble())) {
            gpsDistanceKm += d / 1000.0
            gpsAnchorLat = lat; gpsAnchorLon = lon
        }
    }

    /**
     * Compares GPS Doppler speed with tire-corrected OBD speed during steady driving.
     * A ratio away from 1.0 means the tire setting (or a worn/different tire) is off.
     */
    private fun updateSpeedCheck(s: TelemetrySample) {
        val obd = s.obdSpeedKmh ?: return
        val gps = s.gpsSpeedKmh ?: return
        val acc = s.horizontalAccuracyM ?: return
        if (obd < SPEED_CHECK_MIN_KMH || gps < SPEED_CHECK_MIN_KMH || acc > 15f) return
        if ((s.gpsAgeMs ?: 0L) > 1500L) return
        if (kotlin.math.abs(accelerationG) > 0.05f) return // speed changing: GPS lags OBD
        val r = gps / obd
        if (r !in 0.8f..1.2f) return // dropout or bad fix
        if (s.timestampMs - speedCheckPrevTime < 900L) return // at most one sample per second
        speedCheckPrevTime = s.timestampMs
        speedCheckGpsSum += gps
        speedCheckObdSum += obd
        speedCheckSamples++
    }

    private fun speedCheckRatio(): Float? =
        if (speedCheckSamples >= SPEED_CHECK_MIN_SAMPLES && speedCheckObdSum > 0.0) (speedCheckGpsSum / speedCheckObdSum).toFloat() else null

    /** Records which tire setting the speeds were corrected with; stamped onto the trip. */
    fun setTireInfo(correction: Float, label: String?) {
        tireCorrection = correction
        tireLabel = label
    }

    /**
     * Knock episode thresholds from the vehicle profile. Live and future episodes use the new
     * values; episodes already recorded keep the numbers they were classified with.
     */
    fun setKnockThresholds(ignoreDeg: Float, hardPullFill: Float) {
        knockIgnoreDeg = ignoreDeg
        knockHardPullFill = hardPullFill
        knockTracker.ignoreDeg = ignoreDeg
        knockTracker.hardPullFill = hardPullFill
    }

    /** Adds one Mode 06 misfire read to the running trip (see TelemetryRepository's schedule). */
    fun recordMisfireSnapshot(snapshot: MisfireSnapshot) {
        synchronized(lock) {
            val trip = _currentTrip.value ?: return
            misfireSnapshots.add(snapshot)
            // Publish immediately: the dash reads mode06Manager, but the trip screens and the
            // journal want to see the new read without waiting for the next sample.
            _currentTrip.value = buildTrip(trip, includePoints = false)
        }
    }

    /** Remembers that this ECU does not support misfire Mode 06, so the trip can say so. */
    fun recordMisfireSupport(supported: Boolean) {
        synchronized(lock) {
            val trip = _currentTrip.value ?: return
            if (misfireSupported == supported) return
            misfireSupported = supported
            _currentTrip.value = buildTrip(trip, includePoints = false)
        }
    }

    private fun updateAcceleration(s: TelemetrySample) {
        val v = s.obdSpeedKmh ?: return
        val pv = accelPrevSpeed
        val pt = accelPrevTime
        if (pv == null || pt == 0L) {
            accelPrevSpeed = v; accelPrevTime = s.timestampMs
            return
        }
        val dt = (s.timestampMs - pt) / 1000f
        if (dt < 0.2f) return
        if (dt <= 3f) {
            val raw = (((v - pv) / 3.6f) / dt / 9.80665f).coerceIn(-1.5f, 1.5f)
            accelerationG = (accelerationG * 0.65f + raw * 0.35f).coerceIn(-1.5f, 1.5f)
            if (kotlin.math.abs(accelerationG) < 0.005f) accelerationG = 0f
        } else {
            accelerationG = 0f
        }
        accelPrevSpeed = v; accelPrevTime = s.timestampMs
    }

    private fun updateSlope(s: TelemetrySample) {
        val alt = s.altitudeMslM ?: return
        val vAcc = s.verticalAccuracyM
        if (vAcc != null && vAcc > TripMath.MAX_VERTICAL_ACCURACY_M) return
        val base = slopeBaseAlt
        if (base == null) {
            slopeBaseAlt = alt; slopeBaseDistanceKm = distanceKm
            return
        }
        val runM = (distanceKm - slopeBaseDistanceKm) * 1000.0
        // 50 m baseline: GPS altitude noise of a few metres over 15 m produced ±20% "slopes".
        if (runM >= 50.0) {
            val raw = ((alt - base) / runM * 100.0).toFloat().coerceIn(-25f, 25f)
            slopePercent = (slopePercent * 0.7f + raw * 0.3f).coerceIn(-25f, 25f)
            slopeBaseAlt = alt; slopeBaseDistanceKm = distanceKm
            slopeAtMs = s.timestampMs
        }
    }

    /** GPS road slope, or null when it has not been measured in the last few seconds. */
    fun freshSlopePercent(nowMs: Long): Float? =
        slopePercent.takeIf { slopeAtMs != 0L && nowMs - slopeAtMs in 0..SLOPE_FRESH_MS }

    private fun maybeRecordPoint(s: TelemetrySample, speed: Float?) {
        val now = s.timestampMs
        val lugState = if (s.isLugging) 2 else if (s.isAboutToLug) 1 else 0
        val stale = !s.hasFreshObd
        // Extra points only on transitions (knock start/end, lugging change, OBD lost),
        // not on every sample while a condition lasts.
        val due = currentTripPoints.isEmpty() || now - lastPointTime >= 1000L ||
            lugState != lastPointLugState || s.knockFlagged != lastPointKnockFlag || stale != lastPointObdStale
        if (!due) return
        if (currentTripPoints.size >= MAX_POINTS) {
            if (!pointsTruncated) Log.w(TAG, "Point log reached $MAX_POINTS points; totals continue, detail log stops.")
            pointsTruncated = true
            return
        }
        lastPointTime = now
        lastPointLugState = lugState
        lastPointKnockFlag = s.knockFlagged
        lastPointObdStale = stale
        currentTripPoints.add(
            TripPoint(
                timestamp = now,
                latitude = s.latitude,
                longitude = s.longitude,
                altitudeMeters = s.altitudeMslM,
                speedKmh = speed ?: 0f,
                accelerationG = accelerationG,
                slopePercent = slopePercent,
                instantLPer100Km = s.instantLPer100Km,
                // Null stays null: a PID that was unsupported/not read must not be saved as 0.
                fuelFlowLitersPerHour = s.fuelFlowLph,
                engineRpm = s.rpm,
                engineLoad = s.load,
                relativeThrottlePercent = s.throttle,
                isDfcoActive = s.isDfco,
                ignitionTiming = s.ignitionTiming,
                coolantTempC = s.coolantTempC,
                intakeAirTempC = s.intakeAirTempC,
                shortTermFuelTrim = s.shortTermFuelTrim,
                longTermFuelTrim = s.longTermFuelTrim,
                commandedLambda = s.commandedLambda,
                measuredLambda = s.measuredLambda,
                mafGPerSec = s.mafGPerSec,
                intakeMapKpa = s.intakeMapKpa,
                fuelRailPressureActualBar = s.fuelRailPressureBar,
                knockRetard = s.knockRetard,
                isLugging = s.isLugging,
                isAboutToLug = s.isAboutToLug,
                altitudeEllipsoidMeters = s.altitudeEllipsoidM,
                verticalAccuracyMeters = s.verticalAccuracyM,
                obdAgeMs = s.obdAgeMs,
                gpsAgeMs = s.gpsAgeMs,
                obdStale = stale,
                fill = s.fill,
                fillSource = s.fillSource,
                absoluteLoadPercent = s.absoluteLoadPercent,
                baroKpa = s.baroKpa,
                pedalPercent = s.pedalPercent,
                knockFlagged = s.knockFlagged,
                fuelSystemStatus = s.fuelSystemStatus,
                controlModuleVoltage = s.controlModuleVoltage,
                fuelLevelPercent = s.fuelLevelPercent,
                ambientAirTempC = s.ambientAirTempC,
                catalystTempC = s.catalystTempC,
                evapPurgePercent = s.evapPurgePercent,
                evapVaporPressurePa = s.evapVaporPressurePa,
                motionSlopePercent = s.motionSlopePercent,
                motion = pendingMotion
            )
        )
        pendingMotion = null
    }

    private fun buildTrip(base: TripSession, includePoints: Boolean = true): TripSession = base.copy(
        distanceKm = distanceKm.toFloat(),
        fuelConsumedLiters = fuelLiters.toFloat(),
        idleTimeSeconds = idleSeconds.toLong(),
        idleFuelLiters = idleFuelLiters.toFloat(),
        dfcoTimeSeconds = dfcoSeconds.toLong(),
        maxSpeedKmh = maxSpeedKmh,
        gpsDistanceKm = gpsDistanceKm.toFloat(),
        pointsTruncated = pointsTruncated,
        points = if (includePoints) ArrayList(currentTripPoints) else emptyList(),
        fuelKnownDistanceKm = fuelKnownDistanceKm.toFloat(),
        tireCorrection = tireCorrection,
        tireLabel = tireLabel,
        speedCheckRatio = speedCheckRatio(),
        speedCheckSamples = speedCheckSamples,
        knockEpisodes = knockTracker.snapshot(),
        knockEpisodesTruncated = knockTracker.truncated,
        misfireSnapshots = ArrayList(misfireSnapshots),
        misfireSupported = misfireSupported,
        ecuStatus = ArrayList(ecuStatus),
        mode06Monitors = mode06Monitors,
        weather = weatherBrief
    )

    /**
     * Attaches the day's weather brief to the running trip. Only the first one is kept, because
     * it describes the weather the drive started in; re-fetching mid-drive would move the report.
     */
    fun recordWeather(brief: WeatherBrief) {
        synchronized(lock) {
            val trip = _currentTrip.value ?: return
            if (weatherBrief != null) return
            weatherBrief = brief
            _currentTrip.value = buildTrip(trip, includePoints = false)
        }
    }

    /** Adds one quiet ECU status read to the running trip. */
    fun recordEcuStatus(snapshot: EcuStatusSnapshot) {
        synchronized(lock) {
            val trip = _currentTrip.value ?: return
            ecuStatus.add(snapshot)
            _currentTrip.value = buildTrip(trip, includePoints = false)
        }
    }

    /** Stores the once-per-day full Mode 06 monitor read on the running trip. */
    fun recordDailyMode06(monitors: List<Mode06MonitorRecord>) {
        synchronized(lock) {
            val trip = _currentTrip.value ?: return
            mode06Monitors = monitors
            _currentTrip.value = buildTrip(trip, includePoints = false)
        }
    }

    /** Time of the last sample with the engine running or the car moving; 0 if none. */
    val lastActiveTimeMs: Long get() = synchronized(lock) { lastActiveSampleTime }

    fun finishTrip(): TripSession? {
        ensureRecovered()
        synchronized(lock) {
            val trip = _currentTrip.value ?: return null
            // An episode still open when the trip ends closes at its last sampled moment.
            knockTracker.finish()
            val built = buildTrip(trip)
            // End the trip at the last moment the car was actually in use, not when the
            // auto-finish timer fired (which would add the 5-minute engine-off wait).
            val end = when {
                lastActiveSampleTime > 0L -> lastActiveSampleTime
                built.points.isNotEmpty() -> built.points.last().timestamp
                else -> System.currentTimeMillis()
            }
            val endTime = maxOf(end, trip.startTime)
            // Drop the parked rows written during the five-minute engine-off wait: the trip
            // already ends at the last engine activity, and those rows would otherwise look
            // like an adapter data gap.
            val trimmedPoints = TripTail.trimParkedTail(built.points, endTime)
            val finished = built.copy(
                points = trimmedPoints,
                endTime = endTime,
                elevationGainMeters = TripMath.elevationGainMeters(trimmedPoints)
            )
            _currentTrip.value = null
            resetState()

            ioExecutor.execute {
                try {
                    saveTripToDisk(finished)
                    deleteCrashJournal()
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed to persist finished trip", e)
                } finally {
                    // Emit only after the full file exists. The summary worker reads the trip from
                    // disk; emitting first let it run before the queued write and fail with
                    // "Trip file ... could not be read".
                    _finishedTrips.tryEmit(finished)
                }
            }
            publishHistory(listOf(finished.toSummary()))
            return finished
        }
    }

    /**
     * Throws away the running trip without saving it or adding it to the history.
     *
     * Only for a trip that was started by a hint (the car/Android Auto connected) and never
     * became a drive: the engine never sent data, so there is nothing worth keeping. A trip
     * that already has engine activity must be finished normally, never cancelled.
     */
    fun cancelTrip(reason: String = ""): Boolean {
        ensureRecovered()
        synchronized(lock) {
            val trip = _currentTrip.value ?: return false
            _currentTrip.value = null
            resetState()
            ioExecutor.execute {
                try {
                    deleteCrashJournal()
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed to clear the journal of cancelled trip ${trip.id}", e)
                }
            }
            Log.d(TAG, "Cancelled provisional trip ${trip.id}: $reason")
            return true
        }
    }

    /**
     * Attaches a weather brief to a trip that is already saved. Used when the lookup finishes
     * after a short drive has ended: the trip file and its summary sidecar are rewritten and the
     * list entry is republished, so the detail screen shows it without a reload. A trip that
     * already has a brief is left alone.
     */
    fun updateWeather(tripId: String, brief: WeatherBrief): Boolean = synchronized(lock) {
        val full = readTripFile(TripFiles.tripFile(tripsDir, tripId), tripId) ?: return false
        if (full.weather != null) return false
        val updated = full.copy(weather = brief)
        saveTripToDisk(updated)
        publishHistory(listOf(updated.toSummary()))
        true
    }

    /** Removes a trip's full file and its summary sidecar, and drops it from the list. */
    fun deleteTrip(tripId: String) {
        // Deletes race the startup scan: wait until it is done so a migrated summary cannot
        // re-add the trip right after it was removed.
        ensureReadyForHistoryMutation()
        synchronized(lock) {
            _tripHistory.value = _tripHistory.value.filter { it.id != tripId }
        }
        runCatching { onTripDeleted?.invoke(tripId) }
            .onFailure { Log.w(TAG, "onTripDeleted hook failed for $tripId", it) }
        ioExecutor.execute {
            try {
                TripFiles.tripFile(tripsDir, tripId).delete()
                TripFiles.indexFile(tripsDir, tripId).delete()
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to delete trip $tripId", e)
            }
        }
    }

    fun clearAllTripData() {
        ensureReadyForHistoryMutation()
        synchronized(lock) {
            _currentTrip.value = null
            resetState()
            _tripHistory.value = emptyList()
        }
        ioExecutor.execute {
            try {
                deleteCrashJournal()
                // Delete directories recursively: the index/ sidecar folder is non-empty and a
                // plain delete() would leave every summary behind.
                tripsDir.listFiles()?.forEach { f ->
                    if (f.isDirectory) f.deleteRecursively() else f.delete()
                }
                if (exportsDir.exists()) exportsDir.deleteRecursively()
                Log.d(TAG, "All trip data purged from disk.")
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to clear trip data", e)
            }
        }
    }

    /**
     * Reads a trip's point log. The history list only holds summaries, so callers that need
     * points (map, CSV) use this. Returns null when the file is gone.
     */
    fun loadFullTripBlocking(id: String): TripSession? {
        val file = TripFiles.tripFile(tripsDir, id)
        readTripFile(file, id)?.let { return it }
        if (!file.isFile) {
            // A just-finished trip is added to the history list before its queued disk write
            // runs; wait for that write so opening/exporting it immediately still has points.
            flushPendingWrites()
            readTripFile(file, id)?.let { return it }
        }
        return null
    }

    private fun readTripFile(file: File, id: String): TripSession? = try {
        if (!file.isFile) null else TripSession.fromJsonString(file.readText())
    } catch (e: Exception) {
        Log.w(TAG, "Could not load trip $id", e)
        null
    }

    /** Coroutine wrapper around [loadFullTripBlocking] for Compose/UI callers. */
    suspend fun loadFullTrip(id: String): TripSession? = withContext(Dispatchers.IO) { loadFullTripBlocking(id) }

    /** History entries carry no points; load them from disk before exporting. */
    private fun withPoints(trip: TripSession): TripSession =
        if (trip.points.isNotEmpty()) trip else loadFullTripBlocking(trip.id) ?: trip

    fun exportToCsvFile(trip: TripSession): File {
        if (!exportsDir.exists()) exportsDir.mkdirs()
        val full = withPoints(trip)
        val others = synchronized(lock) { _tripHistory.value + listOfNotNull(_currentTrip.value) }
        val file = File(exportsDir, TripExportName.forTrip(full, others))
        file.writeText(full.toCsvString())
        return file
    }

    fun exportMultipleToCsvFiles(trips: List<TripSession>): List<File> {
        if (!exportsDir.exists()) exportsDir.mkdirs()
        val fullTrips = trips.map { withPoints(it) }
        val others = synchronized(lock) { (_tripHistory.value + listOfNotNull(_currentTrip.value) + fullTrips).distinctBy { it.id } }
        return fullTrips.map { trip ->
            val file = File(exportsDir, TripExportName.forTrip(trip, others))
            file.writeText(trip.toCsvString())
            file
        }
    }

    fun exportToZipFile(trips: List<TripSession>, zipFileName: String? = null): File {
        if (!exportsDir.exists()) exportsDir.mkdirs()
        val csvFiles = exportMultipleToCsvFiles(trips)
        val name = zipFileName ?: "Zoomies_Trips_Export_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())}.zip"
        val zipFile = File(exportsDir, name)
        val usedNames = mutableSetOf<String>()
        java.util.zip.ZipOutputStream(java.io.FileOutputStream(zipFile)).use { zos ->
            for (f in csvFiles) {
                var entryName = f.name
                var counter = 1
                while (usedNames.contains(entryName)) {
                    val dotIndex = f.name.lastIndexOf('.')
                    entryName = if (dotIndex > 0) {
                        "${f.name.substring(0, dotIndex)} ($counter)${f.name.substring(dotIndex)}"
                    } else {
                        "${f.name} ($counter)"
                    }
                    counter++
                }
                usedNames.add(entryName)
                val entry = java.util.zip.ZipEntry(entryName)
                zos.putNextEntry(entry)
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        return zipFile
    }

    /**
     * Waits for the startup scan and queued disk writes to finish. The init task is queued
     * before this one, so it also acts as [awaitReady] for tests.
     */
    fun flushPendingWrites() {
        val done = CountDownLatch(1)
        ioExecutor.execute { done.countDown() }
        awaitLatch(done, READY_TIMEOUT_MS)
    }

    /** Appends only the points added since the last checkpoint, plus the current totals. Call under [lock]. */
    private fun appendCheckpoint(summary: TripSession) {
        val newPoints = if (journaledPoints < currentTripPoints.size) {
            ArrayList(currentTripPoints.subList(journaledPoints, currentTripPoints.size))
        } else emptyList()
        journaledPoints = currentTripPoints.size
        ioExecutor.execute {
            try {
                if (newPoints.isNotEmpty()) journalFile.appendText("P" + TripSession(points = newPoints).toJsonString() + "\n")
                journalFile.appendText("S" + summary.toJsonString() + "\n")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to append trip checkpoint", e)
            }
        }
    }

    /** Writes the full trip, then its summary sidecar (the sidecar is only a cache). */
    private fun saveTripToDisk(trip: TripSession) {
        try {
            atomicWrite(TripFiles.tripFile(tripsDir, trip.id), trip.toJsonString())
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save trip to disk", e)
            return
        }
        try {
            writeSummaryFile(TripFiles.indexFile(tripsDir, trip.id), trip)
        } catch (e: Exception) {
            // The full trip is safe; the next startup rebuilds the missing sidecar.
            Log.w(TAG, "Failed to write summary sidecar for ${trip.id}", e)
        }
        Log.d(TAG, "Trip saved (${trip.points.size} pts, ${trip.geoPoints.size} GPS)")
    }

    private fun writeSummaryFile(target: File, trip: TripSession) {
        indexDir.mkdirs()
        // The version lets the startup scan notice that a sidecar predates a new derived field
        // (e.g. knock episodes / misfire counters) and rebuild it from the full trip file.
        val summary = JSONObject(trip.toSummaryJsonString())
        summary.put("summaryVersion", TripSession.SUMMARY_VERSION)
        atomicWrite(target, summary.toString())
    }

    private fun atomicWrite(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw java.io.IOException("rename failed for ${target.name}")
        }
    }

    /**
     * Loads summary sidecars only. A trip file without a sidecar (first run after the upgrade)
     * is parsed once, in this background thread, and its sidecar is written for next time.
     * Never call on the main thread.
     */
    private fun loadSavedTrips() {
        val files = try {
            // Only regular files: `index/` is a directory, and atomicWrite leaves only .tmp
            // files (which do not end in .json) behind on a crash.
            tripsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") && f.name != "active_trip.json" }
                ?: return
        } catch (e: Exception) {
            Log.e(TAG, "Error listing saved trips", e)
            return
        }
        val loaded = ArrayList<TripSession>(files.size)
        for (file in files) {
            val summary = readSummary(file) ?: continue
            loaded += summary
            // Emit as each one is indexed, so a one-time migration of old files fills the list
            // progressively rather than after parsing every point log.
            publishHistory(loaded)
        }
        Log.d(TAG, "Loaded ${loaded.size} trip summaries")
    }

    private fun readSummary(tripFile: File): TripSession? {
        val id = tripFile.name.removeSuffix(".json")
        val indexFile = TripFiles.indexFile(tripsDir, id)
        try {
            if (indexFile.isFile) {
                val indexText = indexFile.readText()
                val version = try {
                    JSONObject(indexText).optInt("summaryVersion", 0)
                } catch (e: Exception) {
                    -1 // corrupt sidecar: rebuild
                }
                if (version >= TripSession.SUMMARY_VERSION) {
                    TripSession.fromJsonString(indexText)?.let { return it }
                }
                // Older sidecar: fall through and rebuild it from the full trip file, which
                // re-derives knock episodes and picks up the misfire fields automatically.
            }
            val full = TripSession.fromJsonString(tripFile.readText()) ?: return null
            val summary = full.toSummary()
            writeSummaryFile(TripFiles.indexFile(tripsDir, id), full)
            Log.d(TAG, "Indexed trip $id (${summary.pointCount} pts) for the history list")
            return summary
        } catch (e: Exception) {
            Log.w(TAG, "Could not load trip ${tripFile.name}", e)
            return null
        }
    }

    /** Merge-by-id publish: startup and live changes can both add trips without losing any. */
    private fun publishHistory(trips: List<TripSession>) {
        synchronized(lock) {
            val byId = LinkedHashMap<String, TripSession>()
            _tripHistory.value.forEach { byId[it.id] = it }
            trips.forEach { byId[it.id] = it }
            _tripHistory.value = byId.values.sortedByDescending { it.startTime }
        }
    }

    companion object {
        private const val TAG = "TripRecorder"
        /** Startup is normally well under a second; this only bounds a pathological first scan. */
        private const val READY_TIMEOUT_MS = 30_000L
        /** Main-thread callers must never wait long enough to trigger an ANR. */
        private const val MAIN_THREAD_READY_TIMEOUT_MS = 5_000L
        /** About 5.5 hours at 1 point per second. */
        const val MAX_POINTS = 20_000
        private const val SLOPE_FRESH_MS = 15_000L
        const val SPEED_CHECK_MIN_KMH = 30f
        const val GPS_MIN_MOVING_KMH = 5f
        /** About one minute of steady driving above 30 km/h. */
        const val SPEED_CHECK_MIN_SAMPLES = 60
    }
}
