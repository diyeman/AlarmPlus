package dev.alarmplus

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/** Accessible via a read grant issued by the rule editor. Returns no raw location. */
class DecisionProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val app = requireNotNull(context)
        val uid = Binder.getCallingUid()
        require(callingPackage == CLOCK && uid == app.packageManager.getPackageUid(CLOCK, 0))
        val identity = Binder.clearCallingIdentity()
        try {
            val result = Bundle()
            if (method == "ping") return result.apply { putBoolean("ready", app.ready()) }
            if (method != "check" || arg == null || !app.ready()) return result
            val fence = Vault.unpack(arg)
            val due = extras?.getLong("due") ?: return result
            val wait = LocationPolicy.fixWait(System.currentTimeMillis(), due)
            val location = app.locate(wait) ?: return result
            if (app.ready()) result.putString("decision", fence.decide(location).name)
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
