package dev.alarmplus

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/** Accessible via a read grant issued by the rule editor. Returns no raw location. */
class DecisionProvider : ContentProvider() {
    @Volatile private var cachedClockUid = -1

    private fun clockUid(app: Context): Int {
        val cached = cachedClockUid
        if (cached >= 0) return cached
        return app.packageManager.getPackageUid(Target.CLOCK, 0).also { cachedClockUid = it }
    }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val app = requireNotNull(context)
        val uid = Binder.getCallingUid()
        require(callingPackage == Target.CLOCK && uid == clockUid(app))
        val identity = Binder.clearCallingIdentity()
        try {
            val result = Bundle()
            if (method == Target.Decision.LOG) {
                if (arg != null) RingLogData.decodeEntry(arg)?.let { RingLog.append(app, it) }
                return result
            }
            if (method == Target.Decision.CLEAR_LOG) {
                arg?.toIntOrNull()?.let { RingLog.clear(app, it) }
                return result
            }
            if (arg == null) return result
            val rule = Vault.unpack(arg)
            if (method == Target.Decision.PING) return result.apply {
                putBoolean(Target.Decision.READY, (rule.fence == null || app.ready()) &&
                    (rule.bluetooth == null || app.allowed(android.Manifest.permission.BLUETOOTH_CONNECT)))
            }
            if (method != Target.Decision.CHECK) return result
            val due = extras?.getLong(Target.Extra.DUE) ?: return result
            fun remaining() = LocationPolicy.fixWait(System.currentTimeMillis(), due)
            val connected = rule.bluetooth?.let { app.connection(it.address, minOf(1200L, remaining())) }
            val location = if (rule.fence != null && app.ready())
                runCatching { app.locate(remaining()) }.getOrNull()?.takeIf { app.ready() } else null
            val locationDecision = if (rule.fence != null && location != null)
                rule.fence.decide(location) else LocationPolicy.Decision.RING
            val locationBlocked = locationDecision == LocationPolicy.Decision.WOULD_SKIP
            val bluetoothBlocked = rule.bluetooth?.let {
                connected != null && connected != it.ringWhenConnected
            } == true
            result.putString(Target.Decision.DECISION,
                rule.decide(location, connected).name)
            result.putString(Target.Decision.BLOCKED, listOfNotNull(
                rule.fence?.takeIf { locationBlocked }?.let { Target.Decision.BLOCK_LOCATION },
                rule.bluetooth?.takeIf { bluetoothBlocked }?.let { Target.Decision.BLOCK_BLUETOOTH },
            ).joinToString(","))
            result.putString(Target.Decision.DETAIL, listOfNotNull(
                rule.fence?.takeIf { locationBlocked }?.let(ConditionText::locationBlock),
                rule.bluetooth?.takeIf { bluetoothBlocked }?.let(ConditionText::bluetoothBlock),
            ).joinToString("；"))
            return result
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
                        selectionArgs: Array<out String>?) = 0
}
