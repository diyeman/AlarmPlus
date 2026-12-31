package dev.alarmplus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ConditionTextTest {
    private val place = Place("家附近的地铁站", 39.90742, 116.39123)
    private val inside = Fence(place, LocationPolicy.Mode.INSIDE_ONLY, 100)
    private val outside = Fence(place, LocationPolicy.Mode.OUTSIDE_ONLY, 250)
    private val connect = BluetoothRule("AA:BB:CC:DD:EE:FF", "手环", true)
    private val disconnect = BluetoothRule("AA:BB:CC:DD:EE:FF", "车载蓝牙", false)

    @Test fun locationBlockExplainsModeAndRadius() {
        assertEquals("地理位置条件不满足：要求仅在范围内响铃，当前在范围外（半径 100 米）",
            ConditionText.locationBlock(inside))
        assertEquals("地理位置条件不满足：要求仅在范围外响铃，当前在范围内（半径 250 米）",
            ConditionText.locationBlock(outside))
    }

    @Test fun bluetoothBlockExplainsRequirementAndState() {
        assertEquals("蓝牙条件不满足：要求连接蓝牙设备时响铃，当前设备未连接",
            ConditionText.bluetoothBlock(connect))
        assertEquals("蓝牙条件不满足：要求未连接蓝牙设备时响铃，当前设备已连接",
            ConditionText.bluetoothBlock(disconnect))
    }

    @Test fun labelsSummarizeSavedConditions() {
        assertEquals("范围内·100米", ConditionText.label(Conditions(inside, null)))
        assertEquals("范围外·250米", ConditionText.label(Conditions(outside, null)))
        assertEquals("需连接蓝牙", ConditionText.label(Conditions(null, connect)))
        assertEquals("需断开蓝牙", ConditionText.label(Conditions(null, disconnect)))
        assertEquals("范围内·100米 且 需连接蓝牙", ConditionText.label(Conditions(inside, connect)))
        assertEquals("范围外·250米 且 需断开蓝牙", ConditionText.label(Conditions(outside, disconnect)))
    }

    @Test fun descriptionsNeverLeakPrivateLocationOrDeviceIdentity() {
        val texts = listOf(
            ConditionText.locationBlock(inside), ConditionText.locationBlock(outside),
            ConditionText.bluetoothBlock(connect), ConditionText.bluetoothBlock(disconnect),
            ConditionText.label(Conditions(inside, connect)),
        )
        for (text in texts) {
            assertFalse(text, text.contains("地铁站"))
            assertFalse(text, text.contains("手环"))
            assertFalse(text, text.contains("车载"))
            assertFalse(text, text.contains("AA:BB"))
            assertFalse(text, text.contains("39.90"))
        }
    }
}
