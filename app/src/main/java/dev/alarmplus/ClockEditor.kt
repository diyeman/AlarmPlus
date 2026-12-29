package dev.alarmplus

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.ResultReceiver
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import de.robv.android.xposed.XposedHelpers as X

internal object ClockEditor {
    private const val FIELD = "dev.alarmplus.editor"
    private const val TAG = "dev.alarmplus.row"

    private class Draft(val id: Int, @Volatile var token: String?) {
        @Volatile var dirty = false
    }

    fun attach(controller: Any) {
        val activity = X.getObjectField(controller, "mActivity") as Activity
        if (!ClockPlan.supported(activity)) return
        val original = X.getObjectField(controller, "mOriginalAlarm") ?: return
        if (X.getIntField(original, "type") != 0) return
        val id = X.getIntField(controller, "mId")
        if (id != -1 && id <= 0) return
        val anchor = X.getObjectField(controller, "mRepeatPreferenceView") as View
        val parent = anchor.parent as LinearLayout
        parent.findViewWithTag<View>(TAG)?.let { parent.removeView(it) }

        val draft = Draft(id, ClockPlan.token(activity, id))
        X.setAdditionalInstanceField(controller, FIELD, draft)
        val res = anchor.resources
        val layout = res.getIdentifier("set_alarm_value_preference", "layout", CLOCK)
        val row = LayoutInflater.from(anchor.context).inflate(layout, parent, false)
        row.id = View.generateViewId()
        row.tag = TAG
        val title = row.findViewById<TextView>(res.getIdentifier("title", "id", CLOCK))
        val summary = row.findViewById<TextView>(res.getIdentifier("summary", "id", CLOCK))
        title.text = "位置限制"
        fun update() {
            summary.text = draft.token?.substringBefore('|') ?: "不限制"
            row.contentDescription = "位置限制，${summary.text}"
        }
        update()
        row.isFocusable = true
        row.setOnClickListener {
            val reply = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(code: Int, result: Bundle?) {
                    if (code != Activity.RESULT_OK || result == null || !result.containsKey("rule") ||
                        activity.isDestroyed || X.getAdditionalInstanceField(controller, FIELD) !== draft) return
                    val value = result.getString("rule")
                    if (value != null) {
                        try {
                            activity.contentResolver.takePersistableUriPermission(decisionUri, READ)
                        } catch (_: Exception) {
                            Toast.makeText(activity, "位置服务授权失败，已保留原设置", Toast.LENGTH_LONG).show()
                            return
                        }
                    }
                    draft.token = value
                    draft.dirty = true
                    update()
                    log("editor draft changed enabled=${value != null}")
                }
            }
            try {
                // Only the platform ResultReceiver class should cross the process boundary.
                val parcel = Parcel.obtain()
                val remote = try {
                    reply.writeToParcel(parcel, 0)
                    parcel.setDataPosition(0)
                    ResultReceiver.CREATOR.createFromParcel(parcel)
                } finally { parcel.recycle() }
                val intent = Intent().setClassName(MODULE, "$MODULE.RuleActivity")
                    .putExtra("reply", remote)
                draft.token?.let { intent.putExtra("rule", it) }
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, 0x46ac)
            } catch (_: Exception) {
                Toast.makeText(activity, "无法打开闹钟增强，请检查模块是否已安装", Toast.LENGTH_LONG).show()
            }
        }
        parent.addView(row, parent.indexOfChild(anchor) + 1)
        log("editor row attached")
    }

    fun saved(controller: Any) {
        val draft = X.getAdditionalInstanceField(controller, FIELD) as? Draft ?: return
        if (!draft.dirty) return
        val activity = X.getObjectField(controller, "mActivity") as Activity
        val id = X.getIntField(controller, "mId")
        if (id <= 0 || (draft.id != -1 && draft.id != id)) return
        val token = draft.token
        ClockPlan.set(activity, id, token)
        draft.dirty = false
    }
}
