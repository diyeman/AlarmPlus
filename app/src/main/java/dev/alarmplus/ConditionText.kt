package dev.alarmplus

/** User-visible descriptions of conditions. Contains no coordinates, place or device names. */
internal object ConditionText {
    fun locationBlock(fence: Fence): String {
        val insideOnly = fence.mode == LocationPolicy.Mode.INSIDE_ONLY
        return "地理位置条件不满足：要求仅在${if (insideOnly) "范围内" else "范围外"}响铃，" +
            "当前在${if (insideOnly) "范围外" else "范围内"}（半径 ${fence.radius} 米）"
    }

    fun bluetoothBlock(rule: BluetoothRule): String =
        "蓝牙条件不满足：要求${if (rule.ringWhenConnected) "连接蓝牙设备时" else "未连接蓝牙设备时"}响铃，" +
            "当前${if (rule.ringWhenConnected) "设备未连接" else "设备已连接"}"

    /** Short readable summary stored next to the encrypted rule token. */
    fun label(conditions: Conditions): String = listOfNotNull(
        conditions.fence?.let {
            (if (it.mode == LocationPolicy.Mode.INSIDE_ONLY) "范围内" else "范围外") + "·${it.radius}米"
        },
        conditions.bluetooth?.let { if (it.ringWhenConnected) "需连接蓝牙" else "需断开蓝牙" },
    ).joinToString(" 且 ")
}
