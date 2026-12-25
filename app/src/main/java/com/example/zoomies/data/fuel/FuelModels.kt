package com.example.zoomies.data.fuel

import java.util.UUID

/**
 * Fuel the car ran on, recorded per fill-up and carried across trips.
 *
 * The car is a 2012 Mazda 3 GS-Sky: the owner's manual specifies regular 87 AKI, but the owner
 * may deliberately run higher octane (the knock-retard PID then tends to show less retard under
 * load). Grades are therefore stored as AKI octane, and [OTHER] keeps whatever number the user
 * typed instead of pretending it is one of the named grades.
 *
 * "Zero-not-fake": an unknown number is stored as null on the fill-up, never as 0.
 */
enum class FuelGrade(val label: String, val octane: Int?) {
    REGULAR_87("Regular 87", 87),
    MIDGRADE_89("Mid-grade 89", 89),
    PREMIUM_91("Premium 91", 91),
    PREMIUM_93("Premium 93", 93),
    PREMIUM_94("Premium 94", 94),

    /** Custom octane: the real number lives on the fill-up / trip-fuel record. */
    OTHER("Other", null);

    /** Human label including the entered octane for [OTHER], e.g. "Other (95 AKI)". */
    fun displayName(octane: Int?): String =
        if (this == OTHER) octane?.let { "Other ($it AKI)" } ?: "Other" else label

    companion object {
        /** The named grade for an octane, or [OTHER] when it is not one of the presets. */
        fun fromOctane(octane: Int): FuelGrade = entries.firstOrNull { it.octane == octane } ?: OTHER

        /**
         * Resolves a stored grade name. Falls back to the octane when the name is unknown (a
         * future grade) and finally to [OTHER]; never guesses a named grade from nothing.
         */
        fun resolve(storedName: String?, octane: Int?): FuelGrade {
            entries.firstOrNull { it.name == storedName }?.let { return it }
            return octane?.let { fromOctane(it) } ?: OTHER
        }
    }
}

/** Station brands offered as chips. "Other" opens a free-text field (see [FuelBrands]). */
object FuelBrands {
    const val OTHER = "Other"

    val ALL: List<String> = listOf(
        "Shell",
        "Petro-Canada",
        "Esso",
        "Chevron",
        "Costco",
        "Co-op",
        "Husky",
        "Mobil",
        "7-Eleven",
        OTHER
    )
}

/** How a trip got its fuel: assigned by the fill-up timeline, or set by the user. */
enum class FuelSource { AUTO, MANUAL }

/**
 * One visit to the pump. Prices are Canadian dollars per litre; [litres] is what the pump put in.
 *
 * [filledToFull] matters: only full-to-full pairs can be compared tank-to-tank with the
 * app-measured consumption (see [FuelMath.tankToTank]).
 */
data class FuelFillUp(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long,
    val grade: FuelGrade,
    /** AKI number: the grade's number, or the user's entry for [FuelGrade.OTHER]. */
    val octane: Int,
    val brand: String? = null,
    val pricePerLitre: Double? = null,
    val litres: Double? = null,
    val filledToFull: Boolean = true,
    val note: String? = null
) {
    /** Pump total for this fill-up; null when either side is unknown. */
    val totalCostCad: Double?
        get() {
            val price = pricePerLitre ?: return null
            val amount = litres ?: return null
            return price * amount
        }

    val gradeLabel: String get() = grade.displayName(octane)
}

/**
 * The fuel a trip is deemed to have run on.
 *
 * A [FuelSource.AUTO] record is a copy of the fill-up that was in the tank at the trip's start
 * (or the value carried over from the previous fill-up). A [FuelSource.MANUAL] record was chosen
 * or typed by the user for that one trip and survives any later re-assignment.
 *
 * The grade/brand/price are copied, not referenced, so editing or deleting the originating
 * fill-up never silently rewrites a manual override.
 */
data class TripFuel(
    val tripId: String,
    /** The fill-up this came from; null for a manually typed grade. */
    val fillUpId: String? = null,
    val grade: FuelGrade,
    val octane: Int,
    val brand: String? = null,
    val pricePerLitre: Double? = null,
    val source: FuelSource,
    val updatedAtMs: Long
) {
    val gradeLabel: String get() = grade.displayName(octane)
}

/**
 * Minimal trip projection the assignment rules need: where the trip started and, crucially,
 * when (or whether) it ended.
 *
 * A fill-up logged *during* a drive applies to that drive (the very common "fill up, drive off,
 * log it at the next red light" case), so the rules need the trip's end as well as its start.
 * [inProgress] marks the trip currently being recorded, whose end is not final yet.
 */
data class FuelTripStart(
    val id: String,
    val startTimeMs: Long,
    /** The trip's end time; null while it is still recording or when it is unknown. */
    val endTimeMs: Long? = null,
    /** True for the trip the recorder is still writing. */
    val inProgress: Boolean = false
)

/** Everything persisted in `files/fuel/fuel_log.json`. */
data class FuelLogData(
    val fillUps: List<FuelFillUp> = emptyList(),
    val tripFuel: Map<String, TripFuel> = emptyMap()
)
