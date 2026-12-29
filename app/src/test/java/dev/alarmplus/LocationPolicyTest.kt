package dev.alarmplus

import dev.alarmplus.LocationPolicy.Decision.RING
import dev.alarmplus.LocationPolicy.Decision.WOULD_SKIP
import dev.alarmplus.LocationPolicy.Fix
import dev.alarmplus.LocationPolicy.Mode
import dev.alarmplus.LocationPolicy.Rule
import dev.alarmplus.LocationPolicy.canConsiderSkip
import dev.alarmplus.LocationPolicy.decide
import org.junit.Assert.*
import org.junit.Test

class LocationPolicyTest {
    @Test fun mapResultUsesSystemCoordinates() {
        val (lat, lon) = MapCoordinates.fromPicker(39.908823, 116.397470)
        assertEquals(39.90742, lat, 0.00008)
        assertEquals(116.39123, lon, 0.00008)
        assertEquals(48.86 to 2.35, MapCoordinates.fromPicker(48.86, 2.35))
        assertTrue(runCatching { MapCoordinates.fromPicker(Double.NaN, 0.0) }.isFailure)
    }

    private val inside = Rule(Mode.INSIDE_ONLY, 200.0)
    private val outside = Rule(Mode.OUTSIDE_ONLY, 200.0)
    private val near = Fix(30.0, 15.0, 500)
    private val far = Fix(600.0, 15.0, 500)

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

    @Test fun rejectLateChangedOrDifferentAlarm() {
        val time = 1_000_000L
        fun check(delta: Long, id: Int = 42, next: Long = time, repeat: Boolean = true) =
            canConsiderSkip(42, id, time, next, time - delta, repeat)
        assertTrue(check(60_000))
        assertFalse(check(60_000, id = 43))
        assertFalse(check(60_000, next = time + 86_400_000))
        assertFalse(check(60_000, repeat = false))
        for (delta in listOf(-1L, 0L, 4_999L, 120_001L)) assertFalse(check(delta))
    }

    @Test fun checkpointGivesTimeForLocation() {
        val now = 1_000_000L
        assertNull(LocationPolicy.checkpoint(now, now + 5_999))
        assertNull(LocationPolicy.checkpoint(now, now - 1))
        for (left in listOf(6_000L, 9_000L, 29_999L, 30_000L, 45_000L, 60_000L))
            assertEquals(now, LocationPolicy.checkpoint(now, now + left))
        assertEquals(now + 240_000L, LocationPolicy.checkpoint(now, now + 300_000))
    }

    @Test fun outsideOnlySavedWith27SecondsLeft() {
        // 19:48:32.659 -> 19:49:00.000, including an uncached fix.
        val due = 1_000_000L
        val saved = due - 27_341
        assertEquals(saved, LocationPolicy.checkpoint(saved, due))
        val wait = LocationPolicy.fixWait(saved + 250, due)
        assertEquals(5_500L, wait)
        val afterFix = saved + 250 + wait
        assertTrue(canConsiderSkip(9, 9, due, due, afterFix, true))
        val answer = decide(outside, near)
        assertEquals(LocationPolicy.Action.SKIP_ONCE,
            LocationPolicy.action(answer, 127, true, 0, false, 0, afterFix))
        assertEquals(LocationPolicy.Action.KEEP,
            LocationPolicy.action(decide(outside, far), 127, true, 0, false, 0, afterFix))
        assertFalse(canConsiderSkip(9, 9, due, due + 86_400_000, afterFix, true))
    }

    @Test fun locationWaitLeavesRoomForNativeSkip() {
        val due = 1_000_000L
        assertEquals(0L, LocationPolicy.fixWait(due + 10, due))
        assertEquals(0L, LocationPolicy.fixWait(due - 6_000, due))
        assertEquals(2_000L, LocationPolicy.fixWait(due - 8_000, due))
        assertFalse(canConsiderSkip(9, 9, due, due, due - 4_999, true))
        assertFalse(canConsiderSkip(9, 9, due, due, due + 1, true))
    }

    @Test fun nativeActionMatchesAlarmType() {
        fun act(mask: Int, type: Int = 0, enabled: Boolean = true, snoozed: Boolean = false,
                skip: Long = 0, decision: LocationPolicy.Decision = WOULD_SKIP) =
            LocationPolicy.action(decision, mask, enabled, type, snoozed, skip, 1_000_000)
        assertEquals(LocationPolicy.Action.DISABLE_SINGLE, act(0))
        for (mask in listOf(1, 31, 127, 128, 256)) assertEquals(LocationPolicy.Action.SKIP_ONCE, act(mask))
        for (result in listOf(act(512), act(-1), act(0, type = 1), act(0, type = 2),
            act(31, enabled = false), act(31, snoozed = true), act(31, skip = 123),
            act(0, decision = RING))) assertEquals(LocationPolicy.Action.KEEP, result)
    }
}
