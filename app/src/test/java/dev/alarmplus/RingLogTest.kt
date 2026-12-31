package dev.alarmplus

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class RingLogTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun entry(id: Int = 7, due: Long = 1_000_000L, rang: Boolean = false,
                      reason: String = "", detail: String = "", loggedAt: Long = due) =
        RingLogEntry(id, due, rang, reason, detail, loggedAt)

    @Test fun entryRoundTripKeepsSpecialCharacters() {
        val original = entry(reason = "location,bluetooth",
            detail = "地理位置条件不满足：要求仅在范围内响铃，当前在范围外（半径 100 米）；蓝牙条件不满足|含分隔符 & 空格\n换行")
        val decoded = RingLogData.decodeEntry(RingLogData.encodeEntry(original))
        assertEquals(original, decoded)
        val second = entry(due = 2_000_000L, rang = true)
        assertEquals(listOf(original, second), RingLogData.decode(RingLogData.encode(listOf(original, second))))
    }

    @Test fun malformedLinesAreIgnored() {
        assertNull(RingLogData.decodeEntry(""))
        assertNull(RingLogData.decodeEntry("1|2|3"))
        assertNull(RingLogData.decodeEntry("a|b|c|d|e|f"))
        assertEquals(emptyList<RingLogEntry>(), RingLogData.decode("broken\n\nstill|broken"))
    }

    @Test fun sameOccurrenceIsReplacedNotDuplicated() {
        val skip = entry(rang = false, reason = "location", detail = "地理位置条件不满足")
        val duplicate = skip.copy(loggedAt = 1_000_001L)
        assertEquals(listOf(duplicate), RingLogData.append(listOf(skip), duplicate))
        // A later real ring for the same occurrence replaces an earlier skip record.
        val rang = skip.copy(rang = true, reason = "", detail = "", loggedAt = 1_000_002L)
        assertEquals(listOf(rang), RingLogData.append(listOf(skip), rang))
        // Other alarms and other occurrences stay untouched.
        val otherDue = entry(due = 2_000_000L, reason = "manual", detail = RingLogData.MANUAL_DETAIL)
        val otherAlarm = entry(id = 8, reason = "bluetooth", detail = "蓝牙条件不满足")
        val list = listOf(skip, otherDue, otherAlarm)
        val replaced = RingLogData.append(list, rang)
        assertEquals(3, replaced.size)
        assertTrue(replaced.contains(rang))
        assertFalse(replaced.contains(skip))
        assertEquals(3, RingLogData.append(list, duplicate).size)
    }

    @Test fun oldestEntriesAreDroppedAtLimit() {
        val old = entry(due = 1, loggedAt = 1)
        val mid = entry(due = 2, loggedAt = 2)
        val new = entry(due = 3, loggedAt = 3)
        assertEquals(listOf(mid, new), RingLogData.append(listOf(old, mid), new, limit = 2))
    }

    @Test fun perAlarmHistoryIsNewestFirstAndClearable() {
        val first = entry(due = 100, rang = true)
        val second = entry(due = 300, rang = false, reason = "manual", detail = RingLogData.MANUAL_DETAIL)
        val middle = entry(due = 200, rang = true)
        val other = entry(id = 9, due = 400, rang = true)
        val history = RingLogData.forAlarm(listOf(first, second, middle, other), 7)
        assertEquals(listOf(300L, 200L, 100L), history.map { it.due })
        assertEquals(listOf(other), RingLogData.clear(listOf(first, other), 7))
    }

    @Test fun reasonTextNamesConditionOrManualAction() {
        assertEquals(RingLogData.MANUAL_DETAIL,
            RingLogData.reasonText(entry(reason = RingLogData.REASON_MANUAL, detail = RingLogData.MANUAL_DETAIL)))
        assertEquals("地理位置条件不满足：要求仅在范围内响铃，当前在范围外（半径 100 米）",
            RingLogData.reasonText(entry(reason = "location",
                detail = "地理位置条件不满足：要求仅在范围内响铃，当前在范围外（半径 100 米）")))
        assertEquals("地理位置条件不满足", RingLogData.reasonText(entry(reason = "location")))
        assertEquals("蓝牙条件不满足", RingLogData.reasonText(entry(reason = "bluetooth")))
        assertEquals("地理位置和蓝牙条件不满足",
            RingLogData.reasonText(entry(reason = "location,bluetooth")))
        assertEquals("响铃条件不满足", RingLogData.reasonText(entry(reason = "unknown")))
    }

    @Test fun dateIsShownFirstInLocalTime() {
        // 2026-12-31 07:30:00 in Asia/Shanghai.
        val due = java.time.ZonedDateTime.of(2026, 12, 31, 7, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("2026-12-31 周四 07:30", RingLogData.formatDate(due, zone))
    }

    @Test fun dateFormattingUsesRequestedZoneAndPads() {
        val due = java.time.ZonedDateTime.of(2026, 1, 4, 0, 5, 9, 0, zone).toInstant().toEpochMilli()
        assertEquals("2026-01-04 周日 00:05", RingLogData.formatDate(due, zone))
        assertEquals("2026-01-03 周六 16:05", RingLogData.formatDate(due, ZoneId.of("UTC")))
        assertEquals("2026-01-04 周日 00:05", RingLogData.formatDate(due, zone))
    }

    @Test fun decodedFieldRejectsWrongShapes() {
        assertNull(RingLogData.decodeEntry("1|2|3|4|5|6|7"))
        assertNull(RingLogData.decodeEntry("x|1|0|||1"))
        assertNull(RingLogData.decodeEntry("1|y|0|||1"))
        assertNull(RingLogData.decodeEntry("1|2|0|||z"))
        // A blank line inside encoded content is skipped, not fatal.
        val a = entry(due = 1, rang = true)
        val b = entry(due = 2, rang = false, reason = "manual", detail = RingLogData.MANUAL_DETAIL)
        assertEquals(listOf(a, b), RingLogData.decode(RingLogData.encode(listOf(a, b)) + "\n\n"))
    }

    @Test fun limitRetainsNewestLoggedEntriesRegardlessOfDueOrder() {
        val stale = entry(due = 900, loggedAt = 1)
        val fresh = entry(due = 100, loggedAt = 50)
        val middle = entry(due = 500, loggedAt = 25)
        assertEquals(listOf(middle, fresh), RingLogData.append(listOf(stale, middle), fresh, limit = 2))
        // A different alarm with the same due time does not replace the entry.
        val otherAlarm = entry(id = 8, due = 100, loggedAt = 60)
        assertEquals(2, RingLogData.append(listOf(stale, fresh), otherAlarm, limit = 2).size)
        assertTrue(runCatching { RingLogData.append(emptyList(), fresh, limit = 0) }.isFailure)
    }

    @Test fun clearingUnknownAlarmKeepsEverything() {
        val list = listOf(entry(id = 1), entry(id = 2))
        assertEquals(list, RingLogData.clear(list, 3))
        assertTrue(RingLogData.forAlarm(list, 3).isEmpty())
    }

    @Test fun sameDueEntriesSortByLatestLogTime() {
        val earlier = entry(due = 500, loggedAt = 10)
        val later = entry(due = 500, rang = true, loggedAt = 20)
        assertEquals(listOf(later, earlier), RingLogData.forAlarm(listOf(earlier, later), 7))
    }

    @Test fun reasonTextFallsBackToGenericText() {
        assertEquals(RingLogData.MANUAL_DETAIL,
            RingLogData.reasonText(entry(reason = RingLogData.REASON_MANUAL, detail = "")))
        assertEquals("地理位置和蓝牙条件不满足",
            RingLogData.reasonText(entry(reason = "location,bluetooth", detail = "")))
        assertEquals("响铃条件不满足", RingLogData.reasonText(entry(reason = "", detail = "")))
    }
}
