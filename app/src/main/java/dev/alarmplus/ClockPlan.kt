package dev.alarmplus

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.widget.Toast
import de.robv.android.xposed.XposedHelpers as X
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Executed in the clock process. Each check is distinct from Xiaomi's ringing PendingIntent. */
internal object ClockPlan {
    const val CHECK = "dev.alarmplus.CHECK"
    private const val HELPER = "$CLOCK.util.AlarmHelper"
    private const val RULE = "rule:"
    private val worker = Executors.newSingleThreadExecutor()
    private val immediate = Executors.newScheduledThreadPool(2)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val queued = AtomicBoolean()
    private val lock = Any()

    fun supported(c: Context) = c.packageName == CLOCK &&
        c.packageManager.getPackageInfo(CLOCK, 0).longVersionCode == 1306003300L

    private fun prefs(c: Context) = c.createDeviceProtectedStorageContext()
        .getSharedPreferences("dev.alarmplus.rules", Context.MODE_PRIVATE)
    fun token(c: Context, id: Int) = prefs(c).getString("$RULE$id", null)

    fun set(c: Context, id: Int, token: String?) {
        if (id <= 0 || !supported(c)) return
        synchronized(lock) {
            val p = prefs(c)
            if (token == null && !p.contains("$RULE$id")) return
            p.edit().putString("$RULE$id", token).remove("plan:$id").remove("done:$id").apply()
            cancel(c, id)
        }
        log("rule id=$id enabled=${token != null}")
        if (token != null) {
            refresh(c)
            val app = c.applicationContext
            worker.execute {
                val available = runCatching {
                    app.contentResolver.call(decisionUri, "ping", null, null)?.getBoolean("ready")
                }.getOrNull() == true
                log("location service ready=$available")
                if (!available) Handler(Looper.getMainLooper()).post {
                    Toast.makeText(app, "闹钟增强暂时无法定位，将照常响铃。请检查后台定位权限。",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun request(c: Context, id: Int) = Intent(CHECK)
        .setClassName(c.packageName, "$CLOCK.AlarmReceiver")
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
                for (key in prefs(app).all.keys) {
                    if (!key.startsWith(RULE)) continue
                    val id = key.removePrefix(RULE).toIntOrNull() ?: continue
                    guarded("plan") { synchronized(lock) { plan(app, id) } }
                }
            }
        }
    }

    private data class Snapshot(val id: Int, val due: Long, val mask: Int, val skipped: Long)

    private fun read(c: Context, id: Int): Snapshot? {
        val cl = c.classLoader
        val helper = cl.loadClass(HELPER)
        val alarm = X.callStaticMethod(helper, "getAlarm", c.contentResolver, id) ?: return null
        if (id <= 0 || X.getIntField(alarm, "id") != id || X.getIntField(alarm, "type") != 0) return null
        val skipped = X.getLongField(alarm, "skipTime")
        if (!X.getBooleanField(alarm, "enabled") && skipped <= 0) return null
        val days = X.getObjectField(alarm, "daysOfWeek")
        val mask = X.callMethod(days, "getCoded") as Int
        if (mask !in 0..127 && mask != 128 && mask != 256) return null
        val shared = c.createDeviceProtectedStorageContext().getSharedPreferences("AlarmClock", 0)
        if (X.callStaticMethod(helper, "hasAlarmBeenSnoozed", shared, id) != false) return null
        val due = if (mask == 0) X.getLongField(alarm, "time")
            else X.callStaticMethod(helper, "calculateAlarmTime", c, alarm) as Long
        return Snapshot(id, due, mask, skipped)
    }

    private fun plan(c: Context, id: Int) {
        if (token(c, id) == null) return
        val p = prefs(c)
        val s = read(c, id)
        val now = System.currentTimeMillis()
        val at = s?.let { LocationPolicy.checkpoint(now, it.due) }
        if (s == null || at == null || p.getLong("done:$id", 0) == s.due) {
            if (s != null && at == null && s.due > now)
                log("keep id=$id reason=too close remainingMs=${s.due - now}")
            p.edit().remove("plan:$id").apply()
            cancel(c, id)
            return
        }
        val previous = p.getString("plan:$id", null)
        val ticket = previous?.takeIf { it.startsWith("${s.due}:") } ?: "${s.due}:${UUID.randomUUID()}"
        val intent = request(c, id).putExtra("ticket", ticket)
        p.edit().putString("plan:$id", ticket).apply()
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
        val ticket = intent.getStringExtra("ticket") ?: return
        if (!inFlight.add(ticket)) return
        try {
            evaluate(c, id, ticket)
        } finally {
            inFlight.remove(ticket)
        }
    }

    private fun evaluate(c: Context, id: Int, ticket: String) {
        val due = ticket.substringBefore(':').toLongOrNull() ?: return
        val p = prefs(c)
        fun valid() = ticket == p.getString("plan:$id", null) &&
            p.getLong("done:$id", 0) != due
        val rule = token(c, id) ?: return
        if (!valid()) return
        val first = read(c, id) ?: return log("keep id=$id reason=inactive")
        val started = System.currentTimeMillis()
        if (!LocationPolicy.canConsiderSkip(id, first.id, due, first.due, started, true))
            return log("keep id=$id reason=changed or late remainingMs=${due - started}")
        log("check started id=$id remainingMs=${due - started}")
        val args = Bundle().apply { putLong("due", due) }
        val answer = c.contentResolver.call(decisionUri, "check", rule, args)?.getString("decision")
        synchronized(lock) {
            if (!valid() || token(c, id) != rule) return
            if (answer != LocationPolicy.Decision.WOULD_SKIP.name) {
                log("keep id=$id reason=${if (answer == null) "no fix" else "location"}")
                p.edit().putLong("done:$id", due).apply()
                return
            }
            val helper = c.classLoader.loadClass(HELPER)
            val service = c.classLoader.loadClass("$CLOCK.alarm.alert.AlarmService")
            if (X.callStaticMethod(service, "getCurrentAlarm") != null ||
                X.callStaticMethod(service, "getTimerAlarming") != false)
                return log("keep id=$id reason=another active alert")
            // A previously skipped repeat may still be awaiting native restoration.
            if (first.skipped in 1L until System.currentTimeMillis()) {
                X.callStaticMethod(helper, "setNextAlert", c)
            }
            val live = read(c, id) ?: return log("keep id=$id reason=inactive after fix")
            val now = System.currentTimeMillis()
            if (!LocationPolicy.canConsiderSkip(id, live.id, due, live.due, now, first.mask == live.mask))
                return log("keep id=$id reason=changed or late after fix remainingMs=${due - now}")
            val action = LocationPolicy.action(LocationPolicy.Decision.WOULD_SKIP,
                live.mask, true, 0, false, live.skipped, now)
            if (action == LocationPolicy.Action.KEEP) return log("keep id=$id reason=unsupported state")
            p.edit().putLong("done:$id", due).remove("plan:$id").apply()
            when (action) {
                LocationPolicy.Action.SKIP_ONCE -> X.callStaticMethod(helper, "skipAlarmForOnce", c, id)
                LocationPolicy.Action.DISABLE_SINGLE -> X.callStaticMethod(helper, "enableAlarm", c, id, false)
                else -> return
            }
            log("native request id=$id action=$action")
        }
    }
}
