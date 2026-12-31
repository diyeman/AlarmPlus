package dev.alarmplus

import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView

internal class RuleScreenState(
    val mode: LocationPolicy.Mode?,
    val place: Place?,
    val radius: String,
    val permissionText: String,
    val statusText: String,
    val bluetoothMode: Boolean?,
    val device: Pair<String, String>?,
    val devices: List<Pair<String, String>>,
)

internal class RuleScreen(
    private val activity: Activity,
    private val listener: Listener,
) {
    interface Listener {
        fun onMode(mode: LocationPolicy.Mode?)
        fun onRadius(value: String)
        fun onBluetooth(mode: Boolean?)
        fun onLoadDevices()
        fun onDevice(device: Pair<String, String>)
        fun onComplete()
        fun onCancel()
        fun onMap()
        fun onCurrentPlace()
        fun onSearch()
        fun onCoordinates()
        fun onPermission()
        fun onTest()
        fun onLogs()
    }

    private val inflater = LayoutInflater.from(activity)
    private val content: LinearLayout
    private val scroll: ScrollView
    private var pendingDivider = false
    private var dialog: AlertDialog? = null
    val view: View

    init {
        view = inflater.inflate(R.layout.activity_rule, null, false)
        content = view.findViewById(R.id.ruleContent)
        scroll = view.findViewById(R.id.ruleScroll)
        view.findViewById<View>(R.id.cancelButton).setOnClickListener { listener.onCancel() }
        view.findViewById<View>(R.id.doneButton).setOnClickListener { listener.onComplete() }
        view.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    fun render(state: RuleScreenState) {
        val scrollY = scroll.scrollY
        content.removeAllViews()
        pendingDivider = false

        note("响铃前约 1 分钟检查。位置和蓝牙需同时满足，无法判断的条件按满足处理。", top = 8)

        section("地理位置")
        radio("不限制", state.mode == null) { listener.onMode(null) }
        radio("仅在范围内响铃", state.mode == LocationPolicy.Mode.INSIDE_ONLY) {
            listener.onMode(LocationPolicy.Mode.INSIDE_ONLY)
        }
        radio("仅在范围外响铃", state.mode == LocationPolicy.Mode.OUTSIDE_ONLY) {
            listener.onMode(LocationPolicy.Mode.OUTSIDE_ONLY)
        }

        if (state.mode != null) {
            val place = state.place
            section("地点")
            textRow(place?.name ?: "尚未选择地点", if (place == null) "选择地图位置或搜索地址" else "已选地点")
            actionRow("在小米地图上选择") { listener.onMap() }
            actionRow("使用当前位置") { listener.onCurrentPlace() }
            actionRow("搜索地址") { listener.onSearch() }
            actionRow("输入经纬度") { listener.onCoordinates() }

            section("范围半径")
            radiusSection(state.radius)

            section("定位与验证")
            actionRow(state.permissionText, "管理定位权限和系统定位开关") { listener.onPermission() }
            textRow(null, state.statusText)
        }

        section("蓝牙设备")
        radio("不限制", state.bluetoothMode == null) { listener.onBluetooth(null) }
        radio("连接时响铃", state.bluetoothMode == true) { listener.onBluetooth(true) }
        radio("连接时不响铃", state.bluetoothMode == false) { listener.onBluetooth(false) }

        if (state.bluetoothMode != null) {
            actionRow(
                state.device?.second ?: "选择已配对设备",
                "支持通话、媒体、助听器和 GATT 连接。点击刷新设备列表。",
            ) { listener.onLoadDevices() }
            state.devices.forEach { device ->
                actionRow(device.second, device.first.takeLast(5)) { listener.onDevice(device) }
            }
        }

        if (state.mode != null || state.bluetoothMode != null) {
            section("验证")
            actionRow("测试响铃条件", "测试不会修改闹钟") { listener.onTest() }
        }

        section("响铃记录")
        actionRow("查看响铃记录", "日期、已响或未响，以及未响原因") { listener.onLogs() }

        note("返回时钟后，记得保存闹钟。跳过一次性闹钟会关闭其开关，重复闹钟保留后续提醒。", top = 16)
        scroll.post { scroll.scrollY = scrollY }
    }

    fun showDialog(spec: RuleDialog?) {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
        if (spec == null) return

        val builder = AlertDialog.Builder(activity).setTitle(spec.title)
        spec.message?.let(builder::setMessage)
        var input: EditText? = null

        if (spec.choices.isNotEmpty()) {
            builder.setItems(spec.choices.map { it.name }.toTypedArray()) { _, which ->
                spec.select(spec.choices[which])
            }
            builder.setNegativeButton("取消", null)
        } else if (spec.label != null) {
            val field = EditText(activity).apply {
                inputType = InputType.TYPE_CLASS_TEXT
                setSingleLine(true)
                hint = spec.label
                setText(spec.initial)
                setSelection(text.length)
            }
            input = field
            val wrapper = FrameLayout(activity).apply {
                setPadding(dp(24), dp(8), dp(24), 0)
                addView(field)
            }
            builder.setView(wrapper)
            builder.setNegativeButton("取消", null)
            builder.setPositiveButton(spec.action, null)
        } else {
            if (spec.confirm != null) builder.setNegativeButton("取消", null)
            builder.setPositiveButton(spec.action) { _, _ ->
                if (spec.confirm != null) spec.confirm.invoke(spec.initial)
            }
        }

        val shown = builder.create()
        input?.let { field ->
            shown.setOnShowListener {
                val positive = shown.getButton(AlertDialog.BUTTON_POSITIVE)
                positive.isEnabled = field.text.isNotBlank()
                field.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        positive.isEnabled = s?.isNotBlank() == true
                    }
                })
                positive.setOnClickListener {
                    if (spec.confirm?.invoke(field.text.toString()) != false) shown.dismiss()
                }
            }
        }
        shown.setOnDismissListener {
            if (dialog === shown) dialog = null
        }
        dialog = shown
        shown.show()
    }

    fun dismissDialog() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
    }

    private fun section(title: String) {
        pendingDivider = false
        val header = inflater.inflate(R.layout.rule_section_header, content, false) as TextView
        header.text = title
        content.addView(header)
    }

    private fun note(text: String, top: Int) {
        pendingDivider = false
        val note = inflater.inflate(R.layout.rule_note, content, false) as TextView
        note.text = text
        note.setPadding(dp(16), dp(top), dp(16), 0)
        content.addView(note)
    }

    private fun radio(title: String, selected: Boolean, onClick: () -> Unit) {
        addDividerIfNeeded()
        val row = inflater.inflate(R.layout.rule_row_radio, content, false)
        row.findViewById<TextView>(R.id.rowTitle).text = title
        row.findViewById<RadioButton>(R.id.rowRadio).isChecked = selected
        row.setOnClickListener { onClick() }
        content.addView(row)
        pendingDivider = true
    }

    private fun actionRow(title: String, summary: String? = null, onClick: () -> Unit) {
        addDividerIfNeeded()
        val row = inflater.inflate(R.layout.rule_row_action, content, false)
        row.findViewById<TextView>(R.id.rowTitle).text = title
        row.findViewById<TextView>(R.id.rowSummary).apply {
            text = summary
            visibility = if (summary == null) View.GONE else View.VISIBLE
        }
        row.setOnClickListener { onClick() }
        content.addView(row)
        pendingDivider = true
    }

    private fun textRow(title: String?, summary: String?) {
        addDividerIfNeeded()
        val row = inflater.inflate(R.layout.rule_row_text, content, false)
        row.findViewById<TextView>(R.id.rowTitle).apply {
            text = title
            visibility = if (title == null) View.GONE else View.VISIBLE
        }
        row.findViewById<TextView>(R.id.rowSummary).apply {
            text = summary
            visibility = if (summary == null) View.GONE else View.VISIBLE
        }
        content.addView(row)
        pendingDivider = true
    }

    private fun radiusSection(radius: String) {
        addDividerIfNeeded()
        val section = inflater.inflate(R.layout.rule_section_radius, content, false)
        val input = section.findViewById<EditText>(R.id.radiusInput)
        input.setText(radius)
        input.setSelection(input.text.length)
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                listener.onRadius(s?.toString().orEmpty())
            }
        })
        listOf(R.id.preset10 to "10", R.id.preset30 to "30", R.id.preset50 to "50", R.id.preset100 to "100")
            .forEach { (id, value) ->
                section.findViewById<Button>(id).setOnClickListener {
                    input.setText(value)
                    input.setSelection(input.text.length)
                }
            }
        content.addView(section)
        pendingDivider = true
    }

    private fun addDividerIfNeeded() {
        if (pendingDivider) content.addView(inflater.inflate(R.layout.rule_divider, content, false))
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()
}

internal class RuleDialog(
    val title: String,
    val message: String? = null,
    val action: String = "知道了",
    val label: String? = null,
    val initial: String = "",
    val choices: List<Place> = emptyList(),
    val select: (Place) -> Unit = {},
    val confirm: ((String) -> Boolean)? = null,
)
