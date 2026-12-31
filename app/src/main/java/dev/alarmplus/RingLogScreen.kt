package dev.alarmplus

import android.app.Activity
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView

internal class RingLogScreen(
    private val activity: Activity,
    onBack: () -> Unit,
) {
    private val inflater = LayoutInflater.from(activity)
    private val content: LinearLayout
    val view: View

    init {
        view = inflater.inflate(R.layout.activity_ring_log, null, false)
        content = view.findViewById(R.id.logContent)
        view.findViewById<View>(R.id.backButton).setOnClickListener { onBack() }
        view.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    fun render(entries: List<RingLogEntry>) {
        content.removeAllViews()
        val note = inflater.inflate(R.layout.rule_note, content, false) as TextView
        note.text = "仅记录已设置响铃条件的闹钟，按响铃日期从新到旧排列。"
        note.setPadding(dp(16), 0, dp(16), dp(12))
        content.addView(note)

        if (entries.isEmpty()) {
            val empty = inflater.inflate(R.layout.rule_row_text, content, false)
            empty.findViewById<TextView>(R.id.rowTitle).text = "暂无响铃记录"
            empty.findViewById<TextView>(R.id.rowSummary).apply {
                text = "保存闹钟并响铃后，已响和未响都会显示在这里。"
                visibility = View.VISIBLE
            }
            content.addView(empty)
            return
        }

        val accent = themeColor(android.R.attr.colorAccent)
        val error = themeColor(android.R.attr.colorError)
        entries.forEachIndexed { index, entry ->
            if (index > 0) content.addView(inflater.inflate(R.layout.rule_divider, content, false))
            val row = inflater.inflate(R.layout.rule_log_item, content, false)
            row.findViewById<TextView>(R.id.logDate).text = RingLogData.formatDate(entry.due)
            row.findViewById<TextView>(R.id.logStatus).apply {
                if (entry.rang) {
                    text = "已响"
                    setTextColor(accent)
                } else {
                    text = "未响"
                    setTextColor(error)
                }
            }
            row.findViewById<TextView>(R.id.logReason).apply {
                if (entry.rang) {
                    visibility = View.GONE
                } else {
                    text = "未响原因：${RingLogData.reasonText(entry)}"
                    visibility = View.VISIBLE
                }
            }
            content.addView(row)
        }
    }

    private fun themeColor(attr: Int): Int {
        val value = TypedValue()
        activity.theme.resolveAttribute(attr, value, true)
        return if (value.resourceId != 0) activity.getColor(value.resourceId) else value.data
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()
}
