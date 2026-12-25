package com.example.zoomies.data.fuel

/**
 * The pure decision rules that decide which fill-up a trip ran on.
 *
 * The user's mental model: "the fuel in the tank carries over to later trips until I fill up
 * again". Formally, a trip runs on the **latest fill-up at or before its fuel cutoff**, where
 * the cutoff depends on the trip's state:
 *
 * - **Finished trip: its end time.** This covers both halves of the rule: a fill-up at or before
 *   the start carried over, and a fill-up logged during the drive (the common "fill up, drive
 *   off, log it at the next red light" case, or at a short gas-station stop) applies to that
 *   drive. A fill-up after the trip ended does not — the trip keeps the fuel it ran on.
 * - **Trip still recording: everything logged so far** (its end is effectively "now").
 * - **Trip whose end is unknown: its start time** (the old start-only rule), so a missing end
 *   never makes us guess that a later fill-up was in the tank.
 *
 * A [FuelSource.MANUAL] per-trip choice always wins and is never overwritten by a re-assignment.
 * Editing or deleting a fill-up re-runs exactly these rules, so a changed timestamp re-lands on
 * the right trips and a deleted fill-up makes affected trips fall back to the previous one (or
 * lose their fuel when there is none).
 *
 * Pure Kotlin: no files, no clock, no Android. Unit-tested in FuelAssignmentTest.
 */
object FuelAssignment {

    /**
     * The latest fill-up at or before [tripStartMs], or null when the trip started before the
     * first recorded fill-up (the fuel genuinely is unknown then). Used when a trip starts,
     * when only fill-ups up to that moment can exist yet.
     */
    fun fillUpInTankAt(fillUps: List<FuelFillUp>, tripStartMs: Long): FuelFillUp? =
        fillUps.asSequence()
            .filter { it.timestampMs <= tripStartMs }
            .maxByOrNull { it.timestampMs }

    /**
     * The fill-up that applies to a trip, i.e. the latest one at or before the trip's fuel
     * cutoff. See the class doc for why the cutoff is the trip end (or "now" while recording).
     */
    fun fillUpForTrip(trip: FuelTripStart, fillUps: List<FuelFillUp>): FuelFillUp? {
        val cutoffMs = when {
            trip.inProgress -> Long.MAX_VALUE
            trip.endTimeMs != null -> trip.endTimeMs
            // Unknown end: do not assume a mid-trip fill-up was in the tank.
            else -> trip.startTimeMs
        }
        return fillUps.asSequence()
            .filter { it.timestampMs <= cutoffMs }
            .maxByOrNull { it.timestampMs }
    }

    /**
     * Assignment for a single trip, used when a trip starts.
     *
     * [existing] is kept when it is a manual override; any stale AUTO entry is recomputed from
     * the fill-ups known at the start.
     */
    fun assignAtTripStart(
        tripId: String,
        tripStartMs: Long,
        fillUps: List<FuelFillUp>,
        existing: TripFuel? = null,
        nowMs: Long = System.currentTimeMillis()
    ): TripFuel? {
        if (existing?.source == FuelSource.MANUAL) return existing
        val fill = fillUpInTankAt(fillUps, tripStartMs) ?: return null
        return fromFillUp(tripId, fill, nowMs)
    }

    /**
     * Recomputes every trip's assignment from scratch, preserving manual overrides.
     *
     * Used after logging, editing or deleting a fill-up: whatever changed, the whole timeline is
     * re-evaluated so a backdated fill-up lands on exactly the trips it should, including a trip
     * that was in progress at the fill-up time. Trips that no longer have a qualifying fill-up
     * are omitted from the result (the caller drops their old AUTO record).
     *
     * [previous] is the assignment map before this change. When a trip still resolves to the same
     * fill-up with the same grade/brand/price, its [TripFuel.updatedAtMs] is carried over instead
     * of being restamped: that timestamp means "when this trip's fuel assignment last changed",
     * so editing an unrelated fill-up must not make every trip look freshly updated. Changed
     * or new assignments get [nowMs].
     */
    fun recompute(
        trips: List<FuelTripStart>,
        fillUps: List<FuelFillUp>,
        manualOverrides: Map<String, TripFuel>,
        previous: Map<String, TripFuel> = emptyMap(),
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, TripFuel> {
        val result = LinkedHashMap<String, TripFuel>(trips.size)
        trips.forEach { trip ->
            val manual = manualOverrides[trip.id]?.takeIf { it.source == FuelSource.MANUAL }
            if (manual != null) {
                result[trip.id] = manual
                return@forEach
            }
            val fillUp = fillUpForTrip(trip, fillUps) ?: return@forEach
            val candidate = fromFillUp(trip.id, fillUp, nowMs)
            val old = previous[trip.id]
            result[trip.id] = if (old != null && sameAssignment(old, candidate)) {
                candidate.copy(updatedAtMs = old.updatedAtMs)
            } else {
                candidate
            }
        }
        return result
    }

    /** True when two records describe the same fuel choice, ignoring when it was made. */
    private fun sameAssignment(a: TripFuel, b: TripFuel): Boolean =
        a.source == b.source &&
            a.fillUpId == b.fillUpId &&
            a.grade == b.grade &&
            a.octane == b.octane &&
            a.brand == b.brand &&
            a.pricePerLitre == b.pricePerLitre

    /**
     * Copies a fill-up into a trip's AUTO fuel record.
     *
     * [updatedAtMs] is when the *assignment* was made (the caller's clock), not the fill-up's own
     * timestamp: a fill-up can be backdated, and a later log of an older fill-up still changes
     * this trip's fuel now. The UI finds the fill-up's own time by following [TripFuel.fillUpId].
     */
    fun fromFillUp(tripId: String, fillUp: FuelFillUp, updatedAtMs: Long): TripFuel = TripFuel(
        tripId = tripId,
        fillUpId = fillUp.id,
        grade = fillUp.grade,
        octane = fillUp.octane,
        brand = fillUp.brand,
        pricePerLitre = fillUp.pricePerLitre,
        source = FuelSource.AUTO,
        updatedAtMs = updatedAtMs
    )
}
