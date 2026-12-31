package dev.alarmplus

import android.content.Context
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId

/** One scheduled occurrence of an alarm and what actually happened to it. */
internal data class RingLogEntry(
    val alarmId: Int,
    val due: Long,
    val rang: Boolean,
    val reason: String,
    val detail: String,
    val loggedAt: Long,
)

/** Pure format and history logic, kept free of Android APIs for unit tests. */
internal object RingLogData {
    const val MAX_ENTRIES = 200
    const val REASON_MANUAL = "manual"
    const val REASON_LOCATION = "location"
    const val REASON_BLUETOOTH = "bluetooth"
    const val MANUAL_DETAIL = "用户手动屏蔽"

    private val weekdays = arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

    fun append(entries: List<RingLogEntry>, entry: RingLogEntry, limit: Int = MAX_ENTRIES): List<RingLogEntry> {
        require(limit > 0)
        val updated = entries.filterNot { it.alarmId == entry.alarmId && it.due == entry.due }
            .toMutableList()
        updated.add(entry)
        if (updated.size <= limit) return updated
        return updated.sortedBy { it.loggedAt }.takeLast(limit)
    }

    fun clear(entries: List<RingLogEntry>, alarmId: Int): List<RingLogEntry> =
        entries.filterNot { it.alarmId == alarmId }

    fun forAlarm(entries: List<RingLogEntry>, alarmId: Int): List<RingLogEntry> =
        entries.filter { it.alarmId == alarmId }
            .sortedWith(compareByDescending<RingLogEntry> { it.due }.thenByDescending { it.loggedAt })

    fun encode(entries: List<RingLogEntry>): String = entries.joinToString("\n") { encodeEntry(it) }

    fun decode(raw: String): List<RingLogEntry> =
        if (raw.isEmpty()) emptyList() else raw.split('\n').mapNotNull { decodeEntry(it) }

    fun encodeEntry(entry: RingLogEntry): String = listOf(
        entry.alarmId.toString(),
        entry.due.toString(),
        if (entry.rang) "1" else "0",
        encodeField(entry.reason),
        encodeField(entry.detail),
        entry.loggedAt.toString(),
    ).joinToString("|")

    fun decodeEntry(line: String): RingLogEntry? {
        if (line.isEmpty()) return null
        val parts = line.split('|')
        if (parts.size != 6) return null
        return runCatching {
            RingLogEntry(
                alarmId = parts[0].toInt(),
                due = parts[1].toLong(),
                rang = parts[2] == "1",
                reason = decodeField(parts[3]),
                detail = decodeField(parts[4]),
                loggedAt = parts[5].toLong(),
            )
        }.getOrNull()
    }

    /** Date first, then weekday and time of the scheduled occurrence. */
    fun formatDate(dueMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val t = Instant.ofEpochMilli(dueMillis).atZone(zone)
        val week = weekdays[(t.dayOfWeek.value - 1).coerceIn(0, 6)]
        return String.format("%04d-%02d-%02d %s %02d:%02d",
            t.year, t.monthValue, t.dayOfMonth, week, t.hour, t.minute)
    }

    /** Human readable reason for a suppressed occurrence. */
    fun reasonText(entry: RingLogEntry): String = when {
        entry.reason == REASON_MANUAL -> entry.detail.ifBlank { MANUAL_DETAIL }
        entry.detail.isNotBlank() -> entry.detail
        entry.reason.contains(REASON_LOCATION) && entry.reason.contains(REASON_BLUETOOTH) ->
            "地理位置和蓝牙条件不满足"
        entry.reason == REASON_LOCATION -> "地理位置条件不满足"
        entry.reason == REASON_BLUETOOTH -> "蓝牙条件不满足"
        else -> "响铃条件不满足"
    }

    private fun encodeField(value: String) = URLEncoder.encode(value, "UTF-8")
    private fun decodeField(value: String) = URLDecoder.decode(value, "UTF-8")
}

/** Storage lives in the module app process; the clock writes through DecisionProvider. */
internal object RingLog {
    private const val PREFS = "dev.alarmplus.ringlog"
    private const val KEY = "entries"

    @Synchronized
    fun append(context: Context, entry: RingLogEntry) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next = RingLogData.append(RingLogData.decode(prefs.getString(KEY, null).orEmpty()), entry)
        prefs.edit().putString(KEY, RingLogData.encode(next)).commit()
    }

    @Synchronized
    fun clear(context: Context, alarmId: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = RingLogData.decode(prefs.getString(KEY, null).orEmpty())
        val next = RingLogData.clear(current, alarmId)
        prefs.edit().putString(KEY, RingLogData.encode(next)).commit()
    }

    @Synchronized
    fun load(context: Context, alarmId: Int): List<RingLogEntry> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return RingLogData.forAlarm(RingLogData.decode(prefs.getString(KEY, null).orEmpty()), alarmId)
    }
}
