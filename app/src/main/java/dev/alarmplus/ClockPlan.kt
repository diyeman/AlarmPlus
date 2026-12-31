package dev.alarmplus

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.widget.Toast
import de.robv.android.xposed.XposedHelpers as X
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Executed in the clock process. Each check is distinct from Xiaomi's ringing PendingIntent. */
internal class ClockPlan(
    private val worker: Executor = Executors.newSingleThreadExecutor(),
    private val immediate: ScheduledExecutorService = Executors.newScheduledThreadPool(2),
    private val postMain: (() -> Unit) -> Unit = { block ->
        Handler(Looper.getMainLooper()).post(block)
    },
    private val prefsOf: (Context) -> SharedPreferences = { c ->
        c.createDeviceProtectedStorageContext()
            .getSharedPreferences(Target.RULE_PREFS, Context.MODE_PRIVATE)
    },
) {
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val queued = AtomicBoolean()
    private val lock = Any()
    // Marks native skips requested by this module so they are not logged as user actions.
    private val selfSkip = ThreadLocal<Int?>()

    @Volatile private var verifiedPackage: String? = null

    fun supported(c: Context): Boolean {
        val name = c.packageName
        if (name == verifiedPackage) return true
        if (name != Target.CLOCK) return false
        verifiedPackage = name
        return true
    }

    fun token(c: Context, id: Int) = prefsOf(c).getString("${Target.Prefs.RULE_PREFIX}$id", null)

    fun isSelfSkip(id: Int) = selfSkip.get() == id

    /** Records an occurrence that the merged alarm is actually ringing. */
    fun recordRing(c: Context, id: Int, due: Long) {
        if (id <= 0 || due <= 0 || !supported(c)) return
        val app = c.applicationContext
        worker.execute {
            guarded("ring log") {
                if (token(app, id) == null) return@guarded
                appendNow(app, RingLogEntry(id, due, rang = true, reason = "", detail = "",
                    loggedAt = System.currentTimeMillis()))
            }
        }
    }

    /** Records a skip the user performed (list "skip once" or cancel arriving notification). */
    fun manualSkip(c: Context, id: Int) {
        if (id <= 0 || !supported(c) || isSelfSkip(id)) return
        val app = c.applicationContext
        guarded("manual skip log") {
            if (token(app, id) == null) return@guarded
            // Must be read before the native skip rewrites enabled/skiptime in the database.
            val snapshot = read(app, id, requireActive = false) ?: return@guarded
            appendLog(app, RingLogEntry(id, snapshot.due, rang = false,
                reason = RingLogData.REASON_MANUAL, detail = RingLogData.MANUAL_DETAIL,
                loggedAt = System.currentTimeMillis()))
        }
    }

    fun clearLog(c: Context, id: Int) {
        if (id <= 0 || !supported(c)) return
        val app = c.applicationContext
        worker.execute {
            runCatching {
                app.contentResolver.call(Target.decisionUri, Target.Decision.CLEAR_LOG, id.toString(), null)
            }
        }
    }

    private fun appendLog(c: Context, entry: RingLogEntry) {
        val app = c.applicationContext
        worker.execute { guarded("ring log") { appendNow(app, entry) } }
    }

    private fun appendNow(app: Context, entry: RingLogEntry) {
        val ok = runCatching {
            app.contentResolver.call(Target.decisionUri, Target.Decision.LOG,
                RingLogData.encodeEntry(entry), null)
        }.getOrNull() != null
        log("ring log id=${entry.alarmId} rang=${entry.rang} reason=${entry.reason} ok=$ok")
    }

    // Called from the editor's save path (main thread) and host hooks; keep all I/O off it.
    fun set(c: Context, id: Int, token: String?) {
        if (id <= 0 || !supported(c)) return
        val app = c.applicationContext
        worker.execute {
            guarded("set") {
                val p = prefsOf(app)
                synchronized(lock) {
                    if (token == null && !p.contains("${Target.Prefs.RULE_PREFIX}$id")) return@guarded
                    p.edit().putString("${Target.Prefs.RULE_PREFIX}$id", token)
                        .remove("${Target.Prefs.PLAN_PREFIX}$id")
                        .remove("${Target.Prefs.DONE_PREFIX}$id").apply()
                }
                // Cancellation touches AlarmManager (binder I/O); do it unlocked so it
                // never waits on evaluate's lock-held host call, and on the worker.
                guarded("cancel") { cancel(app, id) }
                log("rule id=$id enabled=${token != null}")
                if (token != null) {
                    refresh(app)
                    worker.execute {
                        val available = runCatching {
                            app.contentResolver.call(Target.decisionUri, Target.Decision.PING, token, null)
                                ?.getBoolean(Target.Decision.READY)
                        }.getOrNull() == true
                        log("condition service ready=$available")
                        if (!available) postMain {
                            Toast.makeText(app, "部分响铃条件不可用，请检查闹钟增强的权限。",
                                Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }

    private fun request(c: Context, id: Int) = Intent(Target.CHECK_ACTION)
        .setClassName(c.packageName, Target.ALARM_RECEIVER)
        .setData(Uri.parse("alarmplus://check/$id"))

    private fun cancel(c: Context, id: Int) {
        val pending = PendingIntent.getBroadcast(c, id, request(c, id),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: return
        c.getSystemService(AlarmManager::class.java).cancel(pending)
        pending.cancel()
    }

    fun refresh(c: Context) {
        val app = c.applicationContext
        if (!queued.compareAndSet(false, true)) return
        worker.execute {
            queued.set(false)
            guarded("refresh") {
                if (!supported(app)) return@guarded
                for (key in prefsOf(app).all.keys) {
                    if (!key.startsWith(Target.Prefs.RULE_PREFIX)) continue
                    val id = key.removePrefix(Target.Prefs.RULE_PREFIX).toIntOrNull() ?: continue
                    guarded("plan") { synchronized(lock) { plan(app, id) } }
                }
            }
        }
    }

    private data class Snapshot(val id: Int, val due: Long, val mask: Int, val skipped: Long)

    private fun read(c: Context, id: Int, requireActive: Boolean = true): Snapshot? {
        val cl = c.classLoader
        val helper = cl.loadClass(Target.ALARM_HELPER)
        val alarm = X.callStaticMethod(helper, Target.Method.GET_ALARM, c.contentResolver, id) ?: return null
        if (id <= 0 || X.getIntField(alarm, Target.Field.ID) != id ||
            X.getIntField(alarm, Target.Field.TYPE) != 0) return null
        val skipped = X.getLongField(alarm, Target.Field.SKIP_TIME)
        if (requireActive && !X.getBooleanField(alarm, Target.Field.ENABLED) && skipped <= 0) return null
        val days = X.getObjectField(alarm, Target.Field.DAYS_OF_WEEK)
        val mask = X.callMethod(days, Target.Method.GET_CODED) as Int
        if (mask !in 0..127 && mask != 128 && mask != 256) return null
        if (requireActive) {
            val shared = c.createDeviceProtectedStorageContext()
                .getSharedPreferences(Target.CLOCK_PREFS, 0)
            if (X.callStaticMethod(helper, Target.Method.HAS_ALARM_BEEN_SNOOZED, shared, id) != false) return null
        }
        val due = if (mask == 0) X.getLongField(alarm, Target.Field.TIME)
            else X.callStaticMethod(helper, Target.Method.CALCULATE_ALARM_TIME, c, alarm) as Long
        return Snapshot(id, due, mask, skipped)
    }

    private fun plan(c: Context, id: Int) {
        if (token(c, id) == null) return
        val p = prefsOf(c)
        val s = read(c, id)
        val now = System.currentTimeMillis()
        val at = s?.let { LocationPolicy.checkpoint(now, it.due) }
        if (s == null || at == null || p.getLong("${Target.Prefs.DONE_PREFIX}$id", 0) == s.due) {
            if (s != null && at == null && s.due > now)
                log("keep id=$id reason=too close remainingMs=${s.due - now}")
            p.edit().remove("${Target.Prefs.PLAN_PREFIX}$id").apply()
            cancel(c, id)
            return
        }
        val previous = p.getString("${Target.Prefs.PLAN_PREFIX}$id", null)
        val ticket = previous?.takeIf { it.startsWith("${s.due}:") } ?: "${s.due}:${UUID.randomUUID()}"
        val intent = request(c, id).putExtra(Target.Extra.TICKET, ticket)
        p.edit().putString("${Target.Prefs.PLAN_PREFIX}$id", ticket).apply()
        if (at == now) {
            // Xiaomi reschedules inside saveAlarm, before the editor commits our new rule.
            // Allow that save to finish and reject superseded tickets in check().
            if (ticket in inFlight) return
            cancel(c, id)
            immediate.schedule({ guarded("immediate check") { check(c, intent) } },
                250, TimeUnit.MILLISECONDS)
            log("check immediate id=$id remainingMs=${s.due - now}")
            return
        }
        val am = c.getSystemService(AlarmManager::class.java)
        if (!am.canScheduleExactAlarms()) { log("no exact alarm permission"); return }
        val pending = PendingIntent.getBroadcast(c, id, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        log("check scheduled id=$id inSec=${(at - now) / 1000}")
    }

    // The receiver holds its asynchronous result while the provider obtains a bounded fix.
    fun check(c: Context, intent: Intent) {
        if (!supported(c) || !c.getSystemService(UserManager::class.java).isUserUnlocked) return
        val id = intent.data?.lastPathSegment?.toIntOrNull() ?: return
        val ticket = intent.getStringExtra(Target.Extra.TICKET) ?: return
        if (!inFlight.add(ticket)) return
        try {
            evaluate(c, id, ticket)
        } finally {
            inFlight.remove(ticket)
        }
    }

    private fun evaluate(c: Context, id: Int, ticket: String) {
        val due = ticket.substringBefore(':').toLongOrNull() ?: return
        val p = prefsOf(c)
        fun valid() = ticket == p.getString("${Target.Prefs.PLAN_PREFIX}$id", null) &&
            p.getLong("${Target.Prefs.DONE_PREFIX}$id", 0) != due
        val rule = token(c, id) ?: return
        if (!valid()) return
        val first = read(c, id) ?: return log("keep id=$id reason=inactive")
        val started = System.currentTimeMillis()
        if (!LocationPolicy.canConsiderSkip(id, first.id, due, first.due, started, true))
            return log("keep id=$id reason=changed or late remainingMs=${due - started}")
        log("check started id=$id remainingMs=${due - started}")
        val args = Bundle().apply { putLong(Target.Extra.DUE, due) }
        val reply = c.contentResolver.call(Target.decisionUri, Target.Decision.CHECK, rule, args)
        val answer = reply?.getString(Target.Decision.DECISION)
        val blocked = reply?.getString(Target.Decision.BLOCKED).orEmpty()
        val detail = reply?.getString(Target.Decision.DETAIL).orEmpty()
        var skipped = false
        synchronized(lock) {
            if (!valid() || token(c, id) != rule) return
            if (answer != LocationPolicy.Decision.WOULD_SKIP.name) {
                log("keep id=$id reason=${if (answer == null) "no result" else "conditions"}")
                p.edit().putLong("${Target.Prefs.DONE_PREFIX}$id", due).apply()
                return
            }
            val helper = c.classLoader.loadClass(Target.ALARM_HELPER)
            val service = c.classLoader.loadClass(Target.ALARM_SERVICE)
            if (X.callStaticMethod(service, Target.Method.GET_CURRENT_ALARM) != null ||
                X.callStaticMethod(service, Target.Method.GET_TIMER_ALARMING) != false)
                return log("keep id=$id reason=another active alert")
            // A previously skipped repeat may still be awaiting native restoration.
            if (first.skipped in 1L until System.currentTimeMillis()) {
                X.callStaticMethod(helper, Target.Method.SET_NEXT_ALERT, c)
            }
            val live = read(c, id) ?: return log("keep id=$id reason=inactive after fix")
            val now = System.currentTimeMillis()
            if (!LocationPolicy.canConsiderSkip(id, live.id, due, live.due, now, first.mask == live.mask))
                return log("keep id=$id reason=changed or late after fix remainingMs=${due - now}")
            val action = LocationPolicy.action(LocationPolicy.Decision.WOULD_SKIP,
                live.mask, true, 0, false, live.skipped, now)
            if (action == LocationPolicy.Action.KEEP) return log("keep id=$id reason=unsupported state")
            p.edit().putLong("${Target.Prefs.DONE_PREFIX}$id", due)
                .remove("${Target.Prefs.PLAN_PREFIX}$id").apply()
            when (action) {
                LocationPolicy.Action.SKIP_ONCE -> {
                    selfSkip.set(id)
                    try {
                        X.callStaticMethod(helper, Target.Method.SKIP_ALARM_FOR_ONCE, c, id)
                    } finally {
                        selfSkip.remove()
                    }
                    skipped = true
                }
                LocationPolicy.Action.DISABLE_SINGLE -> {
                    X.callStaticMethod(helper, Target.Method.ENABLE_ALARM, c, id, false)
                    skipped = true
                }
                else -> return
            }
            log("native request id=$id action=$action")
        }
        if (skipped) {
            appendLog(c, RingLogEntry(
                alarmId = id,
                due = due,
                rang = false,
                reason = blocked.ifEmpty { "unsatisfied" },
                detail = detail.ifEmpty { "响铃条件不满足" },
                loggedAt = System.currentTimeMillis(),
            ))
        }
    }
}
