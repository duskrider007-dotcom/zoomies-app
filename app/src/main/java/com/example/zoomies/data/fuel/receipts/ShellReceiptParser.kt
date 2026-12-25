package com.example.zoomies.data.fuel.receipts

import org.json.JSONArray
import org.json.JSONObject
import java.util.GregorianCalendar
import java.util.TimeZone

/** The web app did not return a feed Zoomies can use; [message] is safe to show the owner. */
class ShellFeedException(message: String) : Exception(message)

/**
 * Parses the JSON feed and the fuel slice of one Shell receipt.
 *
 * Pure (no Android types) so the whole format is unit-tested against sanitized fixtures. The
 * Apps Script deliberately returns a cut of the email rather than fields, because the pump's
 * layout drifts; every number is therefore extracted here, once, with explicit fallbacks.
 *
 * "Zero-not-fake": a missing price or station stays null. [ShellParseResult.NotFuel] is reserved
 * for what the pump itself says: under half a litre or a zero total (a cancelled authorisation).
 */
object ShellReceiptParser {

    private const val FEED_VERSION = 1
    private const val NOT_RECEIPTS_MESSAGE =
        "The link didn't return receipts. Check the web app is deployed with access \"Anyone\"."
    private const val KEY_REJECTED_MESSAGE =
        "The link's key was rejected. Run showZoomiesLink and paste the new link."
    private const val VERSION_MESSAGE = "The script is a different version; update the script or Zoomies."

    private val LITRES_RE = Regex("""LITRES\s+(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)
    private val PRICE_RE = Regex("""PRICE/L\s+\$?\s*(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)
    private val TOTAL_RE = Regex("""TOTAL FUEL\s+\$?\s*(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)
    private val PUMP_RE = Regex("""PUMP\s+No""", RegexOption.IGNORE_CASE)
    private val WELCOME_RE = Regex("""WELCOME""", RegexOption.IGNORE_CASE)
    private val SHELL_CANADA_RE = Regex("""^\s*Shell\s+Canada\s+""", RegexOption.IGNORE_CASE)
    private val PHONE_RE = Regex("""\(?\d{3}\)?[\s-]*\d{3}[\s-]*\d{4}\s*$""")
    private val TIME_RE = Regex(
        """^\s*(\d{1,2})/(\d{1,2})/(\d{4})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?(?:\s*([AaPp][Mm]))?\s*$"""
    )

    /** Splits the web app's JSON into receipts. Throws [ShellFeedException] with owner-readable text. */
    fun parseFeed(json: String): ShellFeed {
        val root = try {
            JSONObject(json)
        } catch (_: Exception) {
            throw ShellFeedException(NOT_RECEIPTS_MESSAGE)
        }

        if (!root.optBoolean("ok", false)) {
            val error = root.optString("error", "")
            if (error == "unauthorized") throw ShellFeedException(KEY_REJECTED_MESSAGE)
            throw ShellFeedException(error.ifBlank { NOT_RECEIPTS_MESSAGE })
        }
        if (root.optInt("version", -1) != FEED_VERSION) throw ShellFeedException(VERSION_MESSAGE)

        val receipts = mutableListOf<RawShellReceipt>()
        val array = root.optJSONArray("receipts") ?: JSONArray()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id", "")
            if (id.isBlank()) continue
            val times = mutableListOf<String>()
            val timesArray = obj.optJSONArray("times") ?: JSONArray()
            for (j in 0 until timesArray.length()) {
                timesArray.optString(j, "").takeIf { it.isNotBlank() }?.let { times += it }
            }
            receipts += RawShellReceipt(
                id = id,
                emailMs = obj.optLong("emailMs", 0L),
                text = if (!obj.has("text") || obj.isNull("text")) {
                    null
                } else {
                    obj.optString("text", "").ifBlank { null }
                },
                times = times
            )
        }
        return ShellFeed(receipts, root.optBoolean("truncated", false))
    }

    /** Parses one receipt's fuel slice. */
    fun parse(raw: RawShellReceipt): ShellParseResult {
        val text = raw.text?.replace(Regex("""\s+"""), " ")?.trim().orEmpty()
        if (text.isEmpty()) return ShellParseResult.Unreadable("no receipt text")

        val litresText = LITRES_RE.find(text)?.groupValues?.get(1)
            ?: return ShellParseResult.Unreadable("no LITRES amount")
        val litres = litresText.toDoubleOrNullLocale()
            ?: return ShellParseResult.Unreadable("bad LITRES amount \"$litresText\"")

        val priceText = PRICE_RE.find(text)?.groupValues?.get(1)
        val totalText = TOTAL_RE.find(text)?.groupValues?.get(1)
        val totalFuel = totalText?.toDoubleOrNullLocale()
        var pricePerLitre = priceText?.toDoubleOrNullLocale()
        // A pump that printed only the total still tells us the price.
        if (pricePerLitre == null && totalFuel != null && litres > 0.0) {
            pricePerLitre = roundTo3(totalFuel / litres)
        }

        if (litres < 0.5 || totalFuel == 0.0) return ShellParseResult.NotFuel

        val pumpMatch = PUMP_RE.find(text)
            ?: return ShellParseResult.Unreadable("no PUMP No. marker")
        val beforePump = text.substring(0, pumpMatch.range.first).trimEnd()
        val tokens = beforePump.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return ShellParseResult.Unreadable("no grade before PUMP No")

        var gradeText: String? = null
        for (k in 1..minOf(3, tokens.size)) {
            val candidate = tokens.takeLast(k).joinToString(" ")
            if (ShellGrades.resolve(candidate) != null || ShellGrades.isDiesel(candidate)) {
                gradeText = candidate
                break
            }
        }
        val resolvedGrade = gradeText ?: tokens.last()

        val station = stationOf(text, beforePump, resolvedGrade)

        return ShellParseResult.Parsed(
            ShellReceipt(
                messageId = raw.id,
                emailMs = raw.emailMs,
                pumpTimeMs = resolvePumpTimeMs(raw.times, raw.emailMs),
                gradeText = resolvedGrade,
                litres = litres,
                pricePerLitre = pricePerLitre,
                totalFuel = totalFuel,
                station = station
            )
        )
    }

    /**
     * Resolves the pump's station-local wall clock into a UTC epoch.
     *
     * Receipts carry the pump's wall-clock time, while the email arrives ~6-9 minutes later.
     * The station can be in any hour offset (BC alone has Pacific and Mountain pumps), so each
     * printed time is tried against every whole-hour offset and the candidate that lands just
     * before the email wins. The first printed time with any plausible candidate is used; with
     * none, the email time is the best available answer.
     */
    fun resolvePumpTimeMs(times: List<String>, emailMs: Long): Long {
        for (time in times) {
            val match = TIME_RE.matchEntire(time) ?: continue
            val month = match.groupValues[1].toIntOrNull() ?: continue
            val day = match.groupValues[2].toIntOrNull() ?: continue
            val year = match.groupValues[3].toIntOrNull() ?: continue
            val rawHour = match.groupValues[4].toIntOrNull() ?: continue
            val minute = match.groupValues[5].toIntOrNull() ?: continue
            val second = match.groupValues[6].ifBlank { "0" }.toIntOrNull() ?: continue
            val amPm = match.groupValues[7].uppercase()

            val hour = if (amPm.isEmpty()) {
                rawHour
            } else {
                val twelveHour = rawHour % 12
                if (amPm == "PM") twelveHour + 12 else twelveHour
            }
            if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) {
                continue
            }

            val base = try {
                utcMillis(year, month, day, hour, minute, second)
            } catch (_: Exception) {
                // The pump printed something that is not a real date (e.g. 31 February).
                continue
            }
            var best: Long? = null
            var bestGap = Long.MAX_VALUE
            for (offsetHours in -12..14) {
                val candidate = base - offsetHours * 3_600_000L
                // The email must not predate the pump by more than 5 minutes, nor follow it by
                // more than six hours (a receipt forwarded days later is not a valid timestamp).
                val gap = emailMs - candidate
                if (gap in -300_000L..21_600_000L && gap < bestGap) {
                    best = candidate
                    bestGap = gap
                }
            }
            if (best != null) return best
        }
        return emailMs
    }

    /** The text between WELCOME and the grade word, without the "Shell Canada" banner or phone. */
    private fun stationOf(text: String, beforePump: String, gradeText: String): String? {
        val welcome = WELCOME_RE.find(text) ?: return null
        val gradeStart = beforePump.length - gradeText.length
        if (gradeStart <= welcome.range.last) return null
        return text.substring(welcome.range.last + 1, gradeStart)
            .replace(SHELL_CANADA_RE, "")
            .replace(PHONE_RE, "")
            .trim()
            .ifBlank { null }
    }

    private fun roundTo3(value: Double): Double = Math.round(value * 1000.0) / 1000.0

    /** Accepts both "1.779" and "1,779" regardless of the phone's locale. */
    private fun String.toDoubleOrNullLocale(): Double? = replace(',', '.').toDoubleOrNull()

    private fun utcMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long {
        val calendar = GregorianCalendar(TimeZone.getTimeZone("UTC"))
        calendar.isLenient = false
        calendar.clear()
        calendar.set(year, month - 1, day, hour, minute, second)
        return calendar.timeInMillis
    }
}
