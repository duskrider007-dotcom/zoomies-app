package com.example.zoomies.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.KeyStore
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.zoomies.data.audio.CoachSoundPlayer
import com.example.zoomies.data.audio.LuggingSoundManager
import com.example.zoomies.data.coach.CoachEngine
import com.example.zoomies.data.coach.CoachLearner
import com.example.zoomies.data.coach.CoachModel
import com.example.zoomies.data.coach.CoachSample
import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.coach.CoachStore
import com.example.zoomies.data.bluetooth.LiveBluetoothScanner
import com.example.zoomies.data.companion.CompanionPairingManager
import com.example.zoomies.data.diagnostics.DiagnosticHistoryStore
import com.example.zoomies.data.diagnostics.DtcManager
import com.example.zoomies.data.diagnostics.EcuInfoManager
import com.example.zoomies.data.diagnostics.EcuStatusManager
import com.example.zoomies.data.diagnostics.FreezeFrameManager
import com.example.zoomies.data.diagnostics.Mode06Manager
import com.example.zoomies.data.diagnostics.Mode06Schedule
import com.example.zoomies.data.mode22.Mode22Explorer
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelGrade
import com.example.zoomies.data.fuel.FuelServices
import com.example.zoomies.data.fuel.FuelStore
import com.example.zoomies.data.fuel.FuelTripStart
import com.example.zoomies.data.fuel.receipts.PendingShellReceipt
import com.example.zoomies.data.fuel.receipts.ReceiptOutcome
import com.example.zoomies.data.fuel.receipts.ShellReceiptMatcher
import com.example.zoomies.data.fuel.receipts.ShellReceiptScheduler
import com.example.zoomies.data.fuel.receipts.ShellReceiptServices
import com.example.zoomies.data.hypermiling.EconomyFormat
import com.example.zoomies.data.hypermiling.HypermilingCalculator
import com.example.zoomies.data.hypermiling.HypermilingMetrics
import com.example.zoomies.data.hypermiling.TelemetrySample
import com.example.zoomies.data.hypermiling.TripRecorder
import com.example.zoomies.data.hypermiling.TripStartRules
import com.example.zoomies.data.hypermiling.TripFiles
import com.example.zoomies.data.location.GpsFix
import com.example.zoomies.data.location.GpsTracker
import com.example.zoomies.data.model.Mode06MonitorRecord
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.PidPriority
import com.example.zoomies.data.model.SensorReading
import com.example.zoomies.data.model.VehicleProfile
import com.example.zoomies.data.motion.MotionSensors
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.data.obd.CycleSnapshot
import com.example.zoomies.data.obd.ObdConnectionManager
import com.example.zoomies.data.obd.PollingScheduler
import com.example.zoomies.data.performance.AccelerationTestManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.example.zoomies.data.power.AndroidAutoMonitor
import com.example.zoomies.data.power.CarConnectionRules
import com.example.zoomies.data.weather.WeatherService
import com.example.zoomies.data.power.PowerMode
import com.example.zoomies.data.power.PowerPolicy
import com.example.zoomies.data.roads.RoadLimitTracker
import com.example.zoomies.data.roads.SpeedLimitMap
import com.example.zoomies.service.BackgroundCheckScheduler
import com.example.zoomies.service.ZoomiesLoggingService
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs

class TelemetryRepository(val context: Context) {

    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val settings = SettingsStore(context)
    /** Android companion pairing, which unlocks background service starts for the alarm checks. */
    val companionPairing = CompanionPairingManager(context)

    val connectionManager = ObdConnectionManager(context)

    /** True while the app UI is visible (between onStart and onStop). */
    @Volatile var isAppVisible: Boolean = false; private set
    val tripRecorder = TripRecorder(context)
    /** Manual DTC/freeze-frame/Mode 06 events, persisted across restarts for the Diagnostics screen. */
    val diagnosticHistoryStore = DiagnosticHistoryStore(context)
    val dtcManager = DtcManager(connectionManager, diagnosticHistoryStore)
    val freezeFrameManager = FreezeFrameManager(connectionManager, diagnosticHistoryStore)
    val mode06Manager = Mode06Manager(connectionManager, diagnosticHistoryStore)
    val ecuInfoManager = EcuInfoManager(connectionManager)
    val accelerationManager = AccelerationTestManager()
    val bluetoothScanner = LiveBluetoothScanner(context, scope = repositoryScope)
    val gpsTracker = GpsTracker(context)
    val luggingSoundManager = LuggingSoundManager(repositoryScope)
    val coachSoundPlayer = CoachSoundPlayer(repositoryScope)
    /** Fits the coach's model from saved trips in the background. */
    private val coachLearner = CoachLearner(
        store = CoachStore(context.filesDir),
        tripsDir = TripFiles.tripsDir(context.filesDir),
        profile = { _vehicleProfile.value },
        mayRun = { tripRecorder.currentTrip.value == null }
    )
    /** Process-wide fuel log: fill-ups plus the fuel each trip ran on. Shared with the UI. */
    val fuelStore: FuelStore = FuelServices.store(context)
    /** Detected-from-gauge fill-up suggestions (never auto-saved). */
    val fillUpSuggestions = com.example.zoomies.data.fuel.FillUpSuggestionStore(context.filesDir)
    @Volatile private var lastFillUpNotificationId: String? = null
    /** Local time of the last daily full Mode 06 read (0 = not known this process). */
    @Volatile private var lastDailyMode06Ms = 0L
    private val hypermilingCalculator = HypermilingCalculator()

    private val _vehicleProfile = MutableStateFlow(settings.loadProfile())
    val vehicleProfile: StateFlow<VehicleProfile> = _vehicleProfile.asStateFlow()

    private val _savedAdapter = MutableStateFlow(settings.loadAdapter())
    /** The adapter the user picked; the app only ever auto-connects to this one. */
    val savedAdapter: StateFlow<SavedAdapter?> = _savedAdapter.asStateFlow()

    private val _backgroundLoggingEnabled = MutableStateFlow(settings.isBackgroundLoggingEnabled())
    /** When on, the foreground service runs while driving or parked so logging survives screen-off. */
    val backgroundLoggingEnabled: StateFlow<Boolean> = _backgroundLoggingEnabled.asStateFlow()

    private val _keepScreenOnWhileDriving = MutableStateFlow(settings.isKeepScreenOnWhileDriving())
    val keepScreenOnWhileDriving: StateFlow<Boolean> = _keepScreenOnWhileDriving.asStateFlow()

    private val _carBluetooth = MutableStateFlow(settings.loadCarBluetooth())
    /**
     * The car's own Bluetooth (hands-free). Connecting to it is the drive-start trigger: Zoomies
     * wakes, connects to the adapter and — when allowed — starts recording. See
     * [onCarConnectionEstablished] and `CarConnectionRules`.
     */
    val carBluetooth: StateFlow<SavedAdapter?> = _carBluetooth.asStateFlow()

    private val _weatherLookupEnabled = MutableStateFlow(settings.isWeatherLookupEnabled())
    /**
     * Attach the day's weather to each trip. Weather is a real input to fuel economy (cold air,
     * wet roads, headwind), so a brief is fetched once per drive with the trip's coordinates.
     */
    val weatherLookupEnabled: StateFlow<Boolean> = _weatherLookupEnabled.asStateFlow()

    private val weatherService = WeatherService()

    private val _startRecordingOnCarConnection = MutableStateFlow(settings.isStartRecordingOnCarConnection())
    /**
     * When on, connecting to the car (which is what Android Auto does when it starts) both wakes
     * the adapter link and begins recording, instead of waiting for the first RPM reply.
     */
    val startRecordingOnCarConnection: StateFlow<Boolean> = _startRecordingOnCarConnection.asStateFlow()

    private val _firstRunCardDismissed = MutableStateFlow(settings.isFirstRunCardDismissed())
    val firstRunCardDismissed: StateFlow<Boolean> = _firstRunCardDismissed.asStateFlow()

    private val sensorReadingsMutex = Mutex()
    private val _sensorReadings = MutableStateFlow<Map<ObdPid, SensorReading>>(emptyMap())
    val sensorReadings: StateFlow<Map<ObdPid, SensorReading>> = _sensorReadings.asStateFlow()

    private val _hypermilingMetrics = MutableStateFlow(HypermilingMetrics())
    val hypermilingMetrics: StateFlow<HypermilingMetrics> = _hypermilingMetrics.asStateFlow()

    private val coachEngine = CoachEngine()
    /** Null until the road map has been read, and for good if that fails: the coach then goes by pace. */
    @Volatile private var roadLimits: RoadLimitTracker? = null
    /** Phone motion sensors, listened to only while the adapter is connected. */
    private val motionSensors = MotionSensors(context)
    private val _coachModel = MutableStateFlow(CoachModel())
    /** What the coach has learned about this car from its trips. */
    val coachModel: StateFlow<CoachModel> = _coachModel.asStateFlow()
    private val _coachState = MutableStateFlow(CoachState())
    /** The coach's current advice, refreshed every polling cycle. */
    val coachState: StateFlow<CoachState> = _coachState.asStateFlow()
    /** True while the Android Auto screen is showing. */
    @Volatile var carScreenActive = false

    private val _liveGraphSpeed = MutableStateFlow<List<Float>>(emptyList())
    val liveGraphSpeed: StateFlow<List<Float>> = _liveGraphSpeed.asStateFlow()

    private val _liveGraphEconomy = MutableStateFlow<List<Float>>(emptyList())
    val liveGraphEconomy: StateFlow<List<Float>> = _liveGraphEconomy.asStateFlow()

    private val _liveGraphLoad = MutableStateFlow<List<Float>>(emptyList())
    val liveGraphLoad: StateFlow<List<Float>> = _liveGraphLoad.asStateFlow()

    private val _liveGraphRpm = MutableStateFlow<List<Float>>(emptyList())
    val liveGraphRpm: StateFlow<List<Float>> = _liveGraphRpm.asStateFlow()

    private val _liveGraphFuelRate = MutableStateFlow<List<Float>>(emptyList())
    val liveGraphFuelRate: StateFlow<List<Float>> = _liveGraphFuelRate.asStateFlow()

    @Volatile private var lastObdCycleTime = 0L
    @Volatile private var lastEngineRunningTime = 0L
    @Volatile private var carConnectionWakeAtMs = 0L
    private var androidAutoObserver: AutoCloseable? = null
    private var lastGraphUpdateTime = 0L
    private var started = false

    /** Battery mode: driving, parked (adapter up, car off) or away. See [PowerPolicy]. */
    val powerMode: StateFlow<PowerMode> = combine(connectionManager.connectionState, tripRecorder.currentTrip) { conn, trip ->
        PowerPolicy.mode(conn, trip != null)
    }.distinctUntilChanged().stateIn(repositoryScope, SharingStarted.Eagerly, PowerMode.AWAY)

    val pollingScheduler = PollingScheduler(
        connectionManager,
        onPidReceived = { pid, value, ts -> onPidReceived(pid, value, ts) },
        onCycleComplete = { snapshot -> onCycleComplete(snapshot) }
    )
    /** Quiet once-per-trip status counters + readiness, and the daily full Mode 06 monitor read. */
    val ecuStatusManager = EcuStatusManager(connectionManager, pollingScheduler)
    /**
     * Mode 22 DID explorer (read-only service 22 scans + watch logs). It reads live PID values
     * from [sensorReadings] for its preconditions and the watch-log PID CSV.
     */
    val mode22Explorer = Mode22Explorer(
        connectionManager = connectionManager,
        filesDir = context.filesDir,
        latestReading = { pid -> _sensorReadings.value[pid] }
    )

    init {
        pollingScheduler.pollingIntervalMs = _vehicleProfile.value.pollingIntervalMs
        pollingScheduler.prioritizeFastPids = _vehicleProfile.value.prioritizeFastPids
        settings.loadEnabledPids()?.let { pollingScheduler.setEnabledPids(it) }
        applyTireInfo(_vehicleProfile.value)
        // Keep the fuel log in step with trip deletion. The trips UI deletes through
        // TripRecorder directly, so the hook has to live there rather than in this class.
        tripRecorder.onTripDeleted = { tripId ->
            repositoryScope.launch {
                runCatching { fuelStore.onTripDeleted(tripId) }
                    .onFailure { Log.w(TAG, "Could not drop fuel for deleted trip $tripId", it) }
            }
        }
        // No Bluetooth or GPS work here: permissions may not be granted yet.
        // MainActivity / the logging service call start() once they are.
    }

    // ------------------------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------------------------

    fun hasBluetoothPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /**
     * Starts polling, GPS, trip automation and the connection to the saved adapter.
     * Safe to call repeatedly (e.g. after each permission grant); each part starts once.
     */
    @Synchronized
    fun start() {
        if (!started) {
            started = true
            pollingScheduler.start(repositoryScope)
            startHeartbeat()
            startConnectionWatcher()
            startPowerManagement()
            startMisfireSchedule()
            startFuelAssignment()
            startFillUpDetection()
            startCoachLearning()
            loadRoadMap()
            startShellReceiptTrigger()
            repositoryScope.launch {
                runCatching { ShellReceiptScheduler.ensureScheduled(context) }
                    .onFailure { Log.w(TAG, "Could not schedule the Shell receipt sync", it) }
            }
            startEcuStatusSchedule()
            startDailyMode06Schedule()
            startWeatherSchedule()
            androidAutoObserver = AndroidAutoMonitor.observeConnection(context) {
                Log.d(TAG, "Android Auto projection became active: waking adapter link")
                onCarConnectionEstablished()
            }
        }
        if (hasBluetoothPermission()) {
            bluetoothScanner.refreshPairedDevices()
            if (connectionManager.lastConnectedAddress == null) {
                settings.loadAdapter()?.let { saved ->
                    Log.d(TAG, "Connecting to saved adapter ${saved.name ?: saved.address}")
                    connectionManager.connect(saved.address, saved.isBle)
                }
            }
        }
    }

    fun setStartRecordingOnCarConnection(enabled: Boolean) {
        settings.setStartRecordingOnCarConnection(enabled)
        _startRecordingOnCarConnection.value = enabled
    }

    fun setWeatherLookupEnabled(enabled: Boolean) {
        settings.setWeatherLookupEnabled(enabled)
        _weatherLookupEnabled.value = enabled
    }

    /**
     * Attaches the day's weather brief to every trip.
     *
     * Two paths, because a lookup is network work and must never delay recording:
     * - as soon as the running trip has a GPS fix, the brief is stored on the live trip, so it
     *   also lands in the crash journal and in the finished file;
     * - if a drive ends before the lookup lands (a very short trip), the already-saved trip gets
     *   the brief through [TripRecorder.updateWeather], using the first point it recorded.
     *
     * A failed lookup (no network, no fix, API down, feature off) leaves the trip without
     * weather — never with invented numbers.
     */
    private fun startWeatherSchedule() {
        repositoryScope.launch {
            tripRecorder.currentTrip.map { it?.id }.distinctUntilChanged().collectLatest { tripId ->
                if (tripId == null) return@collectLatest
                val fix = awaitFirstFix(WEATHER_FIX_WAIT_MS) ?: return@collectLatest
                // Re-check after the wait: the owner may have turned the lookup off meanwhile,
                // and the coordinates must not leave the phone after that.
                if (!_weatherLookupEnabled.value) return@collectLatest
                val brief = withContext(Dispatchers.IO) {
                    weatherService.dailyBrief(fix.location.latitude, fix.location.longitude)
                } ?: return@collectLatest
                tripRecorder.recordWeather(brief)
                Log.d(TAG, "Weather attached to $tripId: ${brief.brief}")
            }
        }
        repositoryScope.launch {
            tripRecorder.finishedTripsIncludingRecovered().collect { trip ->
                if (!_weatherLookupEnabled.value || trip.weather != null) return@collect
                // dailyBrief fetches today's conditions; only attach when the trip ended
                // (or started, if there is no end time) today, local. This keeps recovered
                // trips from getting the wrong day's weather.
                val tripDayMs = trip.endTime ?: trip.startTime
                if (!Mode06Schedule.sameLocalDay(tripDayMs, System.currentTimeMillis())) return@collect
                val anchor = trip.geoPoints.firstOrNull() ?: return@collect
                val lat = anchor.latitude ?: return@collect
                val lon = anchor.longitude ?: return@collect
                val brief = withContext(Dispatchers.IO) { weatherService.dailyBrief(lat, lon) }
                    ?: return@collect
                if (!_weatherLookupEnabled.value) return@collect
                // Rewriting the trip file and its sidecar is disk work: keep it off Default.
                val added = withContext(Dispatchers.IO) { tripRecorder.updateWeather(trip.id, brief) }
                if (added) Log.d(TAG, "Weather added to the saved trip ${trip.id}: ${brief.brief}")
            }
        }
    }

    /** Waits for a GPS fix: a trip can start before the first one arrives. */
    private suspend fun awaitFirstFix(maxWaitMs: Long): GpsFix? {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            gpsTracker.freshFix(GPS_FRESH_MS)?.let { return it }
            delay(1_000L)
        }
        return null
    }

    /**
     * The phone just connected to the car / Android Auto (see `CarConnectionRules`).
     *
     * Wakes the app, applies the saved vehicle parameters and brings the adapter link up right
     * away. Recording itself waits until the OBD adapter connects (`ConnectionState.CONNECTED`)
     * or live RPM arrives, so waking up for the other car's head unit never records a trip.
     */
    fun onCarConnectionEstablished() {
        // Called from a manifest receiver, i.e. on the main thread of a possibly cold process:
        // reading the profile, waking the adapter and waiting for the trip-index recovery all do
        // disk work, so none of it may run there (a broadcast only has ~10 s before ANR).
        repositoryScope.launch {
            refreshParametersFromSettings()
            gpsTracker.refreshAvailability()
            start()
            connectionManager.wakeNow()
            if (_backgroundLoggingEnabled.value) ZoomiesLoggingService.start(context)

            carConnectionWakeAtMs = if (
                CarConnectionRules.shouldStartTripOnConnection(
                    enabled = _startRecordingOnCarConnection.value,
                    autoTripRecording = _vehicleProfile.value.autoTripRecording,
                    hasAdapter = _savedAdapter.value != null
                )
            ) {
                System.currentTimeMillis()
            } else {
                0L
            }

            if (carConnectionWakeAtMs > 0L && connectionManager.connectionState.value == ConnectionState.CONNECTED) {
                startTripFromCarConnectionIfReady()
            }
        }
    }

    private fun startTripFromCarConnectionIfReady() {
        val wakeAt = carConnectionWakeAtMs
        if (!CarConnectionRules.shouldStartTripWhenAdapterFound(
                wakeStartedAtMs = wakeAt,
                nowMs = System.currentTimeMillis(),
                enabled = _startRecordingOnCarConnection.value,
                autoTripRecording = _vehicleProfile.value.autoTripRecording,
                hasAdapter = _savedAdapter.value != null
            )
        ) {
            carConnectionWakeAtMs = 0L
            return
        }
        carConnectionWakeAtMs = 0L
        if (tripRecorder.startTripIfIdle(isManual = false)) {
            val startMs = tripRecorder.currentTrip.value?.startTime ?: System.currentTimeMillis()
            Log.d(TAG, "Recording started: Android Auto woke app and OBD adapter connected")
            watchProvisionalTrip(startMs)
        }
    }

    /**
     * Re-reads the saved profile and applies it to the live parts. A process started by the car
     * broadcast already loaded it, but this keeps the recorder's tire correction / knock leeway
     * and the polling cadence exactly in step with what the owner has configured right now.
     */
    private fun refreshParametersFromSettings() {
        val saved = settings.loadProfile()
        _vehicleProfile.value = saved
        pollingScheduler.pollingIntervalMs = saved.pollingIntervalMs
        pollingScheduler.prioritizeFastPids = saved.prioritizeFastPids
        applyTireInfo(saved)
    }

    /**
     * Drops a car-connection trip that never saw engine data. Without this, plugging the phone
     * into the head unit in the driveway would leave an empty trip in the log after the
     * five-minute auto-finish.
     */
    private fun watchProvisionalTrip(startedAtMs: Long) {
        repositoryScope.launch {
            delay(CarConnectionRules.PROVISIONAL_TRIP_GRACE_MS)
            val trip = tripRecorder.currentTrip.value ?: return@launch
            if (trip.startTime != startedAtMs) return@launch
            if (CarConnectionRules.shouldDiscardProvisionalTrip(
                    startedAtMs = startedAtMs,
                    nowMs = System.currentTimeMillis(),
                    engineActiveAtMs = tripRecorder.lastActiveTimeMs
                )
            ) {
                tripRecorder.cancelTrip("car connected but the engine never sent data")
            }
        }
    }

    /** Clears live values whenever fresh vehicle data stops, and starts AA-woken trips once the adapter connects. */
    private fun startConnectionWatcher() {
        repositoryScope.launch {
            connectionManager.connectionState.collect { state ->
                if (state == ConnectionState.CONNECTED) {
                    motionSensors.start()
                    startTripFromCarConnectionIfReady()
                } else {
                    motionSensors.stop()
                    sensorReadingsMutex.withLock { _sensorReadings.value = emptyMap() }
                    _hypermilingMetrics.value = HypermilingMetrics()
                    _coachState.value = CoachState()
                    hypermilingCalculator.reset()
                    luggingSoundManager.onLuggingStateChanged(
                        state = com.example.zoomies.data.hypermiling.LuggingState.NONE,
                        isEnabled = false,
                        volume = 0f
                    )
                }
            }
        }
    }

    /** 1 s tick for auto-finish and GPS-only rows. Only runs while a trip is recording. */
    private fun startHeartbeat() {
        repositoryScope.launch {
            tripRecorder.currentTrip.map { it != null }.distinctUntilChanged().collectLatest { tripActive ->
                while (tripActive && isActive) {
                    delay(1000L)
                    try {
                        heartbeatTick()
                    } catch (e: Exception) {
                        Log.e(TAG, "Heartbeat error", e)
                    }
                }
            }
        }
    }

    /**
     * Records Mode 06 misfire counters once per trip start and then every five minutes.
     *
     * The schedule is keyed on the trip id with collectLatest, so a new trip cancels the old
     * one and the end of a trip (id becomes null) stops it. It only reads while the link is
     * CONNECTED and the engine is running (fresh RPM >= 300), after giving the polling loop
     * ~10 s to settle. [Mode06Manager.readMisfireCounters] takes the adapter's exclusive
     * session, so these reads wait for (and never interleave with) a manual Diagnostics scan
     * or a polling cycle. Each read pauses live data for roughly a second.
     *
     * A transient failure (timeout, dropped link) retries after [MISFIRE_QUICK_RETRY_MS] up to
     * [MISFIRE_QUICK_RETRIES] times; only a definitive "ECU does not support this" answer is
     * remembered and moves straight to the five-minute interval.
     */
    private fun startMisfireSchedule() {
        repositoryScope.launch {
            tripRecorder.currentTrip.map { it?.id }.distinctUntilChanged().collectLatest { tripId ->
                if (tripId == null) return@collectLatest
                try {
                    delay(MISFIRE_SETTLE_MS)
                    // A transient failure (timeout, dropped link) is not "unsupported": retry
                    // quickly a few times so a short trip still gets its start-of-trip read.
                    var transientFailures = 0
                    while (isActive) {
                        awaitMisfireReadiness()
                        val snapshot = mode06Manager.readMisfireCounters()
                        val nextDelayMs = when {
                            snapshot != null -> {
                                tripRecorder.recordMisfireSnapshot(snapshot)
                                transientFailures = 0
                                MISFIRE_INTERVAL_MS
                            }
                            mode06Manager.misfireSupported.value == false -> {
                                // Remember it on the trip so the detail screen can say
                                // "Not supported by the ECU" instead of "no reads".
                                tripRecorder.recordMisfireSupport(false)
                                transientFailures = 0
                                MISFIRE_INTERVAL_MS
                            }
                            else -> {
                                transientFailures++
                                if (transientFailures <= MISFIRE_QUICK_RETRIES) {
                                    MISFIRE_QUICK_RETRY_MS
                                } else {
                                    MISFIRE_INTERVAL_MS
                                }
                            }
                        }
                        delay(nextDelayMs)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Misfire schedule failed; will retry on the next trip", e)
                }
            }
        }
    }

    private fun loadRoadMap() {
        repositoryScope.launch(Dispatchers.IO) {
            runCatching {
                RoadLimitTracker(SpeedLimitMap(context.assets.open(SpeedLimitMap.ASSET).use { it.readBytes() }))
            }.onSuccess { roadLimits = it }.onFailure { Log.w(TAG, "Could not read the speed limit map", it) }
        }
    }

    /**
     * Loads the saved coach model straight away, then keeps fitting it from the trip files:
     * a first pass 15 s in (once startup has settled), and another after every finished trip.
     * Fitting never runs while a trip is being recorded, and every failure is logged here so a
     * broken trip file can never cost data collection.
     */
    private fun startCoachLearning() {
        repositoryScope.launch {
            runCatching { coachLearner.loadModel()?.let { _coachModel.value = it } }
                .onFailure { Log.w(TAG, "Could not load the saved coach model", it) }
        }
        repositoryScope.launch {
            delay(COACH_LEARN_DELAY_MS)
            runCatching { coachLearner.learnMissing { _coachModel.value = it } }
                .onFailure { Log.w(TAG, "Coach learning failed", it) }
            tripRecorder.finishedTripsIncludingRecovered().collect {
                runCatching { coachLearner.learnMissing { model -> _coachModel.value = model } }
                    .onFailure { Log.w(TAG, "Coach learning after a finished trip failed", it) }
            }
        }
    }

    /**
     * Compares each finished trip's parked start fuel level with the previous trip's parked end
     * level. A big rise becomes a suggestion + low-importance notification; the fuel log is only
     * written after the owner confirms the prefilled sheet.
     */
    private fun startFillUpDetection() {
        repositoryScope.launch {
            runCatching { fillUpSuggestions.ensureLoaded() }
            tripRecorder.finishedTripsIncludingRecovered().collect { trip ->
                runCatching {
                    val suggestion = fillUpSuggestions.onTripFinished(trip)
                    if (suggestion != null && suggestion.id != lastFillUpNotificationId) {
                        lastFillUpNotificationId = suggestion.id
                        com.example.zoomies.data.fuel.FillUpNotifier.notify(context, suggestion)
                    }
                }.onFailure { Log.w(TAG, "Fill-up detection failed for ${trip.id}", it) }
            }
        }
    }

    /**
     * After a trip finishes the recorder may have just closed the stop that contained a Shell
     * fill; asking for a sync soon lets the receipt use the new "after" gauge reading.
     */
    private fun startShellReceiptTrigger() {
        repositoryScope.launch {
            tripRecorder.finishedTripsIncludingRecovered().collect {
                runCatching {
                    if (ShellReceiptServices.settings(context).load() != null) {
                        ShellReceiptScheduler.syncSoon(context)
                    }
                }.onFailure { Log.w(TAG, "Could not schedule a Shell receipt sync", it) }
            }
        }
    }

    /** Drops the suggestion (dismissed or logged) and its notification. */
    suspend fun dismissFillUpSuggestion(suggestionId: String) {
        fillUpSuggestions.dismiss(suggestionId)
        com.example.zoomies.data.fuel.FillUpNotifier.cancel(context)
        if (lastFillUpNotificationId == suggestionId) lastFillUpNotificationId = null
    }

    /**
     * Writes a fill-up built from a Shell receipt. [FuelStore.addFillUp] replaces by id, so the
     * same call also serves the merge case (the receipt completes a hand-logged fill-up).
     */
    suspend fun importReceiptFillUp(fillUp: FuelFillUp) {
        withContext(Dispatchers.IO) {
            tripRecorder.awaitReady()
            runCatching { fuelStore.addFillUp(fillUp, fuelTripStarts()) }
                .onFailure { Log.w(TAG, "Could not import the Shell fill-up ${fillUp.id}", it) }
        }
    }

    /** Drops a live "looks like you filled up" suggestion whose parked gap covers [timeMs]. */
    suspend fun dismissFillUpSuggestionCovering(timeMs: Long) {
        runCatching { fillUpSuggestions.ensureLoaded() }
        val suggestion = fillUpSuggestions.suggestion.value ?: return
        val window = 30 * 60_000L
        if (timeMs in (suggestion.previousTripEndMs - window)..(suggestion.thisTripStartMs + window)) {
            dismissFillUpSuggestion(suggestion.id)
        }
    }

    /**
     * The review sheet's Add action: import the receipt, then retire it from the review list.
     * Launched in [repositoryScope] so leaving the screen cannot cancel the import halfway.
     */
    fun addReviewedShellReceipt(pending: PendingShellReceipt) {
        repositoryScope.launch {
            runCatching {
                val fillUp = ShellReceiptMatcher.toFillUp(pending.receipt, pending.filledToFull)
                importReceiptFillUp(fillUp)
                ShellReceiptServices.store(context)
                    .resolvePending(pending.receipt.messageId, ReceiptOutcome.ADDED)
                dismissFillUpSuggestionCovering(pending.receipt.pumpTimeMs)
            }.onFailure {
                Log.w(TAG, "Could not add Shell receipt ${pending.receipt.messageId}", it)
            }
        }
    }

    /** The review sheet's Edit path was saved: the receipt's fill-up now exists in the log. */
    fun markShellReceiptLogged(messageId: String) {
        repositoryScope.launch {
            runCatching {
                ShellReceiptServices.store(context).resolvePending(messageId, ReceiptOutcome.ADDED)
            }.onFailure { Log.w(TAG, "Could not mark Shell receipt $messageId logged", it) }
        }
    }

    /** The review sheet's Skip action. */
    fun skipShellReceipt(messageId: String) {
        repositoryScope.launch {
            runCatching {
                ShellReceiptServices.store(context)
                    .resolvePending(messageId, ReceiptOutcome.SKIPPED_BY_USER)
            }.onFailure { Log.w(TAG, "Could not skip Shell receipt $messageId", it) }
        }
    }

    /** The review sheet's "Skip all" action. */
    fun skipAllShellReceipts() {
        repositoryScope.launch {
            runCatching {
                ShellReceiptServices.store(context)
                    .resolveAllPending(ReceiptOutcome.SKIPPED_BY_USER)
            }.onFailure { Log.w(TAG, "Could not skip the Shell receipts", it) }
        }
    }

    /**
     * Quiet ECU status reads: one right after the trip starts (engine run time, warm-ups,
     * distance/minutes since codes cleared, MIL history, readiness), then 0101 every 15 minutes
     * so monitors have time to complete while driving.
     */
    private fun startEcuStatusSchedule() {
        repositoryScope.launch {
            tripRecorder.currentTrip.map { it?.id }.distinctUntilChanged().collectLatest { tripId ->
                if (tripId == null) return@collectLatest
                try {
                    delay(ECU_STATUS_SETTLE_MS)
                    var firstReadDone = false
                    while (isActive) {
                        val snapshot = ecuStatusManager.readEcuStatus(includeCounters = !firstReadDone)
                        if (snapshot != null) {
                            tripRecorder.recordEcuStatus(snapshot)
                            firstReadDone = true
                        }
                        delay(if (firstReadDone) ECU_STATUS_READINESS_INTERVAL_MS else ECU_STATUS_RETRY_MS)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "ECU status schedule failed; will retry on the next trip", e)
                }
            }
        }
    }

    /**
     * Once per calendar day, after the engine is warm (and preferably stopped), runs the full
     * Mode 06 monitor read quietly and stores it on the trip. Last-resort at 20 minutes into the
     * trip so a drive without a stop still gets a read.
     */
    private fun startDailyMode06Schedule() {
        repositoryScope.launch {
            tripRecorder.currentTrip.map { it?.id }.distinctUntilChanged().collectLatest { tripId ->
                if (tripId == null) return@collectLatest
                try {
                    if (lastDailyMode06Ms == 0L) lastDailyMode06Ms = lastDailyMode06FromHistory()
                    while (isActive) {
                        delay(DAILY_MODE06_CHECK_MS)
                        val trip = tripRecorder.currentTrip.value ?: break
                        val now = System.currentTimeMillis()
                        if (!Mode06Schedule.shouldRun(
                                nowMs = now,
                                lastDailyReadMs = lastDailyMode06Ms,
                                coolantC = freshValue(ObdPid.COOLANT_TEMP),
                                speedKmh = freshValue(ObdPid.VEHICLE_SPEED),
                                tripStartMs = trip.startTime
                            )
                        ) continue
                        val monitors = mode06Manager.readFullMode06Quiet()
                        if (monitors.isNotEmpty()) {
                            tripRecorder.recordDailyMode06(
                                monitors.map { result ->
                                    Mode06MonitorRecord(
                                        mid = result.mid,
                                        tid = result.tid,
                                        name = result.name,
                                        value = result.value,
                                        minLimit = result.minLimit,
                                        maxLimit = result.maxLimit,
                                        unit = result.unit,
                                        passed = result.passed,
                                        cylinderNumber = result.cylinderNumber
                                    )
                                }
                            )
                            lastDailyMode06Ms = now
                            break
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Daily Mode 06 schedule failed; will retry on the next trip", e)
                }
            }
        }
    }

    /** The most recent trip today that already holds a daily Mode 06 read, or 0. */
    private suspend fun lastDailyMode06FromHistory(): Long = withContext(Dispatchers.IO) {
        runCatching {
            val tripsDir = TripFiles.tripsDir(context.filesDir)
            TripFiles.readAllSummaries(tripsDir)
                .filter { it.mode06Monitors.isNotEmpty() && Mode06Schedule.sameLocalDay(it.startTime, System.currentTimeMillis()) }
                .maxOfOrNull { it.startTime } ?: 0L
        }.getOrDefault(0L)
    }

    /** Latest fresh reading for [pid], using the same freshness windows as a polling cycle. */
    private fun freshValue(pid: ObdPid): Float? {
        val reading = _sensorReadings.value[pid] ?: return null
        val age = System.currentTimeMillis() - reading.timestamp
        return if (age in 0..maxAgeFor(pid)) reading.rawValue else null
    }

    /**
     * Assigns the fuel in the tank when a trip starts. Keyed on the trip id so a new trip
     * re-runs the rules exactly once; the store itself ignores trips with a manual override.
     */
    private fun startFuelAssignment() {
        repositoryScope.launch {
            var lastAssignedTripId: String? = null
            tripRecorder.currentTrip.collect { trip ->
                if (trip != null && trip.id != lastAssignedTripId) {
                    lastAssignedTripId = trip.id
                    runCatching { fuelStore.onTripStarted(trip.id, trip.startTime) }
                        .onFailure { Log.w(TAG, "Could not assign fuel to trip ${trip.id}", it) }
                }
            }
        }
    }

    /**
     * The trips a fill-up change can apply to: every loaded history summary plus the trip that
     * is recording right now. Ends are included so a fill-up logged mid-drive applies to that
     * drive; the recording trip is flagged [FuelTripStart.inProgress] because its end is not
     * final yet.
     */
    private fun fuelTripStarts(): List<FuelTripStart> {
        val history = tripRecorder.tripHistory.value.map {
            FuelTripStart(it.id, it.startTime, it.endTime, inProgress = false)
        }
        val current = tripRecorder.currentTrip.value?.let {
            FuelTripStart(it.id, it.startTime, it.endTime, inProgress = true)
        }
        return (history + listOfNotNull(current)).distinctBy { it.id }
    }

    // ------------------------------------------------------------------------------------
    // Fuel log entry points (UI)
    // ------------------------------------------------------------------------------------

    /** Logs a fill-up and re-applies the fuel rules to every trip it could affect. */
    fun logFuelFillUp(fillUp: FuelFillUp) {
        repositoryScope.launch {
            // The reassignment drops AUTO entries for trips it is not given, so the history scan
            // must be complete first; otherwise an early fill-up would erase older assignments.
            tripRecorder.awaitReady()
            runCatching { fuelStore.addFillUp(fillUp, fuelTripStarts()) }
                .onFailure { Log.w(TAG, "Could not log the fill-up", it) }
        }
    }

    /** Edits a fill-up (time, price, litres, grade) and re-applies the fuel rules. */
    fun updateFuelFillUp(fillUp: FuelFillUp) {
        repositoryScope.launch {
            tripRecorder.awaitReady()
            runCatching { fuelStore.updateFillUp(fillUp, fuelTripStarts()) }
                .onFailure { Log.w(TAG, "Could not update the fill-up ${fillUp.id}", it) }
        }
    }

    /** Deletes a fill-up; affected trips fall back to the previous fill-up or lose their fuel. */
    fun deleteFuelFillUp(fillUpId: String) {
        repositoryScope.launch {
            tripRecorder.awaitReady()
            runCatching { fuelStore.deleteFillUp(fillUpId, fuelTripStarts()) }
                .onFailure { Log.w(TAG, "Could not delete the fill-up $fillUpId", it) }
        }
    }

    /** A per-trip manual fuel choice (copy of an existing fill-up or typed values). */
    fun setManualTripFuel(
        tripId: String,
        fillUpId: String?,
        grade: FuelGrade,
        octane: Int,
        brand: String?,
        pricePerLitre: Double?
    ) {
        repositoryScope.launch {
            runCatching { fuelStore.setManualTripFuel(tripId, fillUpId, grade, octane, brand, pricePerLitre) }
                .onFailure { Log.w(TAG, "Could not set the fuel for trip $tripId", it) }
        }
    }

    /** Removes a manual choice and re-applies the normal fuel rules for that trip. */
    fun revertTripFuelToAuto(tripId: String) {
        repositoryScope.launch {
            tripRecorder.awaitReady()
            runCatching { fuelStore.revertToAuto(tripId, fuelTripStarts()) }
                .onFailure { Log.w(TAG, "Could not revert the fuel for trip $tripId", it) }
        }
    }

    /** Suspends until the adapter is connected and a fresh RPM sample says the engine runs. */
    private suspend fun awaitMisfireReadiness() {
        val rpmAgeLimit = maxAgeFor(ObdPid.ENGINE_RPM)
        while (true) {
            val now = System.currentTimeMillis()
            val rpm = _sensorReadings.value[ObdPid.ENGINE_RPM]
                ?.takeIf { now - it.timestamp in 0..rpmAgeLimit }
                ?.rawValue
            if (connectionManager.connectionState.value == ConnectionState.CONNECTED &&
                (rpm ?: 0f) >= MISFIRE_MIN_RPM
            ) {
                return
            }
            delay(1000L)
        }
    }

    /**
     * Applies [PowerPolicy] to the current [powerMode]: GPS only while driving, and the
     * foreground service only while driving or parked (it stops itself once idle).
     */
    private fun startPowerManagement() {
        repositoryScope.launch {
            powerMode.collect { mode ->
                if (PowerPolicy.gpsWanted(mode)) gpsTracker.start() else gpsTracker.stop()
                if (mode != PowerMode.AWAY && _backgroundLoggingEnabled.value) {
                    ZoomiesLoggingService.start(context)
                }
                // While the car is parked (link may be dropped, app frozen) or away, let Android
                // wake us for the inexact background checks. Driving cancels them.
                if (mode == PowerMode.DRIVING) {
                    BackgroundCheckScheduler.cancel(context)
                } else if (isBackgroundChecksEnabled()) {
                    BackgroundCheckScheduler.update(context, enabled = true, lastEngineActivityMs = lastEngineActivityMs)
                } else {
                    BackgroundCheckScheduler.cancel(context)
                }
            }
        }
    }

    /** App came to the foreground: the user may be about to drive, so reconnect right away. */
    fun onAppForeground() {
        isAppVisible = true
        // Location or its permission may have been changed in system settings meanwhile.
        gpsTracker.refreshAvailability()
        if (isBackgroundChecksEnabled()) refreshBackgroundChecks()
        if (!started) return
        if (connectionManager.lastConnectedAddress != null) connectionManager.wakeNow() else start()
    }

    /** App went to the background (onStop): a background check must not park a link the user just woke. */
    fun onAppBackground() { isAppVisible = false }

    /**
     * A background check saw the car awake: bring the pipeline up and wake the adapter link
     * without waiting for the next retry. Recording still starts on the normal RPM rule.
     */
    fun onCarNearby() {
        start()
        connectionManager.wakeNow()
    }

    /** Latest moment the engine was known to be running or the car moving (wall clock). */
    val lastEngineActivityMs: Long
        get() = maxOf(lastEngineRunningTime, tripRecorder.lastActiveTimeMs)

    /** Alarm receiver path when the process is already alive: wake the existing loop. */
    fun onBackgroundCheckWake() = onCarNearby()

    /**
     * The stored companion association, only when it belongs to the currently saved adapter.
     * Changing or forgetting the adapter drops the old association instead of silently reusing it.
     */
    fun companionAssociation(): CompanionAssociationRecord? {
        val saved = savedAdapter.value ?: return null
        val record = settings.loadCompanionAssociation() ?: return null
        return record.takeIf { it.macAddress.equals(saved.address, ignoreCase = true) }
    }

    /** True when the system still reports the stored association (used for the Settings status). */
    fun isCompanionAssociated(): Boolean {
        val record = companionAssociation() ?: return false
        return companionPairing.isAssociated(record)
    }

    fun saveCompanionAssociation(record: CompanionAssociationRecord) {
        settings.saveCompanionAssociation(record)
        refreshBackgroundChecks()
    }

    fun clearCompanionAssociation() {
        companionAssociation()?.let { runCatching { companionPairing.disassociate(it) } }
        settings.clearCompanionAssociation()
        BackgroundCheckScheduler.cancel(context)
    }

    /** Alarms are only useful with a saved adapter, a companion pairing and auto-trip recording. */
    fun isBackgroundChecksEnabled(): Boolean = PowerPolicy.shouldScheduleBackgroundChecks(
        adapterSaved = savedAdapter.value != null,
        companionAssociated = companionAssociation() != null,
        autoTripRecording = _vehicleProfile.value.autoTripRecording
    )

    private fun refreshBackgroundChecks() {
        if (powerMode.value == PowerMode.DRIVING) {
            BackgroundCheckScheduler.cancel(context)
        } else {
            BackgroundCheckScheduler.update(context, isBackgroundChecksEnabled(), lastEngineActivityMs)
        }
    }

    fun isCompanionOfferDismissed(): Boolean = settings.isCompanionOfferDismissed()

    fun dismissCompanionOffer() = settings.dismissCompanionOffer()

    fun setBackgroundLoggingEnabled(enabled: Boolean) {
        settings.setBackgroundLoggingEnabled(enabled)
        _backgroundLoggingEnabled.value = enabled
        if (enabled && powerMode.value != PowerMode.AWAY) ZoomiesLoggingService.start(context)
        if (!enabled) ZoomiesLoggingService.stop(context)
    }

    fun setKeepScreenOnWhileDriving(enabled: Boolean) {
        settings.setKeepScreenOnWhileDriving(enabled)
        _keepScreenOnWhileDriving.value = enabled
    }

    fun setCarBluetooth(device: SavedAdapter?) {
        settings.saveCarBluetooth(device)
        _carBluetooth.value = device
    }

    private fun heartbeatTick() {
        val now = System.currentTimeMillis()
        val profile = _vehicleProfile.value
        gpsTracker.checkForMissingFix()
        val trip = tripRecorder.currentTrip.value ?: return

        // Auto-finish: engine off (no fresh RPM/speed) for 5 minutes.
        if (profile.autoTripRecording) {
            val lastActive = maxOf(lastEngineRunningTime, tripRecorder.lastActiveTimeMs, trip.startTime)
            if (now - lastActive >= AUTO_FINISH_MS) {
                Log.d(TAG, "Auto-finishing trip: no engine activity for 5 minutes")
                tripRecorder.finishTrip()
                return
            }
        }

        // OBD silent (link down or ignition off): record GPS-only rows while GPS is fresh,
        // flagged as OBD-stale. Never repeat old OBD values.
        if (now - lastObdCycleTime >= OBD_STALE_MS) {
            val fix = gpsTracker.freshFix(GPS_FRESH_MS) ?: return
            val loc = fix.location
            val gpsSpeed = if (loc.hasSpeed() && loc.accuracy <= 25f) loc.speed * 3.6f else null
            tripRecorder.recordSample(
                TelemetrySample(
                    timestampMs = now,
                    obdSpeedKmh = null,
                    gpsSpeedKmh = gpsSpeed,
                    fuelFlowLph = null,
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    horizontalAccuracyM = loc.accuracy,
                    altitudeMslM = fix.altitudeMslM,
                    altitudeEllipsoidM = fix.altitudeEllipsoidM,
                    verticalAccuracyM = fix.verticalAccuracyM,
                    gpsAgeMs = fix.ageMs(),
                    obdAgeMs = null
                )
            )
        }
    }

    // ------------------------------------------------------------------------------------
    // Connection control (UI entry points)
    // ------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    fun connectBluetooth(address: String, isBle: Boolean) {
        bluetoothScanner.stopScan()
        val name = (bluetoothScanner.discoveredDevices.value + bluetoothScanner.pairedDevices.value)
            .firstOrNull { it.address.equals(address, ignoreCase = true) }?.name
        val adapter = SavedAdapter(address, isBle, name)
        val previousAssociation = settings.loadCompanionAssociation()
        settings.saveAdapter(adapter)
        _savedAdapter.value = adapter
        if (previousAssociation != null && !previousAssociation.macAddress.equals(address, ignoreCase = true)) {
            // The user picked a different adapter: the old companion pairing no longer applies.
            runCatching { companionPairing.disassociate(previousAssociation) }
            settings.clearCompanionAssociation()
        }
        refreshBackgroundChecks()
        connectionManager.connect(address, isBle)
    }

    /** Disconnects and forgets the saved adapter, so nothing auto-connects until the user picks one. */
    fun forgetAdapter() {
        connectionManager.disconnect()
        settings.loadCompanionAssociation()?.let { runCatching { companionPairing.disassociate(it) } }
        settings.clearCompanionAssociation()
        settings.clearAdapter()
        _savedAdapter.value = null
        BackgroundCheckScheduler.cancel(context)
    }

    fun dismissFirstRunCard() {
        settings.dismissFirstRunCard()
        _firstRunCardDismissed.value = true
    }

    /** Reconnects to the current or saved adapter. Never guesses a device. */
    fun reconnect() {
        if (connectionManager.reconnect()) return
        val saved = settings.loadAdapter()
        if (saved != null && hasBluetoothPermission()) {
            connectionManager.connect(saved.address, saved.isBle)
        }
    }

    /** Kept for API compatibility; connects only to the adapter the user chose. */
    fun connectDefaultAdapter() = reconnect()

    fun disconnect() {
        connectionManager.disconnect()
    }

    fun resetBluetoothStack(): String = connectionManager.resetBluetoothStack()

    fun setPidEnabled(pid: ObdPid, enabled: Boolean) {
        pollingScheduler.setPidEnabled(pid, enabled)
        settings.saveEnabledPids(pollingScheduler.enabledPids.value)
    }

    fun updateVehicleProfile(newProfile: VehicleProfile) {
        _vehicleProfile.value = newProfile
        pollingScheduler.pollingIntervalMs = newProfile.pollingIntervalMs
        pollingScheduler.prioritizeFastPids = newProfile.prioritizeFastPids
        settings.saveProfile(newProfile)
        applyTireInfo(newProfile)
        refreshBackgroundChecks()
    }

    private fun applyTireInfo(p: VehicleProfile) {
        val label = if (p.tireRolloutOverrideMm != null) "${p.activeTire.displayName()} (rollout ${p.tireRolloutOverrideMm.toInt()} mm)"
        else p.activeTire.displayName()
        tripRecorder.setTireInfo(p.totalSpeedCorrection, label)
        tripRecorder.setKnockThresholds(p.knockIgnoreDeg, p.knockHardPullFill)
    }

    // ------------------------------------------------------------------------------------
    // Data flow
    // ------------------------------------------------------------------------------------

    private suspend fun onPidReceived(pid: ObdPid, rawValue: Float, timestampMs: Long) {
        // OBD speed assumes the factory tire size; convert to true road speed once, here,
        // so every screen, the trip distance and gear detection see the same corrected value.
        val value = if (pid == ObdPid.VEHICLE_SPEED) rawValue * _vehicleProfile.value.totalSpeedCorrection else rawValue
        sensorReadingsMutex.withLock {
            val currentMap = _sensorReadings.value.toMutableMap()
            val existing = currentMap[pid]
            currentMap[pid] = SensorReading(
                pid = pid,
                rawValue = value,
                timestamp = timestampMs,
                minValue = if (existing != null) minOf(existing.minValue, value) else value,
                maxValue = if (existing != null) maxOf(existing.maxValue, value) else value,
                history = ((existing?.history ?: emptyList()) + value).takeLast(25)
            )
            _sensorReadings.value = currentMap
        }
        if (pid == ObdPid.VEHICLE_SPEED) accelerationManager.onSpeedUpdate(value)
    }

    /** Freshness window per PID priority: fast PIDs must be recent, slow ones can be older. */
    private fun maxAgeFor(pid: ObdPid): Long = when (pid.priority) {
        PidPriority.HIGH -> 2_000L
        PidPriority.MEDIUM -> 4_000L
        PidPriority.LOW -> 30_000L
    }

    private fun onCycleComplete(snapshot: CycleSnapshot) {
        val now = snapshot.endMs
        lastObdCycleTime = now
        val readings = _sensorReadings.value
        fun fresh(pid: ObdPid): SensorReading? = readings[pid]?.takeIf { now - it.timestamp in 0..maxAgeFor(pid) }
        fun v(pid: ObdPid): Float? = fresh(pid)?.rawValue

        val profile = _vehicleProfile.value
        val rpmReading = fresh(ObdPid.ENGINE_RPM)
        val speedKmh = v(ObdPid.VEHICLE_SPEED) // already tire-corrected in onPidReceived
        val rpm = rpmReading?.rawValue
        val load = v(ObdPid.ENGINE_LOAD)
        val throttle = v(ObdPid.RELATIVE_THROTTLE_POS)
        val map = v(ObdPid.INTAKE_MAP)
        val iat = v(ObdPid.INTAKE_AIR_TEMP)
        val knock = v(ObdPid.KNOCK_RETARD)
        val absLoad = v(ObdPid.ABSOLUTE_LOAD)
        val baro = v(ObdPid.BAROMETRIC_PRESSURE)
        val fuelSystemStatus = v(ObdPid.FUEL_SYSTEM_STATUS)
        val voltage = v(ObdPid.CONTROL_MODULE_VOLTAGE)
        val fuelLevel = v(ObdPid.FUEL_TANK_LEVEL)
        val ambient = v(ObdPid.AMBIENT_AIR_TEMP)
        val catalystTemp = v(ObdPid.CATALYST_TEMP_B1S1)
        val evapPurge = v(ObdPid.EVAP_PURGE)
        val evapVaporPressure = v(ObdPid.EVAP_VAPOR_PRESSURE)

        // Load/MAP must have been read within 400 ms of RPM to be combined with it.
        val rpmTs = snapshot.samples[ObdPid.ENGINE_RPM]?.timestampMs
        // Whichever signal cylinder fill comes from must be this cycle's, read next to RPM.
        val fillTs = listOf(ObdPid.INTAKE_MAP, ObdPid.ABSOLUTE_LOAD, ObdPid.ENGINE_LOAD)
            .firstNotNullOfOrNull { pid -> snapshot.samples[pid]?.timestampMs }
        val coherent = rpmTs != null && fillTs != null && abs(fillTs - rpmTs) <= COHERENCE_MS

        val metrics = hypermilingCalculator.calculate(
            speedKmh = speedKmh ?: 0f,
            engineRpm = rpm ?: 0f,
            mafGPerSec = v(ObdPid.MAF_FLOW_RATE),
            throttlePosition = throttle ?: 0f,
            engineLoad = load ?: 0f,
            coolantTempC = v(ObdPid.COOLANT_TEMP) ?: 85f,
            mapKpa = map,
            intakeTempC = iat,
            profile = profile,
            commandedLambda = v(ObdPid.COMMANDED_LAMBDA),
            measuredLambda = v(ObdPid.MEASURED_LAMBDA) ?: v(ObdPid.MEASURED_LAMBDA_CURRENT),
            fuelRateLph = v(ObdPid.FUEL_RATE),
            fuelSystemStatus = v(ObdPid.FUEL_SYSTEM_STATUS)?.toInt(),
            knockRetard = knock,
            absoluteLoadPercent = absLoad,
            baroKpa = baro,
            pedalPercent = v(ObdPid.ACCEL_PEDAL_D),
            loadRpmCoherent = coherent,
            timestampMs = rpmTs ?: now
        )
        _hypermilingMetrics.value = metrics

        luggingSoundManager.onLuggingStateChanged(
            state = metrics.luggingState,
            // The car screen has its own three sounds, one per colour.
            isEnabled = profile.luggingAudioAlertsEnabled && !carScreenActive,
            volume = profile.luggingAudioVolume
        )

        // Taken before the coach update so the window is consumed exactly once per
        // cycle even if the coach faults.
        val motion = motionSensors.take()

        val fix = gpsTracker.freshFix(GPS_FRESH_MS)
        val loc = fix?.location

        // Advice must never cost a trip point: a coach fault is logged and the cycle goes on.
        runCatching {
            val roadLimit = loc?.takeIf { it.accuracy <= 25f }?.let {
                roadLimits?.update(it.elapsedRealtimeNanos / 1_000_000L, it.latitude, it.longitude, speedKmh ?: 0f, if (it.hasBearing()) it.bearing else null)
            }
            val newCoachState = coachEngine.update(
                CoachSample.from(
                    timestampMs = rpmTs ?: now,
                    speedKmh = speedKmh,
                    rpm = rpm,
                    coolantC = v(ObdPid.COOLANT_TEMP),
                    gpsSlopePercent = tripRecorder.freshSlopePercent(now),
                    metrics = metrics,
                    motion = motion,
                    roadLimit = roadLimit
                ),
                profile,
                _coachModel.value
            )
            _coachState.value = newCoachState
            coachSoundPlayer.onCoachState(newCoachState, profile, carScreenActive)
        }.onFailure { Log.w(TAG, "Coach update failed", it) }

        val engineActive = (rpm ?: 0f) >= 300f || (speedKmh ?: 0f) > 3f
        if (engineActive) lastEngineRunningTime = now

        // The owner's rule: record from the moment the engine is running, moving or not. A
        // key-on/engine-off cycle (RPM 0) must not start a trip; the 5-minute auto-finish grace
        // keeps a short stop inside the same trip.
        if (TripStartRules.shouldAutoStart(
                autoTripRecording = profile.autoTripRecording,
                hasFreshRpm = rpmReading != null,
                rpm = rpm
            )
        ) {
            if (tripRecorder.startTripIfIdle(isManual = false)) {
                Log.d(TAG, "Auto-started trip at ${rpm?.toInt() ?: 0} rpm")
                lastEngineRunningTime = now
            }
        }

        val gpsSpeed = loc?.takeIf { it.hasSpeed() && it.accuracy <= 25f }?.speed?.times(3.6f)
        val obdAge = listOfNotNull(
            fresh(ObdPid.VEHICLE_SPEED)?.timestamp, rpmReading?.timestamp, fresh(ObdPid.ENGINE_LOAD)?.timestamp
        ).minOrNull()?.let { now - it }

        tripRecorder.recordSample(
            TelemetrySample(
                timestampMs = now,
                obdSpeedKmh = speedKmh,
                gpsSpeedKmh = gpsSpeed, // used only for the tire/speed cross-check here
                fuelFlowLph = if (metrics.fuelFlowKnown) metrics.fuelFlowLitersPerHour else null,
                instantLPer100Km = metrics.instantLPer100Km,
                isDfco = metrics.isDfcoActive,
                rpm = rpm,
                load = load,
                throttle = throttle,
                latitude = loc?.latitude,
                longitude = loc?.longitude,
                horizontalAccuracyM = loc?.accuracy,
                altitudeMslM = fix?.altitudeMslM,
                altitudeEllipsoidM = fix?.altitudeEllipsoidM,
                verticalAccuracyM = fix?.verticalAccuracyM,
                gpsAgeMs = fix?.ageMs(),
                obdAgeMs = obdAge,
                ignitionTiming = v(ObdPid.TIMING_ADVANCE),
                coolantTempC = v(ObdPid.COOLANT_TEMP),
                intakeAirTempC = iat,
                shortTermFuelTrim = v(ObdPid.SHORT_TERM_FUEL_TRIM_1),
                longTermFuelTrim = v(ObdPid.LONG_TERM_FUEL_TRIM_1),
                commandedLambda = v(ObdPid.COMMANDED_LAMBDA),
                measuredLambda = v(ObdPid.MEASURED_LAMBDA) ?: v(ObdPid.MEASURED_LAMBDA_CURRENT),
                mafGPerSec = v(ObdPid.MAF_FLOW_RATE),
                intakeMapKpa = map,
                fuelRailPressureBar = v(ObdPid.FUEL_RAIL_PRESSURE_DIRECT),
                knockRetard = knock,
                isLugging = metrics.isLugging,
                isAboutToLug = metrics.isAboutToLug,
                fill = metrics.fill,
                fillSource = metrics.fillSource?.csvName,
                absoluteLoadPercent = absLoad,
                baroKpa = baro,
                pedalPercent = v(ObdPid.ACCEL_PEDAL_D),
                knockFlagged = metrics.knock.flagged,
                fuelSystemStatus = fuelSystemStatus,
                controlModuleVoltage = voltage,
                fuelLevelPercent = fuelLevel,
                ambientAirTempC = ambient,
                catalystTempC = catalystTemp,
                evapPurgePercent = evapPurge,
                evapVaporPressurePa = evapVaporPressure,
                motion = motion,
                motionSlopePercent = coachEngine.motionSlopePercent,
                unsupportedPids = pollingScheduler.unsupportedPidCodes
            )
        )

        // Live charts at most 2 Hz
        if (now - lastGraphUpdateTime >= 500L) {
            lastGraphUpdateTime = now
            _liveGraphSpeed.value = (_liveGraphSpeed.value + (speedKmh ?: 0f)).takeLast(60)
            _liveGraphEconomy.value = (_liveGraphEconomy.value + EconomyFormat.forChart(metrics.instantLPer100Km)).takeLast(60)
            _liveGraphLoad.value = (_liveGraphLoad.value + (load ?: 0f)).takeLast(60)
            _liveGraphRpm.value = (_liveGraphRpm.value + (rpm ?: 0f)).takeLast(60)
            _liveGraphFuelRate.value = (_liveGraphFuelRate.value + metrics.fuelFlowLitersPerHour).takeLast(60)
        }
    }

    fun clearAllAppData() {
        tripRecorder.clearAllTripData()
        BackgroundCheckScheduler.cancel(context)
        // The fuel log is part of the owner's data; clearing the app means clearing it too.
        repositoryScope.launch {
            runCatching { fuelStore.clearAll() }
                .onFailure { Log.w(TAG, "Could not clear the fuel log", it) }
        }
        // The receipt history (handled/waiting/pending) is owner data too, so it goes with the
        // fuel log. The saved link is NOT cleared: the link is just the transport for the same
        // kind of synced data.
        repositoryScope.launch {
            runCatching { ShellReceiptServices.store(context).clearAll() }
                .onFailure { Log.w(TAG, "Could not clear Shell receipts", it) }
        }
        // The learned coach sums are owner data fitted from the trips being cleared, so they
        // go with them and the coach falls back to the offline defaults.
        repositoryScope.launch {
            runCatching { coachLearner.clear() }
                .onFailure { Log.w(TAG, "Could not clear the coach store", it) }
            _coachModel.value = CoachModel()
        }
        _sensorReadings.value = emptyMap()
        _liveGraphSpeed.value = emptyList()
        _liveGraphEconomy.value = emptyList()
        _liveGraphLoad.value = emptyList()
        _liveGraphRpm.value = emptyList()
        _liveGraphFuelRate.value = emptyList()
        settings.clearAll()
        pollingScheduler.resetEnabledPids()
        // The removed AI feature left files, a prefs file (with the encrypted API key) and a
        // Keystore entry behind; "clear all" must wipe those too. Only here, never on startup.
        repositoryScope.launch(Dispatchers.IO) {
            runCatching {
                File(context.filesDir, "ai").deleteRecursively()
                context.deleteSharedPreferences("zoomies_ai")
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                if (ks.containsAlias("zoomies_deepseek_key")) ks.deleteEntry("zoomies_deepseek_key")
            }.onFailure { Log.w(TAG, "Could not clear legacy AI data", it) }
        }
        // Re-read every settings-backed flow so the in-memory values match the stored defaults
        // (the previous hard-coded values left some flows out of sync with the cleared prefs).
        _savedAdapter.value = settings.loadAdapter()
        _carBluetooth.value = settings.loadCarBluetooth()
        _backgroundLoggingEnabled.value = settings.isBackgroundLoggingEnabled()
        _keepScreenOnWhileDriving.value = settings.isKeepScreenOnWhileDriving()
        _startRecordingOnCarConnection.value = settings.isStartRecordingOnCarConnection()
        _weatherLookupEnabled.value = settings.isWeatherLookupEnabled()
        _firstRunCardDismissed.value = settings.isFirstRunCardDismissed()
        updateVehicleProfile(VehicleProfile())
    }

    companion object {
        private const val TAG = "TelemetryRepo"
        private const val AUTO_FINISH_MS = 5 * 60 * 1000L
        private const val OBD_STALE_MS = 2_000L
        private const val GPS_FRESH_MS = 3_000L
        private const val COHERENCE_MS = 400L
        /** Let the polling loop settle after a trip starts before the first misfire read. */
        private const val MISFIRE_SETTLE_MS = 10_000L
        private const val MISFIRE_INTERVAL_MS = 5 * 60 * 1000L
        /** After a transient failure, retry this soon (at most [MISFIRE_QUICK_RETRIES] times). */
        private const val MISFIRE_QUICK_RETRY_MS = 30_000L
        private const val MISFIRE_QUICK_RETRIES = 3
        private const val MISFIRE_MIN_RPM = 300f
        /** Let the polling loop settle before the first quiet ECU status read. */
        private const val ECU_STATUS_SETTLE_MS = 10_000L
        private const val ECU_STATUS_RETRY_MS = 30_000L
        /** 0101 readiness re-read so monitors have time to complete during a long drive. */
        private const val ECU_STATUS_READINESS_INTERVAL_MS = 15 * 60 * 1000L
        private const val DAILY_MODE06_CHECK_MS = 30_000L
        /** A trip can begin before the first GPS fix; the weather lookup gives up after this. */
        private const val WEATHER_FIX_WAIT_MS = 90_000L
        /** Let startup settle before the first background coach-learning pass over the trip files. */
        private const val COACH_LEARN_DELAY_MS = 15_000L

        @Volatile
        private var INSTANCE: TelemetryRepository? = null

        fun getInstance(context: Context): TelemetryRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: TelemetryRepository(context.applicationContext).also { INSTANCE = it }
            }
        }

        /** The live instance, or null when the process has not created one. */
        fun peekInstance(): TelemetryRepository? = INSTANCE
    }
}
