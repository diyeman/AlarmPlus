package dev.alarmplus

/** Pure planning logic. Does not invoke the clock or request a location. */
object LocationPolicy {
    private const val NATIVE_MARGIN_MS = 5_000L
    private const val LEAD_MS = 60_000L
    private const val CALL_OVERHEAD_MS = 1_000L
    private const val MAX_FIX_WAIT_MS = 5_500L
    enum class Mode { INSIDE_ONLY, OUTSIDE_ONLY }
    enum class Decision { RING, WOULD_SKIP }

    data class Rule(val mode: Mode, val radiusMeters: Double)
    data class Fix(val distanceMeters: Double, val accuracyMeters: Double, val ageMillis: Long)

    fun decide(rule: Rule?, fix: Fix?): Decision {
        if (rule == null || fix == null) return Decision.RING
        val radius = rule.radiusMeters
        val distance = fix.distanceMeters
        val accuracy = fix.accuracyMeters
        if (!radius.isFinite() || radius <= 0 || !distance.isFinite() || distance < 0 ||
            !accuracy.isFinite() || accuracy <= 0 || accuracy > 100 || fix.ageMillis !in 0..120_000L
        ) return Decision.RING

        val excluded = when (rule.mode) {
            Mode.INSIDE_ONLY -> distance - accuracy > radius
            Mode.OUTSIDE_ONLY -> distance + accuracy < radius
        }
        return if (excluded) Decision.WOULD_SKIP else Decision.RING
    }

    // Xiaomi computes the skipped occurrence from the current wall clock. Recheck
    // the live target just before any future action, including after edits or snooze.
    fun canConsiderSkip(expectedId: Int, currentId: Int, expectedTime: Long,
                        nextTime: Long, now: Long, ordinaryAlarm: Boolean): Boolean =
        ordinaryAlarm && expectedId > 0 && currentId == expectedId &&
            now > 0 && expectedTime > now && expectedTime == nextTime &&
            expectedTime - now in NATIVE_MARGIN_MS..120_000L

    // A checkpoint at 'now' goes straight to the location worker, not AlarmManager.
    fun checkpoint(now: Long, due: Long): Long? {
        if (now <= 0 || due <= now || due - now < NATIVE_MARGIN_MS + CALL_OVERHEAD_MS) return null
        return maxOf(now, due - LEAD_MS)
    }

    fun fixWait(now: Long, due: Long): Long {
        if (now <= 0 || due <= now) return 0L
        return (due - now - NATIVE_MARGIN_MS - CALL_OVERHEAD_MS).coerceIn(0L, MAX_FIX_WAIT_MS)
    }

    enum class Action { KEEP, SKIP_ONCE, DISABLE_SINGLE }

    fun action(decision: Decision, dayMask: Int, enabled: Boolean, type: Int,
               snoozed: Boolean, skipTime: Long, now: Long): Action {
        if (decision != Decision.WOULD_SKIP || !enabled || type != 0 || snoozed ||
            skipTime != 0L || now <= 0L) return Action.KEEP
        return when (dayMask) {
            0 -> Action.DISABLE_SINGLE
            in 1..127, 128, 256 -> Action.SKIP_ONCE
            else -> Action.KEEP
        }
    }
}
