package com.example.zoomies.data.obd

/**
 * Classification of a raw ELM327 reply. Used to decide whether a PID is unsupported,
 * whether the vehicle bus is silent (ignition off), or whether the Bluetooth link is dead.
 */
enum class ElmReplyKind {
    /** Reply carried data or an "OK" acknowledgement. */
    DATA,
    /** ECU answered but has no data for this request ("NO DATA"). */
    NO_DATA,
    /** ECU sent a UDS/OBD negative response (7F xx NRC). */
    NEGATIVE,
    /** Adapter rejected the command ("?"). */
    UNKNOWN_COMMAND,
    /** Adapter aborted the command because new input arrived ("STOPPED"). Never the PID's fault. */
    STOPPED,
    /** Adapter could not talk to the vehicle bus (ignition off / wrong protocol). */
    BUS_UNAVAILABLE,
    /** Bus-level error (CAN ERROR, BUFFER FULL, BUS ERROR, DATA ERROR, ...). */
    BUS_ERROR,
    /** Nothing (or no prompt) came back before the timeout. */
    TIMEOUT,
    /** The transport itself is down (socket closed, GATT gone). */
    LINK_DOWN
}

object Elm327Protocol {

    const val SPP_UUID = "00001101-0000-1000-8000-00805F9B34FB"

    /**
     * Sentinel returned by transports when the underlying link is gone.
     * Deliberately not something an ELM327 can ever print.
     */
    const val LINK_DOWN = "!LINK_DOWN\r\n>"

    fun cleanResponse(raw: String): String {
        return raw
            .replace("\r", "")
            .replace("\n", "")
            .replace(">", "")
            .replace("SEARCHING...", "")
            .replace("BUS INIT: ...", "")
            .replace("BUS INIT: OK", "")
            .replace("STOPPED", "")
            .trim()
    }

    /** Classifies a raw reply returned by an [Elm327Transport]. */
    fun classify(raw: String): ElmReplyKind {
        if (raw.contains("!LINK_DOWN")) return ElmReplyKind.LINK_DOWN
        val upper = raw.uppercase()
        val compact = upper.replace("\r", "").replace("\n", "").replace(" ", "")
            .replace(">", "").replace("SEARCHING...", "")
        if (compact.isBlank()) return ElmReplyKind.TIMEOUT
        return when {
            compact.contains("STOPPED") -> ElmReplyKind.STOPPED
            compact.contains("UNABLETOCONNECT") -> ElmReplyKind.BUS_UNAVAILABLE
            compact.contains("ERROR") || compact.contains("BUFFERFULL") ||
                compact.contains("BUSBUSY") || compact.contains("LVRESET") -> ElmReplyKind.BUS_ERROR
            compact.contains("NODATA") -> ElmReplyKind.NO_DATA
            compact == "?" || compact.endsWith("?") -> ElmReplyKind.UNKNOWN_COMMAND
            isNegativeResponse(compact) -> ElmReplyKind.NEGATIVE
            else -> ElmReplyKind.DATA
        }
    }

    /** A negative response looks like 7F <service> <NRC>, e.g. "7F2231". */
    private fun isNegativeResponse(compact: String): Boolean {
        val idx = compact.indexOf("7F")
        if (idx < 0) return false
        // Only treat it as negative when 7F starts the payload (optionally after a CAN header like 7E8 03).
        val prefix = compact.substring(0, idx)
        return prefix.isEmpty() || prefix.matches(Regex("7E[89A-F]0[0-9A-F]")) || prefix.matches(Regex("7E[89A-F]"))
    }

    /**
     * Negative response codes that mean "this request will never work on this ECU":
     * 0x11 serviceNotSupported, 0x12 subFunctionNotSupported, 0x31 requestOutOfRange.
     */
    fun isPermanentNegativeResponse(raw: String): Boolean {
        val compact = cleanResponse(raw).replace(" ", "").uppercase()
        val idx = compact.indexOf("7F")
        if (idx < 0 || idx + 6 > compact.length) return false
        val nrc = compact.substring(idx + 4, idx + 6)
        return nrc == "11" || nrc == "12" || nrc == "31"
    }

    /**
     * Parses OBD responses for both standard Mode 01 (prefix 41xx) and
     * enhanced Mode 22 UDS PIDs (prefix 62xxxx, e.g. 6203EC for Mazda Knock Retard).
     * Example input: "41 0D 3C" -> listOf(0x3C); "62 03 EC FF 02" -> listOf(0xFF, 0x02)
     */
    fun parsePidResponse(response: String, expectedPidHex: String): List<Int>? {
        val clean = cleanResponse(response).replace(" ", "")
        val expectedPrefix = if (expectedPidHex.startsWith("22")) {
            "62${expectedPidHex.removePrefix("22").uppercase()}"
        } else {
            "41${expectedPidHex.takeLast(2).uppercase()}"
        }

        val index = clean.indexOf(expectedPrefix)
        if (index == -1) return null

        val payload = clean.substring(index + expectedPrefix.length)
        if (payload.length < 2) return null

        val bytes = mutableListOf<Int>()
        var i = 0
        while (i + 1 < payload.length) {
            val byteStr = payload.substring(i, i + 2)
            val byteVal = byteStr.toIntOrNull(16) ?: break
            bytes.add(byteVal)
            i += 2
        }
        return if (bytes.isNotEmpty()) bytes else null
    }

    /**
     * Backward-compatible alias for Mode 01 PID parsing.
     */
    fun parseMode01Response(response: String, expectedPidHex: String): List<Int>? {
        return parsePidResponse(response, expectedPidHex)
    }

    /**
     * Parses a "PIDs supported" bitmap reply (0100 / 0120 / 0140 ...).
     * Returns the set of supported Mode 01 PID numbers (e.g. 0x0C for RPM).
     */
    fun parseSupportedPids(response: String, basePidHex: String): Set<Int> {
        val bytes = parsePidResponse(response, "01$basePidHex") ?: return emptySet()
        if (bytes.size < 4) return emptySet()
        val base = basePidHex.toInt(16)
        val result = mutableSetOf<Int>()
        for (byteIdx in 0 until 4) {
            for (bit in 0 until 8) {
                if ((bytes[byteIdx] shr (7 - bit)) and 1 == 1) {
                    result.add(base + byteIdx * 8 + bit + 1)
                }
            }
        }
        return result
    }

    /**
     * Joins an ISO 15765 multi-frame reply ("014\r0: 49 02 01 4A\r1: 4D 31 ...") into one
     * continuous hex string, dropping the byte-count line and the "N:" frame indices.
     * Single-frame replies pass through with whitespace removed.
     */
    fun joinMultiFrame(raw: String): String {
        return raw.uppercase()
            .split('\r', '\n')
            .map { it.replace(" ", "").replace(">", "").trim() }
            .filter { it.isNotEmpty() && it != "SEARCHING..." && !it.matches(Regex("^[0-9A-F]{3}$")) }
            .joinToString("") { line -> line.replace(Regex("^[0-9A-F]:"), "") }
    }

    /**
     * Parses Mode 03 / 07 / 0A DTC replies, for both legacy (K-line / J1850) and
     * ISO 15765-4 CAN formatting.
     *
     * - CAN single frame, headers off:  "43 02 01 33 04 20"  (first byte = DTC count)
     * - CAN multi-frame, headers off:   "00A\r0: 43 04 01 71 04 20\r1: 01 33 03 00 ..."
     * - Legacy:                          "43 01 71 04 20 00 00" (three 2-byte slots per line)
     * - Several ECUs answering:          one "43 ..." line per ECU
     */
    fun parseDtcResponse(response: String): List<String> {
        val lines = response.uppercase()
            .split('\r', '\n')
            .map { it.replace(" ", "").replace(">", "").trim() }
            .filter { it.isNotEmpty() && it != "SEARCHING..." && !it.contains("NODATA") }
        if (lines.isEmpty()) return emptyList()

        // Group lines into messages. Multi-frame CAN messages use "0:", "1:", ... prefixes,
        // optionally preceded by a 3-hex-digit byte count line (e.g. "00A").
        val messages = mutableListOf<String>()
        val multiFrame = StringBuilder()
        var multiFrameLength: Int? = null
        for (line in lines) {
            val frameMatch = Regex("^([0-9A-F]):(.*)$").find(line)
            when {
                line.matches(Regex("^[0-9A-F]{3}$")) -> {
                    if (multiFrame.isNotEmpty()) messages.add(multiFrame.toString())
                    multiFrame.clear()
                    multiFrameLength = line.toInt(16)
                }
                frameMatch != null -> multiFrame.append(frameMatch.groupValues[2])
                else -> {
                    if (multiFrame.isNotEmpty()) {
                        messages.add(multiFrame.toString()); multiFrame.clear()
                    }
                    messages.add(line)
                }
            }
        }
        if (multiFrame.isNotEmpty()) {
            val len = multiFrameLength
            val msg = multiFrame.toString()
            messages.add(if (len != null && len * 2 <= msg.length) msg.substring(0, len * 2) else msg)
        }

        val codes = mutableListOf<String>()
        for (msg in messages) {
            if (msg.length < 2) continue
            val sid = msg.substring(0, 2)
            if (sid != "43" && sid != "47" && sid != "4A") continue
            val dataBytes = msg.substring(2).chunked(2).mapNotNull { if (it.length == 2) it.toIntOrNull(16) else null }
            if (dataBytes.isEmpty()) continue

            // CAN format carries a leading DTC count byte: total = 1 + 2*count.
            // On CAN, responses are often padded with 0x00 to 6 or 7 data bytes.
            val first = dataBytes[0]
            val isCanFormat = when {
                dataBytes.size % 2 == 1 && first * 2 == dataBytes.size - 1 -> true
                first in 1..16 && first * 2 <= dataBytes.size - 1 -> {
                    val rem = dataBytes.drop(1)
                    val pairs = (0 until rem.size - 1 step 2).map { rem[it] to rem[it + 1] }
                    val used = pairs.take(first)
                    val trailing = pairs.drop(first)
                    used.all { (b1, b2) -> b1 != 0 || b2 != 0 } &&
                        trailing.all { (b1, b2) -> b1 == 0 && b2 == 0 }
                }
                else -> false
            }
            val pairs = if (isCanFormat) dataBytes.drop(1) else dataBytes

            var i = 0
            while (i + 1 < pairs.size) {
                val byte1 = pairs[i]
                val byte2 = pairs[i + 1]
                i += 2
                if (byte1 == 0 && byte2 == 0) continue // empty slot
                codes.add(decodeDtc(byte1, byte2))
            }
        }
        return codes.distinct()
    }

    fun decodeDtc(byte1: Int, byte2: Int): String {
        val prefix = when ((byte1 and 0xC0) shr 6) {
            0 -> "P"
            1 -> "C"
            2 -> "B"
            else -> "U"
        }
        val digit1 = (byte1 and 0x30) shr 4
        val digit2 = (byte1 and 0x0F)
        val digit3 = (byte2 and 0xF0) shr 4
        val digit4 = (byte2 and 0x0F)
        return "$prefix$digit1%X%X%X".format(digit2, digit3, digit4)
    }
}

interface Elm327Transport {
    val transportName: String
    val isConnected: Boolean

    /**
     * Blocking connect. Must be abortable from another thread by calling [disconnect],
     * which closes any socket or GATT connection that is still being established.
     */
    fun connect(): Boolean
    fun disconnect()

    /**
     * Sends one command and reads until the '>' prompt or [timeoutMs] of silence.
     * Returns [Elm327Protocol.LINK_DOWN] when the underlying link is gone and an empty
     * string on timeout.
     */
    fun sendAndReceive(command: String, timeoutMs: Long = 1200L): String
}
