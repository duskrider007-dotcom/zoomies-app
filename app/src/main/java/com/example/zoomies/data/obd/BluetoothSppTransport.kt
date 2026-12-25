package com.example.zoomies.data.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * RFCOMM/SPP transport for Bluetooth Classic ELM327 adapters (e.g. Veepeak OBDCheck).
 *
 * Design rules:
 * - The `lock` guards reference assignment only; it is never held during blocking I/O.
 * - [connect] can be aborted from another thread by [disconnect]: the socket that is
 *   currently inside `BluetoothSocket.connect()` is published in [pendingSocket] and closed,
 *   which makes the blocking call throw immediately.
 * - Every command first drains stale bytes, so a reply that arrived after a previous
 *   timeout can never be mistaken for the answer to the next command.
 * - Reads use an idle timeout (reset on each chunk) plus a hard deadline, so a stream of
 *   "SEARCHING..." bytes cannot stall the caller forever.
 * - A reader thread does blocking reads into a queue, so waiting for a reply sleeps until
 *   bytes arrive instead of polling the socket every few milliseconds (battery).
 *
 * Callers must serialize [sendAndReceive]; [ObdConnectionManager] does this with a mutex.
 */
class BluetoothSppTransport(
    val deviceAddress: String,
    private val bluetoothAdapter: BluetoothAdapter?
) : Elm327Transport {

    override val transportName: String = "Bluetooth Classic (SPP)"

    /**
     * Try only the socket type that last worked for this adapter (one radio page instead of
     * three). Set by the connection manager for background retries when the adapter is away.
     */
    @Volatile var quickConnect: Boolean = false

    /** Replaced on every connect, so a reader left over from an old socket can't touch the new link. */
    @Volatile private var incoming = LinkedBlockingQueue<ByteArray>()
    @Volatile private var readerThread: Thread? = null

    private val lock = Any()

    private var socket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null

    @Volatile private var pendingSocket: BluetoothSocket? = null
    @Volatile private var aborted = false
    @Volatile private var linkDown = true

    override val isConnected: Boolean
        get() = synchronized(lock) { socket?.isConnected == true && !linkDown }

    @SuppressLint("MissingPermission")
    override fun connect(): Boolean {
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) return false
        aborted = false
        closeStreams()

        val device: BluetoothDevice = try {
            bluetoothAdapter.getRemoteDevice(deviceAddress)
        } catch (e: Exception) {
            Log.w(TAG, "Invalid device address $deviceAddress", e)
            return false
        }

        // Discovery severely slows down or breaks RFCOMM connects.
        try { bluetoothAdapter.cancelDiscovery() } catch (_: Exception) {}

        val uuid = UUID.fromString(Elm327Protocol.SPP_UUID)
        val strategies: List<Pair<String, () -> BluetoothSocket?>> = listOf(
            "insecure SDP" to { device.createInsecureRfcommSocketToServiceRecord(uuid) },
            "secure SDP" to { device.createRfcommSocketToServiceRecord(uuid) },
            "channel 1 (reflection)" to {
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 1) as? BluetoothSocket
            }
        )

        val preferred = preferredStrategy[deviceAddress]
        val ordered = strategies.sortedByDescending { it.first == preferred }

        for ((name, factory) in ordered) {
            if (aborted) return false
            var candidate: BluetoothSocket? = null
            try {
                candidate = factory() ?: continue
                pendingSocket = candidate
                candidate.connect()
                pendingSocket = null
                if (aborted) {
                    safeClose(candidate)
                    return false
                }
                if (candidate.isConnected) {
                    val ins = candidate.inputStream
                    val outs = candidate.outputStream
                    synchronized(lock) {
                        socket = candidate
                        inputStream = ins
                        outputStream = outs
                        linkDown = false
                    }
                    preferredStrategy[deviceAddress] = name
                    startReader(ins)
                    Log.d(TAG, "RFCOMM connected via $name")
                    return true
                }
                safeClose(candidate)
            } catch (e: Exception) {
                pendingSocket = null
                safeClose(candidate)
                Log.d(TAG, "RFCOMM strategy '$name' failed: ${e.message}")
                if (aborted) return false
                if (name == preferred) {
                    preferredStrategy.remove(deviceAddress)
                }
                // Give the Bluetooth stack a moment to release the failed channel.
                try { Thread.sleep(300) } catch (_: InterruptedException) { return false }
            }
        }
        return false
    }

    override fun disconnect() {
        aborted = true
        // Abort a connect() that is still blocking.
        pendingSocket?.let { safeClose(it) }
        pendingSocket = null
        closeStreams()
    }

    private fun closeStreams() {
        val (sock, ins, outs) = synchronized(lock) {
            val s = socket; val i = inputStream; val o = outputStream
            socket = null; inputStream = null; outputStream = null
            linkDown = true
            Triple(s, i, o)
        }
        // No interrupt(): a blocking BluetoothSocket read is not interruptible, so the flag
        // would stay set and an InterruptedException could escape the reader thread later.
        // Closing the streams/socket below is what unblocks and ends the reader.
        readerThread = null
        if (sock == null) return
        try { outs?.close() } catch (_: Exception) {}
        try { ins?.close() } catch (_: Exception) {}
        safeClose(sock)
        // Let the Bluetooth stack release the RFCOMM channel before any reconnect.
        try { Thread.sleep(200) } catch (_: InterruptedException) {}
    }

    private fun startReader(ins: InputStream) {
        val queue = LinkedBlockingQueue<ByteArray>()
        incoming = queue
        readerThread = Thread({
            pumpReader(ins, queue, EOF) {
                synchronized(lock) { if (incoming === queue) linkDown = true }
            }
        }, "SppReader").apply { isDaemon = true; start() }
    }

    private fun safeClose(s: BluetoothSocket?) {
        try { s?.close() } catch (_: Exception) {}
    }

    override fun sendAndReceive(command: String, timeoutMs: Long): String {
        val out = synchronized(lock) {
            if (linkDown) return Elm327Protocol.LINK_DOWN
            outputStream
        } ?: return Elm327Protocol.LINK_DOWN

        val incoming = this.incoming
        return try {
            // 1. Drop any late bytes from a previous (timed-out) command.
            var drained = 0
            while (true) {
                val chunk = incoming.poll() ?: break
                if (chunk === EOF) return Elm327Protocol.LINK_DOWN
                drained += chunk.size
            }
            if (drained > 0) Log.d(TAG, "Drained $drained stale bytes before '$command'")

            // 2. Write the command.
            val fullCmd = if (command.endsWith("\r")) command else "$command\r"
            out.write(fullCmd.toByteArray(Charsets.US_ASCII))
            out.flush()

            // 3. Sleep until bytes arrive; stop at the prompt, idle timeout, or hard deadline.
            val sb = StringBuilder()
            val start = System.currentTimeMillis()
            val hardDeadline = start + timeoutMs * 4
            var lastDataTime = start
            while (true) {
                val now = System.currentTimeMillis()
                val wait = minOf(timeoutMs - (now - lastDataTime), hardDeadline - now)
                if (wait <= 0) break
                val chunk = incoming.poll(wait, TimeUnit.MILLISECONDS) ?: break
                if (chunk === EOF) return Elm327Protocol.LINK_DOWN
                val text = String(chunk, Charsets.US_ASCII)
                sb.append(text)
                lastDataTime = System.currentTimeMillis()
                if (text.contains('>')) return sb.toString()
            }
            // Timed out without a prompt: return nothing, so callers classify it as a timeout
            // rather than parsing a truncated frame.
            if (sb.contains('>')) sb.toString() else ""
        } catch (e: IOException) {
            Log.w(TAG, "RFCOMM I/O failure on '$command': ${e.message}")
            synchronized(lock) { linkDown = true }
            Elm327Protocol.LINK_DOWN
        } catch (e: InterruptedException) {
            ""
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected transport error on '$command'", e)
            ""
        }
    }

    companion object {
        private const val TAG = "BluetoothSppTransport"
        private val EOF = ByteArray(0)
        /** Socket type that last connected, per adapter address (for quick reconnects). */
        private val preferredStrategy = ConcurrentHashMap<String, String>()
    }
}

/**
 * Body of the SPP reader thread, kept as a top-level function so it can be unit-tested without
 * Android Bluetooth classes.
 *
 * Nothing may escape this function: an uncaught exception on a raw [Thread] kills the whole
 * process on Android. The queue is an unbounded [LinkedBlockingQueue], so [offer] never blocks
 * and never throws [InterruptedException] (unlike `put`). [onStopped] runs exactly once when
 * the read loop ends, and [eof] is always appended so a waiting [sendAndReceive] wakes up.
 */
internal fun pumpReader(
    ins: InputStream,
    queue: LinkedBlockingQueue<ByteArray>,
    eof: ByteArray,
    onStopped: () -> Unit
) {
    try {
        val buf = ByteArray(512)
        while (true) {
            val n = try {
                ins.read(buf) // blocks until data, EOF or close
            } catch (_: IOException) {
                break // socket closed / link dropped
            } catch (_: InterruptedException) {
                break // leftover interrupt flag; stop cleanly instead of crashing
            }
            if (n < 0) break
            if (n > 0) queue.offer(buf.copyOf(n))
        }
    } catch (t: Throwable) {
        Log.w("BluetoothSppTransport", "SPP reader stopped unexpectedly", t)
    } finally {
        try {
            onStopped()
        } catch (t: Throwable) {
            Log.w("BluetoothSppTransport", "SPP reader cleanup failed", t)
        }
        queue.offer(eof)
    }
}
