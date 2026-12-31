package dev.alarmplus

import dev.alarmplus.LocationPolicy.Action
import dev.alarmplus.LocationPolicy.Decision.RING
import dev.alarmplus.LocationPolicy.Decision.WOULD_SKIP
import dev.alarmplus.LocationPolicy.Fix
import dev.alarmplus.LocationPolicy.Mode
import dev.alarmplus.LocationPolicy.Rule
import dev.alarmplus.LocationPolicy.action
import dev.alarmplus.LocationPolicy.canConsiderSkip
import dev.alarmplus.LocationPolicy.checkpoint
import dev.alarmplus.LocationPolicy.combine
import dev.alarmplus.LocationPolicy.decide
import dev.alarmplus.LocationPolicy.fixScore
import dev.alarmplus.LocationPolicy.fixWait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationPolicyTest {
    private val inside = Rule(Mode.INSIDE_ONLY, 200.0)
    private val outside = Rule(Mode.OUTSIDE_ONLY, 200.0)
    private val near = Fix(30.0, 15.0, 500)
    private val far = Fix(600.0, 15.0, 500)

    // --- combine ---

    @Test fun bluetoothAndLocation() {
        for (expected in listOf(true, false)) {
            assertEquals(RING, combine(RING, expected, expected))
            assertEquals(WOULD_SKIP, combine(RING, expected, !expected))
            assertEquals(WOULD_SKIP, combine(WOULD_SKIP, expected, expected))
            assertEquals(WOULD_SKIP, combine(WOULD_SKIP, expected, !expected))
            assertEquals(RING, combine(RING, expected, null))
            assertEquals(WOULD_SKIP, combine(WOULD_SKIP, expected, null))
        }
        assertEquals(RING, combine(RING, null, false))
        assertEquals(WOULD_SKIP, decide(Rule(Mode.INSIDE_ONLY, 10.0), near))
    }

    // --- decide ---

    @Test fun bothDirections() {
        assertEquals(RING, decide(inside, near))
        assertEquals(WOULD_SKIP, decide(inside, far))
        assertEquals(WOULD_SKIP, decide(outside, near))
        assertEquals(RING, decide(outside, far))
    }

    @Test fun boundaryIsAmbiguous() {
        for (r in listOf(inside, outside)) {
            for (d in listOf(185.0, 200.0, 215.0)) {
                assertEquals(RING, decide(r, near.copy(distanceMeters = d)))
            }
        }
        // Touching the boundary exactly is still ambiguous in both directions.
        assertEquals(RING, decide(inside, Fix(215.0, 15.0, 500)))
        assertEquals(RING, decide(outside, Fix(185.0, 15.0, 500)))
        // Moving one millimetre beyond the tolerance flips the decision.
        assertEquals(WOULD_SKIP, decide(inside, Fix(215.001, 15.0, 500)))
        assertEquals(WOULD_SKIP, decide(outside, Fix(184.999, 15.0, 500)))
    }

    @Test fun missingOrUnreliableDataRings() {
        assertEquals(RING, decide(null, far))
        assertEquals(RING, decide(inside, null))
        assertEquals(RING, decide(inside.copy(radiusMeters = -1.0), far))
        for (fix in listOf(far.copy(ageMillis = -1), far.copy(ageMillis = 120001),
            far.copy(accuracyMeters = 101.0), far.copy(accuracyMeters = 0.0),
            far.copy(distanceMeters = Double.NaN), far.copy(distanceMeters = Double.POSITIVE_INFINITY))) {
            assertEquals(RING, decide(inside, fix))
        }
    }

    @Test fun extremeFixValuesAreRejected() {
        for (rule in listOf(Rule(Mode.INSIDE_ONLY, 0.0), Rule(Mode.INSIDE_ONLY, Double.NaN),
            Rule(Mode.INSIDE_ONLY, Double.POSITIVE_INFINITY), Rule(Mode.OUTSIDE_ONLY, -5.0))) {
            assertEquals(RING, decide(rule, far))
        }
        for (fix in listOf(far.copy(distanceMeters = -1.0), far.copy(distanceMeters = Double.NEGATIVE_INFINITY),
            far.copy(accuracyMeters = Double.NaN), far.copy(accuracyMeters = Double.POSITIVE_INFINITY),
            far.copy(accuracyMeters = 100.001), far.copy(ageMillis = Long.MIN_VALUE),
            far.copy(ageMillis = 120_001))) {
            assertEquals(RING, decide(inside, fix))
        }
        // Exact upper limits are still accepted.
        assertEquals(WOULD_SKIP, decide(outside, Fix(99.0, 100.0, 120_000)))
    }

    // --- fixScore ---

    @Test fun accurateFixOutweighsSloppyFreshFix() {
        // A fresh 90 m fix should not displace a 10 m fix that is under a minute old.
        assertTrue(fixScore(10.0, 60_000) < fixScore(90.0, 0))
        // Once the accurate fix is nearly stale, the fresh one wins.
        assertTrue(fixScore(90.0, 0) < fixScore(10.0, 120_000))
        // Same accuracy: newer always wins.
        assertTrue(fixScore(30.0, 1_000) < fixScore(30.0, 10_000))
        assertEquals(15_000.0, fixScore(15.0, 0), 0.0)
    }

    // --- canConsiderSkip ---

    @Test fun rejectLateChangedOrDifferentAlarm() {
        val time = 1_000_000L
        fun check(delta: Long, id: Int = 42, next: Long = time, repeat: Boolean = true) =
            canConsiderSkip(42, id, time, next, time - delta, repeat)
        assertTrue(check(60_000))
        assertFalse(check(60_000, id = 43))
        assertFalse(check(60_000, next = time + 86_400_000))
        assertFalse(check(60_000, repeat = false))
        for (delta in listOf(-1L, 0L, 4_999L, 120_001L)) assertFalse(check(delta))
        // Inclusive window edges.
        assertTrue(check(5_000))
        assertTrue(check(120_000))
    }

    @Test fun rejectInvalidArgumentsToSkipCheck() {
        val time = 1_000_000L
        assertFalse(canConsiderSkip(0, 0, time, time, time - 60_000, true))
        assertFalse(canConsiderSkip(-1, -1, time, time, time - 60_000, true))
        assertFalse(canConsiderSkip(42, 42, time, time, 0, true))
        assertFalse(canConsiderSkip(42, 42, 0, 0, -60_000, true))
    }

    // --- checkpoint / fixWait ---

    @Test fun checkpointGivesTimeForLocation() {
        val now = 1_000_000L
        assertNull(checkpoint(now, now + 5_999))
        assertNull(checkpoint(now, now - 1))
        assertNull(checkpoint(0, now))
        for (left in listOf(6_000L, 9_000L, 29_999L, 30_000L, 45_000L, 60_000L))
            assertEquals(now, checkpoint(now, now + left))
        assertEquals(now + 240_000L, checkpoint(now, now + 300_000))
    }

    @Test fun outsideOnlySavedWith27SecondsLeft() {
        // 19:48:32.659 -> 19:49:00.000, including an uncached fix.
        val due = 1_000_000L
        val saved = due - 27_341
        assertEquals(saved, checkpoint(saved, due))
        val wait = fixWait(saved + 250, due)
        assertEquals(5_500L, wait)
        val afterFix = saved + 250 + wait
        assertTrue(canConsiderSkip(9, 9, due, due, afterFix, true))
        val answer = decide(outside, near)
        assertEquals(Action.SKIP_ONCE, action(answer, 127, true, 0, false, 0, afterFix))
        assertEquals(Action.KEEP, action(decide(outside, far), 127, true, 0, false, 0, afterFix))
        assertFalse(canConsiderSkip(9, 9, due, due + 86_400_000, afterFix, true))
    }

    @Test fun locationWaitLeavesRoomForNativeSkip() {
        val due = 1_000_000L
        assertEquals(0L, fixWait(due + 10, due))
        assertEquals(0L, fixWait(due - 6_000, due))
        assertEquals(2_000L, fixWait(due - 8_000, due))
        assertFalse(canConsiderSkip(9, 9, due, due, due - 4_999, true))
        assertFalse(canConsiderSkip(9, 9, due, due, due + 1, true))
    }

    @Test fun locationWaitIsClampedAndSafe() {
        val due = 1_000_000L
        assertEquals(5_500L, fixWait(due - 60_000, due))
        assertEquals(5_500L, fixWait(due - 500_000, due))
        assertEquals(1_500L, fixWait(due - 7_500, due))
        assertEquals(0L, fixWait(0, due))
        assertEquals(0L, fixWait(-1, due))
        assertEquals(0L, fixWait(due, due))
    }

    // --- action ---

    @Test fun nativeActionMatchesAlarmType() {
        fun act(mask: Int, type: Int = 0, enabled: Boolean = true, snoozed: Boolean = false,
                skip: Long = 0, decision: LocationPolicy.Decision = WOULD_SKIP, now: Long = 1_000_000) =
            action(decision, mask, enabled, type, snoozed, skip, now)
        assertEquals(Action.DISABLE_SINGLE, act(0))
        for (mask in listOf(1, 31, 127, 128, 256)) assertEquals(Action.SKIP_ONCE, act(mask))
        for (result in listOf(act(512), act(-1), act(0, type = 1), act(0, type = 2),
            act(31, enabled = false), act(31, snoozed = true), act(31, skip = 123),
            act(0, decision = RING))) assertEquals(Action.KEEP, result)
    }

    @Test fun unsupportedMasksAndClockAreKept() {
        assertEquals(Action.SKIP_ONCE, action(WOULD_SKIP, 127, true, 0, false, 0, 1))
        assertEquals(Action.KEEP, action(WOULD_SKIP, 255, true, 0, false, 0, 1_000_000))
        assertEquals(Action.KEEP, action(WOULD_SKIP, 127, true, 0, false, 0, 0))
        assertEquals(Action.KEEP, action(WOULD_SKIP, 127, true, 0, false, -1, 1_000_000))
    }
}
