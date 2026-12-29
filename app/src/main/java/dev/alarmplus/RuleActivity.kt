package dev.alarmplus

import android.Manifest.permission.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.content.Intent
import android.location.Geocoder
import android.location.LocationManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import java.util.concurrent.Executors

@Suppress("DEPRECATION")
class RuleActivity : ComponentActivity() {
    private val worker = Executors.newFixedThreadPool(2)
    private var place by mutableStateOf<Place?>(null)
    private var mode by mutableStateOf<LocationPolicy.Mode?>(null)
    private var radiusInput by mutableStateOf("500")
    private var permissionText by mutableStateOf("")
    private var statusText by mutableStateOf("")
    private var dialog by mutableStateOf<RuleDialog?>(null)
    private var receiver: ResultReceiver? = null
    private var generation = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (callingPackage != CLOCK) { finish(); return }
        receiver = intent.getParcelableExtra("reply")
        if (receiver == null) { finish(); return }
        val initial = intent.getStringExtra("rule")?.let { runCatching { Vault.unpack(it) }.getOrNull() }
        mode = initial?.mode
        place = initial?.place
        if (state != null) {
            mode = state.getString("mode")?.let(LocationPolicy.Mode::valueOf)
            place = state.getString("place")?.let { Place(it, state.getDouble("lat"), state.getDouble("lon")) }
        }
        radiusInput = state?.getString("radius") ?: (initial?.radius ?: 500).toString()
        enableEdgeToEdge()
        setContent {
            RuleScreen(
                mode, place, radiusInput, permissionText, statusText,
                onMode = { mode = it },
                onRadius = { radiusInput = it },
                onComplete = ::complete,
                onCancel = ::finish,
                onMap = ::nativeMap,
                onCurrentPlace = { locateNow(true) },
                onSearch = ::search,
                onCoordinates = ::coordinates,
                onPermission = ::permission,
                onTest = { locateNow(false) },
                dialog = dialog,
                dismiss = { dialog = null },
            )
        }
        refresh()
        if (initial == null && intent.hasExtra("rule") && state == null) toast("原规则已失效，请重新选择地点")
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing) refresh()
    }

    private fun refresh() {
        permissionText = when {
            !allowed(ACCESS_FINE_LOCATION) -> "授权精确位置"
            !allowed(ACCESS_BACKGROUND_LOCATION) -> "允许始终访问位置"
            !getSystemService(LocationManager::class.java).isLocationEnabled -> "打开系统定位"
            else -> "已允许后台定位 · 管理权限"
        }
        statusText = "仅在选点、测试和响铃前请求定位。屏幕关闭时需要始终允许定位。"
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun permission() {
        when {
            !allowed(ACCESS_FINE_LOCATION) && !getPreferences(0).getBoolean("asked", false) -> {
                getPreferences(0).edit().putBoolean("asked", true).apply()
                requestPermissions(arrayOf(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION), 3)
            }
            !getSystemService(LocationManager::class.java).isLocationEnabled ->
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            else -> dialog = RuleDialog(
                "允许闹钟增强使用位置",
                "在应用权限中打开「位置信息」，选择「始终允许」和「精确位置」。未授权时不会自动跳过闹钟。",
                "去设置",
            ) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                true
            }
        }
    }

    private fun rule(): Fence? {
        val p = place ?: run { toast("请先选择地点"); return null }
        val r = radiusInput.toIntOrNull()
        if (r == null || r !in 50..50000) { toast("请输入 50 至 50000 米的半径"); return null }
        return Fence(p, mode ?: return null, r)
    }

    private fun complete() {
        var token: String? = null
        if (mode != null) {
            val fence = rule() ?: return
            if (!ready()) { permission(); return }
            try {
                token = Vault.pack(fence)
                grantUriPermission(CLOCK, decisionUri, READ or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            } catch (_: Exception) { toast("无法安全保存位置，请重试"); return }
        }
        receiver?.send(RESULT_OK, Bundle().apply { putString("rule", token) })
        finish()
    }

    private fun <T> async(job: () -> T, render: (T) -> Unit) {
        val ticket = ++generation
        worker.execute {
            val result = runCatching(job)
            runOnUiThread {
                if (!isFinishing && !isDestroyed && generation == ticket) {
                    result.onSuccess(render).onFailure { toast("暂时无法获取位置，请稍后重试") }
                }
            }
        }
    }

    private fun locateNow(select: Boolean) {
        if (!allowed(ACCESS_FINE_LOCATION) || !getSystemService(LocationManager::class.java).isLocationEnabled) {
            permission()
            return
        }
        if (!select && rule() == null) return
        toast("正在定位…")
        async({ locate(12000) }) { l ->
            if (l == null) { toast("未获得可靠位置，请检查定位或重试"); return@async }
            if (select) {
                choose(Place("当前位置 · " + format(l.latitude, l.longitude), l.latitude, l.longitude))
                toast("已选中，定位精度约 ${l.accuracy.toInt()} 米")
            } else {
                val f = rule() ?: return@async
                val answer = if (f.decide(l) == LocationPolicy.Decision.WOULD_SKIP) "预计跳过本次" else "照常响铃"
                dialog = RuleDialog(
                    answer,
                    "距指定地点约 ${f.distance(l).toInt()} 米，定位精度约 ${l.accuracy.toInt()} 米。\n这次测试不会修改闹钟。",
                )
            }
        }
    }

    private fun choose(p: Place) {
        generation++
        place = p
        refresh()
    }

    private fun nativeMap() {
        generation++
        val map = Intent().setClassName("com.miui.securityadd", "com.miui.auto_task.MapSelectActivity")
        try {
            startActivityForResult(map, 702)
        } catch (_: Exception) {
            toast("此系统未开放小米地图，请使用当前位置或搜索地址")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 702 || resultCode != RESULT_OK || data == null) return
        runCatching {
            val lat = data.getDoubleExtra("latitude", Double.NaN)
            val lon = data.getDoubleExtra("longitude", Double.NaN)
            require(!(lat == 0.0 && lon == 0.0) && !(lat == -1.0 && lon == -1.0))
            val (north, east) = MapCoordinates.fromPicker(lat, lon)
            val name = data.getStringExtra("addressName")?.trim()?.take(100)
                ?.takeIf { it.isNotEmpty() } ?: format(north, east)
            choose(Place(name, north, east))
        }.onFailure { toast("地图未返回有效地点，已保留原设置") }
    }

    private fun search() {
        if (!Geocoder.isPresent()) { toast("系统没有地址服务，请用当前位置或输入坐标"); return }
        dialog = RuleDialog(
            "搜索地址", "关键词会提交给系统地址服务。", "搜索", "城市、街道或建筑名称",
        ) { query ->
            val q = query.trim()
            if (q.isEmpty()) return@RuleDialog false
            toast("正在搜索…")
            async({
                Geocoder(this, Locale.CHINA).getFromLocationName(q, 8).orEmpty()
                    .filter { it.hasLatitude() && it.hasLongitude() }
                    .map { Place((it.getAddressLine(0) ?: it.featureName ?: q).take(100), it.latitude, it.longitude) }
            }) { items ->
                if (items.isEmpty()) toast("没有匹配结果，请尝试更详细的地址")
                else dialog = RuleDialog("选择地点", choices = items, select = ::choose)
            }
            true
        }
    }

    private fun format(lat: Double, lon: Double) = String.format(Locale.US, "%.5f, %.5f", lat, lon)

    private fun coordinates() {
        dialog = RuleDialog(
            "输入 WGS-84 坐标", "请按纬度、经度的顺序输入。高德或百度地图坐标须先转换。",
            "确定", "纬度, 经度", place?.let { format(it.lat, it.lon) }.orEmpty(),
        ) { input ->
            val values = input.trim().split(Regex("[,，\\s]+"))
            val p = runCatching {
                require(values.size == 2)
                val a = values[0].toDouble()
                val b = values[1].toDouble()
                Place(format(a, b), a, b)
            }.getOrNull()
            if (p == null) toast("请检查纬度和经度") else choose(p)
            p != null
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("mode", mode?.name)
        out.putString("radius", radiusInput)
        place?.let {
            out.putString("place", it.name)
            out.putDouble("lat", it.lat)
            out.putDouble("lon", it.lon)
        }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
