package com.example.zoomies.data.obd

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import com.example.zoomies.data.power.PowerPolicy

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    INITIALIZING_ELM327,
    CONNECTED,
    CONNECTED_NO_DATA, // Adapter answers, but the vehicle bus is silent (ignition off)
    ERROR
}

/** Why the last connection attempt failed, for plain-language messages in the UI. */
enum class ConnectionFailure(val title: String, val hint: String) {
    BLUETOOTH_OFF("Bluetooth is off", "Turn Bluetooth on and the app will connect automatically."),
    ADAPTER_UNREACHABLE("Adapter not responding", "Is the adapter plugged in with power on? If another OBD app (e.g. Car Scanner) is running, force stop or uninstall it so it does not compete for Bluetooth."),
    NOT_AN_OBD_ADAPTER("That device didn't answer like an OBD adapter", "Check you picked the adapter (e.g. \"OBDII\" or \"Veepeak\"), not headphones or the car stereo."),
    CAR_OFF("Adapter OK, but the car is off", "Turn the ignition on. Data starts flowing on its own."),
    LINK_LOST("Connection dropped", "Usually the engine was turned off, phone moved out of range, or another OBD app (e.g. Car Scanner) claimed the adapter.")
}

data class AdapterInfo(
    val transportName: String = "None",
    val protocol: String = "Unknown",
    val elmVersion: String = "Unknown",
    val voltage: String = "--.-V",
    val pingLatencyMs: Long = 0L
)

/**
 * Owns the single Bluetooth link to the ELM327 adapter.
 *
 * All connect / reconnect / disconnect decisions are made by one supervisor coroutine
 * ([superviseLink]). Nothing else opens or closes the transport, which removes the races
 * where a reconnect request tore down an in-progress handshake.
 *
 * Link-loss signals (ACL disconnect while connected, dead-link detection in
 * [executeRawCommand], Bluetooth turned off) are posted as events to that supervisor.
 * ACL events that happen while *we* are still connecting are ignored, because our own
 * socket attempts generate them.
 */
class ObdConnectionManager(
    private val context: Context,
    private val bluetoothAdapter: BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter(),
    private val transportFactory: (Context, String, Boolean, BluetoothAdapter?) -> Elm327Transport = { ctx, addr, isBle, adapter ->
        if (isBle) BleTransport(ctx, addr, adapter) else BluetoothSppTransport(addr, adapter)
    }
) {
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _adapterInfo = MutableStateFlow(AdapterInfo())
    val adapterInfo: StateFlow<AdapterInfo> = _adapterInfo.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _failure = MutableStateFlow<ConnectionFailure?>(null)
    val failure: StateFlow<ConnectionFailure?> = _failure.asStateFlow()

    /** Wall-clock time of the next automatic retry while backing off; null otherwise. */
    private val _nextRetryAtMs = MutableStateFlow<Long?>(null)
    val nextRetryAtMs: StateFlow<Long?> = _nextRetryAtMs.asStateFlow()

    val isConnected: Boolean
        get() = _connectionState.value == ConnectionState.CONNECTED || _connectionState.value == ConnectionState.CONNECTED_NO_DATA

    val isDataFlowing: Boolean
        get() = _connectionState.value == ConnectionState.CONNECTED

    @Volatile private var lastDataReceivedTimestamp: Long = 0L

    /**
     * Increments every time a link is established. Callers cache per-connection facts (e.g.
     * "this ECU has no misfire Mode 06 MIDs") and compare this to know when to check again.
     */
    @Volatile var sessionGeneration: Long = 0L
        private set

    /** Held for a whole polling cycle or a whole diagnostic scan, so they never interleave. */
    private val sessionMutex = Mutex()

    private sealed class LinkEvent {
        data class Lost(val reason: String) : LinkEvent()
        object Wake : LinkEvent()
    }
    private val linkEvents = Channel<LinkEvent>(Channel.UNLIMITED)

    private data class Target(val address: String, val isBle: Boolean)
    @Volatile private var target: Target? = null
    private var supervisorJob: Job? = null
    private val supervisorLock = Any()

    @Volatile private var session: Elm327Session? = null

    /**
     * Set after the car has been off for a while: the link was dropped on purpose so the
     * adapter can sleep. The supervisor then only looks in on the car every few minutes.
     */
    @Volatile private var parkedSleep = false

    var lastConnectedAddress: String? = null
        private set
    var lastConnectedIsBle: Boolean = false
        private set

    val currentCanHeader: String
        get() = session?.currentHeader ?: "7DF"

    private class DisconnectedTransport : Elm327Transport {
        override val transportName: String = "None"
        override val isConnected: Boolean = false
        override fun connect(): Boolean = false
        override fun disconnect() {}
        override fun sendAndReceive(command: String, timeoutMs: Long): String = Elm327Protocol.LINK_DOWN
    }

    @Volatile var activeTransport: Elm327Transport = DisconnectedTransport()
        private set

    // ------------------------------------------------------------------------------------
    // Bluetooth system broadcasts
    // ------------------------------------------------------------------------------------

    private var isReceiverRegistered = false

    private val aclReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                        BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF ->
                            linkEvents.trySend(LinkEvent.Lost("Bluetooth turned off"))
                        BluetoothAdapter.STATE_ON -> linkEvents.trySend(LinkEvent.Wake)
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED, BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    val addr = dev?.address ?: return
                    if (!addr.equals(target?.address, ignoreCase = true)) return

                    if (action == BluetoothDevice.ACTION_ACL_DISCONNECTED) {
                        // Only meaningful once the link is established. During CONNECTING the
                        // failed RFCOMM strategies produce these events themselves.
                        if (isConnected) {
                            Log.d(TAG, "ACL disconnected for OBD adapter $addr")
                            linkEvents.trySend(LinkEvent.Lost("Adapter link dropped (ignition off or out of range)"))
                        }
                    } else {
                        // Adapter came back into range / powered up: skip the rest of any backoff.
                        linkEvents.trySend(LinkEvent.Wake)
                    }
                }
            }
        }
    }

    init {
        registerAclReceiver()
    }

    private fun registerAclReceiver() {
        if (isReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            }
            context.registerReceiver(aclReceiver, filter)
            isReceiverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Could not register Bluetooth receiver", e)
        }
    }

    // ------------------------------------------------------------------------------------
    // Public connection control
    // ------------------------------------------------------------------------------------

    /**
     * Starts (or restarts) the supervised connection to [address]. Returns immediately;
     * observe [connectionState]. The supervisor keeps reconnecting with backoff until
     * [disconnect] is called.
     */
    fun connect(address: String, isBle: Boolean) {
        target = Target(address, isBle)
        lastConnectedAddress = address
        lastConnectedIsBle = isBle
        restartSupervisor()
    }

    /** Re-runs the connection to the current target immediately (e.g. user tapped "Reconnect"). */
    fun reconnect(): Boolean {
        if (target == null) return false
        parkedSleep = false
        restartSupervisor()
        return true
    }

    /** User-initiated disconnect: stops auto-reconnect and closes the link. */
    fun disconnect() {
        val job: Job?
        synchronized(supervisorLock) {
            target = null
            job = supervisorJob
            supervisorJob = null
        }
        job?.cancel()
        // Closing the transport also aborts a blocking RFCOMM connect().
        closeLink()
        _connectionState.value = ConnectionState.DISCONNECTED
        _errorMessage.value = null
        _failure.value = null
        _nextRetryAtMs.value = null
    }

    fun resetBluetoothStack(): String {
        try { bluetoothAdapter?.cancelDiscovery() } catch (_: Exception) {}
        return if (reconnect()) "Bluetooth link reset. Reconnecting..." else {
            closeLink()
            "Bluetooth link reset."
        }
    }

    private fun restartSupervisor() {
        synchronized(supervisorLock) {
            val previous = supervisorJob
            previous?.cancel()
            // Abort any blocking connect() in the previous supervisor right away.
            activeTransport.disconnect()
            supervisorJob = managerScope.launch {
                previous?.join()
                superviseLink()
            }
        }
    }

    private fun closeLink() {
        session = null
        val t = activeTransport
        activeTransport = DisconnectedTransport()
        try { t.disconnect() } catch (_: Exception) {}
        _adapterInfo.value = AdapterInfo()
    }

    private fun drainEvents() {
        while (linkEvents.tryReceive().isSuccess) { /* discard stale events */ }
    }

    private suspend fun superviseLink() {
        try {
            superviseLinkLoop()
        } finally {
            closeLink()
        }
    }

    /** The car has been off long enough: drop the link and only check on it occasionally. */
    fun sleepWhileParked(reason: String = "Car off for 10 min: disconnected so the adapter can sleep") {
        parkedSleep = true
        linkEvents.trySend(LinkEvent.Lost(reason))
    }

    /**
     * Something suggests the car may be about to be used (app opened, car Bluetooth
     * connected): skip any wait and try right away, staying connected even if the car is off.
     */
    fun wakeNow() {
        parkedSleep = false
        linkEvents.trySend(LinkEvent.Wake)
    }

    private suspend fun superviseLinkLoop() {
        var failedAttempts = 0
        var streakStart = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val t = target ?: return
            drainEvents()

            if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) {
                _connectionState.value = ConnectionState.DISCONNECTED
                _errorMessage.value = ConnectionFailure.BLUETOOTH_OFF.title
                _failure.value = ConnectionFailure.BLUETOOTH_OFF
                _nextRetryAtMs.value = null
                awaitWake(Long.MAX_VALUE)
                continue
            }

            _connectionState.value = ConnectionState.CONNECTING
            _errorMessage.value = null
            _nextRetryAtMs.value = null
            val transport = transportFactory(context, t.address, t.isBle, bluetoothAdapter)
            (transport as? BluetoothSppTransport)?.quickConnect = PowerPolicy.useQuickConnect(failedAttempts)
            activeTransport = transport

            val opened = try {
                runInterruptible(Dispatchers.IO) { transport.connect() }
            } catch (e: Exception) {
                transport.disconnect()
                throw e // cancellation
            }

            var sessionStart = 0L
            if (opened) {
                _connectionState.value = ConnectionState.INITIALIZING_ELM327
                val newSession = Elm327Session(transport)
                session = newSession
                val init = newSession.initialize()
                if (init.success && !init.vehicleResponding && parkedSleep) {
                    // Looking in on a parked car: still off, so leave again straight away.
                    Log.d(TAG, "Parked check: car still off")
                    closeLink()
                    _connectionState.value = ConnectionState.DISCONNECTED
                    _failure.value = ConnectionFailure.CAR_OFF
                    _errorMessage.value = ConnectionFailure.CAR_OFF.title
                    failedAttempts = 0
                    _nextRetryAtMs.value = System.currentTimeMillis() + PowerPolicy.PARKED_RECHECK_MS
                    awaitWake(PowerPolicy.PARKED_RECHECK_MS)
                    _nextRetryAtMs.value = null
                    continue
                }
                if (init.success) {
                    if (init.vehicleResponding) parkedSleep = false
                    _adapterInfo.value = AdapterInfo(
                        transportName = transport.transportName,
                        protocol = init.protocol,
                        elmVersion = init.elmVersion,
                        voltage = init.voltage,
                        pingLatencyMs = 0L
                    )
                    lastDataReceivedTimestamp = System.currentTimeMillis()
                    _connectionState.value = if (init.vehicleResponding) ConnectionState.CONNECTED else ConnectionState.CONNECTED_NO_DATA
                    _errorMessage.value = if (init.vehicleResponding) null else ConnectionFailure.CAR_OFF.title
                    _failure.value = if (init.vehicleResponding) null else ConnectionFailure.CAR_OFF
                    sessionStart = System.currentTimeMillis()
                    sessionGeneration++
                    Log.d(TAG, "Link up to ${t.address} (${init.elmVersion}, ${init.protocol}, vehicle=${init.vehicleResponding})")

                    val reason = awaitLinkLoss()
                    Log.w(TAG, "Link lost: $reason")
                    _errorMessage.value = reason
                    _failure.value = ConnectionFailure.LINK_LOST
                } else {
                    _errorMessage.value = init.error ?: "ELM327 initialization failed"
                    _failure.value = ConnectionFailure.NOT_AN_OBD_ADAPTER
                    Log.w(TAG, "ELM327 init failed: ${init.error}")
                }
            } else {
                _errorMessage.value = ConnectionFailure.ADAPTER_UNREACHABLE.title
                _failure.value = ConnectionFailure.ADAPTER_UNREACHABLE
            }

            closeLink()
            _connectionState.value = ConnectionState.DISCONNECTED

            if (parkedSleep) {
                // Deliberate parking disconnect: look in again in a few minutes.
                failedAttempts = 0
                _failure.value = ConnectionFailure.CAR_OFF
                _errorMessage.value = ConnectionFailure.CAR_OFF.title
                _nextRetryAtMs.value = System.currentTimeMillis() + PowerPolicy.PARKED_RECHECK_MS
                awaitWake(PowerPolicy.PARKED_RECHECK_MS)
                _nextRetryAtMs.value = null
                continue
            }

            // Backoff: quick retries (1-15 s), then 1 min, then 5 min once the adapter has been
            // away for 30 min. A session that stayed up for 30 s starts a new streak.
            val now = System.currentTimeMillis()
            failedAttempts = if (sessionStart > 0 && now - sessionStart > 30_000L) 1 else failedAttempts + 1
            if (failedAttempts == 1) streakStart = now
            val backoffMs = PowerPolicy.reconnectDelayMs(failedAttempts, now - streakStart)
            _nextRetryAtMs.value = System.currentTimeMillis() + backoffMs
            awaitWake(backoffMs)
            _nextRetryAtMs.value = null
        }
    }

    private suspend fun awaitLinkLoss(): String {
        while (true) {
            when (val ev = linkEvents.receive()) {
                is LinkEvent.Lost -> return ev.reason
                LinkEvent.Wake -> Unit
            }
        }
    }

    /** Waits for [timeoutMs] or until a Wake event (adapter reappeared / Bluetooth on). */
    private suspend fun awaitWake(timeoutMs: Long) {
        withTimeoutOrNull(timeoutMs) {
            while (true) {
                if (linkEvents.receive() == LinkEvent.Wake) return@withTimeoutOrNull
            }
        }
    }

    // ------------------------------------------------------------------------------------
    // Command execution
    // ------------------------------------------------------------------------------------

    fun onValidDataReceived() {
        lastDataReceivedTimestamp = System.currentTimeMillis()
        if (_connectionState.value == ConnectionState.CONNECTED_NO_DATA) {
            _connectionState.value = ConnectionState.CONNECTED
            _errorMessage.value = null
            _failure.value = null
        }
    }

    /**
     * Runs [block] with exclusive use of the adapter. The polling loop takes this for each
     * cycle, and diagnostics take it for a whole scan, so neither interleaves with the other.
     * Not reentrant: do not nest calls.
     */
    suspend fun <T> withExclusiveSession(block: suspend () -> T): T = sessionMutex.withLock {
        lastDataReceivedTimestamp = System.currentTimeMillis()
        try {
            block()
        } finally {
            lastDataReceivedTimestamp = System.currentTimeMillis()
        }
    }

    /** Sends one command; serialized with every other command on this link. */
    suspend fun executeRawCommand(cmd: String, timeoutMs: Long = Elm327Session.DEFAULT_TIMEOUT_MS): String {
        return execute(cmd, timeoutMs).raw
    }

    suspend fun execute(cmd: String, timeoutMs: Long = Elm327Session.DEFAULT_TIMEOUT_MS): ElmReply {
        val s = session ?: return ElmReply(Elm327Protocol.LINK_DOWN, ElmReplyKind.LINK_DOWN, 0L)
        val reply = s.execute(cmd, timeoutMs)

        val prev = _adapterInfo.value.pingLatencyMs
        val ema = if (prev == 0L) reply.latencyMs else (prev * 7 + reply.latencyMs) / 8
        _adapterInfo.value = _adapterInfo.value.copy(pingLatencyMs = ema)

        if (s.recordHealth(reply)) {
            linkEvents.trySend(LinkEvent.Lost(
                if (reply.kind == ElmReplyKind.LINK_DOWN) "Bluetooth connection to the adapter was lost."
                else "Adapter stopped responding (${s.linkFailureCount} failed commands)."
            ))
        }

        if ((reply.isData || reply.kind == ElmReplyKind.NO_DATA) && !cmd.startsWith("AT", ignoreCase = true)) {
            onValidDataReceived()
        }

        // Watchdog: link up but no vehicle data for 10s while not running an exclusive diagnostic scan.
        val isExclusive = sessionMutex.isLocked
        if (!isExclusive &&
            _connectionState.value == ConnectionState.CONNECTED &&
            System.currentTimeMillis() - lastDataReceivedTimestamp > 10000L
        ) {
            _connectionState.value = ConnectionState.CONNECTED_NO_DATA
            _failure.value = ConnectionFailure.CAR_OFF
        }
        return reply
    }

    /** Checks whether the vehicle bus answers again (used while in CONNECTED_NO_DATA). */
    suspend fun probeVehicle(): Boolean {
        val s = session ?: return false
        // Long timeout so an automatic protocol search can finish; goes through execute()
        // so a hung adapter is still detected by the link-health accounting.
        val reply = execute("0100", 8000L)
        val ok = reply.isData && reply.raw.replace(" ", "").contains("4100")
        if (ok && !s.headerConfigured) s.configureHeaderIfCan()
        return ok
    }

    suspend fun ensureHeader(header: String = "7E0") {
        val s = session ?: return
        if (s.currentHeader != header && isConnected) s.setHeader(header)
    }

    companion object {
        private const val TAG = "ObdConnectionManager"
    }
}
