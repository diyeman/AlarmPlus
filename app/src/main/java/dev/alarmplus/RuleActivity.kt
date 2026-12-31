package dev.alarmplus

import android.Manifest.permission.*
import android.annotation.SuppressLint
import android.content.Intent
import android.location.Geocoder
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ResultReceiver
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import java.util.Locale
import java.util.concurrent.Executors

class RuleActivity : ComponentActivity(), RuleScreen.Listener {
    private val worker = Executors.newFixedThreadPool(2)
    private var place: Place? = null
    private var mode: LocationPolicy.Mode? = null
    private var btMode: Boolean? = null
    private var device: Pair<String, String>? = null
    private var devices = emptyList<Pair<String, String>>()
    private var radiusInput = LocationPolicy.DEFAULT_RADIUS.toString()
    private var permissionText = ""
    private var statusText = ""
    private var alarmId = -1
    private var receiver: ResultReceiver? = null
    private var generation = 0
    private lateinit var ui: RuleScreen
    private var logUi: RingLogScreen? = null

    private val locationPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refresh() }

    private val bluetoothPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (btMode == null) return@registerForActivityResult
        if (allowed(BLUETOOTH_CONNECT)) loadDevices()
        else ui.showDialog(RuleDialog("需要附近设备权限", "请在应用权限中允许访问附近设备。", "去设置") {
            openAppSettings()
            true
        })
    }

    private val mapPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        runCatching {
            val lat = data.getDoubleExtra(Target.Extra.LATITUDE, Double.NaN)
            val lon = data.getDoubleExtra(Target.Extra.LONGITUDE, Double.NaN)
            require(!(lat == 0.0 && lon == 0.0) && !(lat == -1.0 && lon == -1.0))
            val (north, east) = MapCoordinates.fromPicker(lat, lon)
            val name = data.getStringExtra(Target.Extra.ADDRESS_NAME)?.trim()?.take(100)
                ?.takeIf { it.isNotEmpty() } ?: format(north, east)
            choose(Place(name, north, east))
        }.onFailure { toast("地图未返回有效地点，已保留原设置") }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (callingPackage != Target.CLOCK) { finish(); return }
        receiver = replyReceiver(intent)
        if (receiver == null) { finish(); return }
        alarmId = intent.getIntExtra(Target.Extra.ALARM_ID, -1)
        val initial = intent.getStringExtra(Target.Extra.RULE)?.let { runCatching { Vault.unpack(it) }.getOrNull() }
        mode = initial?.fence?.mode
        btMode = initial?.bluetooth?.ringWhenConnected
        device = initial?.bluetooth?.let { it.address to it.name }
        place = initial?.fence?.place
        if (state != null) {
            btMode = state.getString("bt")?.toBoolean()
            device = state.getString("device")?.let { it to (state.getString("name") ?: it) }
            mode = state.getString("mode")?.let(LocationPolicy.Mode::valueOf)
            place = state.getString("place")?.let { Place(it, state.getDouble("lat"), state.getDouble("lon")) }
        }
        radiusInput = state?.getString("radius") ?: (initial?.fence?.radius ?: LocationPolicy.DEFAULT_RADIUS).toString()
        enableEdgeToEdge()
        ui = RuleScreen(this, this)
        setContentView(ui.view)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (logUi != null) closeLogs() else finish()
            }
        })
        refresh()
        if (initial == null && intent.hasExtra(Target.Extra.RULE) && state == null) toast("原规则已失效，请重新选择地点")
    }

    override fun onMode(mode: LocationPolicy.Mode?) {
        this.mode = mode
        refreshUi()
    }

    override fun onRadius(value: String) {
        radiusInput = value
    }

    override fun onBluetooth(mode: Boolean?) {
        btMode = mode
        devices = emptyList()
        refreshUi()
        if (mode != null && device == null) loadDevices()
    }

    override fun onLoadDevices() = loadDevices()

    override fun onDevice(device: Pair<String, String>) {
        this.device = device
        devices = emptyList()
        refreshUi()
    }

    override fun onComplete() = complete()

    override fun onCancel() = finish()

    override fun onMap() = nativeMap()

    override fun onCurrentPlace() = locateNow()

    override fun onSearch() = search()

    override fun onCoordinates() = coordinates()

    override fun onPermission() = permission()

    override fun onTest() = testConditions()

    override fun onLogs() = openLogs()

    private fun refreshUi() {
        ui.render(
            RuleScreenState(
                mode, place, radiusInput, permissionText, statusText,
                btMode, device, devices,
            )
        )
    }

    private fun openLogs() {
        val target = alarmId
        worker.execute {
            val entries = runCatching { RingLog.load(applicationContext, target) }.getOrDefault(emptyList())
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    logUi = RingLogScreen(this, ::closeLogs).also {
                        it.render(entries)
                        setContentView(it.view)
                    }
                }
            }
        }
    }

    private fun closeLogs() {
        logUi = null
        setContentView(ui.view)
    }

    @Suppress("DEPRECATION")
    private fun replyReceiver(intent: Intent): ResultReceiver? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Target.Extra.REPLY, ResultReceiver::class.java)
        else intent.getParcelableExtra(Target.Extra.REPLY)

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
        refreshUi()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun permission() {
        when {
            !allowed(ACCESS_FINE_LOCATION) && !getPreferences(0).getBoolean("asked", false) -> {
                getPreferences(0).edit().putBoolean("asked", true).apply()
                locationPermissions.launch(arrayOf(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION))
            }
            !getSystemService(LocationManager::class.java).isLocationEnabled ->
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            else -> ui.showDialog(RuleDialog(
                "允许闹钟增强使用位置",
                "在应用权限中打开「位置信息」，选择「始终允许」和「精确位置」。未授权时不会自动跳过闹钟。",
                "去设置",
            ) {
                openAppSettings()
                true
            })
        }
    }

    private fun rule(): Fence? {
        val p = place ?: run { toast("请先选择地点"); return null }
        val r = RuleInput.parseRadius(radiusInput)
        if (r == null) { toast("请输入 ${LocationPolicy.MIN_RADIUS} 至 50000 米的半径"); return null }
        return Fence(p, mode ?: return null, r)
    }

    @SuppressLint("MissingPermission")
    private fun loadDevices() {
        devices = emptyList()
        refreshUi()
        if (!allowed(BLUETOOTH_CONNECT)) {
            bluetoothPermission.launch(BLUETOOTH_CONNECT)
            return
        }
        val adapter = getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
        devices = runCatching {
            if (adapter == null || !adapter.isEnabled) { toast("请先打开蓝牙"); return }
            adapter.bondedDevices.map { it.address to (it.name ?: it.address) }.sortedBy { it.second }
        }.getOrElse { toast("无法读取已配对设备"); return }
        refreshUi()
        if (devices.isEmpty()) toast("请先在系统蓝牙设置中配对设备")
    }

    private fun conditions(): Conditions? {
        val fence = if (mode != null) rule() ?: return null else null
        val bt = btMode?.let {
            val selected = device
            if (selected == null || !allowed(BLUETOOTH_CONNECT)) { loadDevices(); return null }
            BluetoothRule(selected.first, selected.second, it)
        }
        return Conditions(fence, bt)
    }

    private fun testConditions() {
        val config = conditions() ?: return
        toast("正在检查响铃条件…")
        async({
            val location = config.fence?.let { locate(12000) }
            val connected = config.bluetooth?.let { connection(it.address, 1200L) }
            location to connected
        }) { (location, connected) ->
            val skip = config.decide(location, connected) == LocationPolicy.Decision.WOULD_SKIP
            val detail = listOfNotNull(
                config.fence?.let { if (location == null) "位置未知" else
                    "距离约 ${it.distance(location).toInt()} 米，精度约 ${location.accuracy.toInt()} 米" },
                config.bluetooth?.let { it.name + when (connected) {
                    true -> " 已连接"
                    false -> " 未连接"
                    null -> " 状态未知"
                } }
            ).joinToString("\n")
            ui.showDialog(RuleDialog(if (skip) "预计跳过本次" else "照常响铃", detail))
        }
    }

    private fun complete() {
        var token: String? = null
        if (mode != null || btMode != null) {
            val config = conditions() ?: return
            if (config.fence != null && !ready()) { permission(); return }
            try {
                token = Vault.pack(config)
                grantUriPermission(Target.CLOCK, Target.decisionUri,
                    Target.READ or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            } catch (_: Exception) { toast("无法安全保存条件，请重试"); return }
        }
        receiver?.send(RESULT_OK, Bundle().apply { putString(Target.Extra.RULE, token) })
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

    private fun locateNow() {
        if (!allowed(ACCESS_FINE_LOCATION) || !getSystemService(LocationManager::class.java).isLocationEnabled) {
            permission()
            return
        }

        toast("正在定位…")
        async({ locate(12000) }) { l ->
            if (l == null) { toast("未获得可靠位置，请检查定位或重试"); return@async }

            choose(Place("当前位置 · " + format(l.latitude, l.longitude), l.latitude, l.longitude))
            toast("已选中，定位精度约 ${l.accuracy.toInt()} 米")
        }
    }

    private fun choose(p: Place) {
        generation++
        place = p
        refresh()
    }

    private fun nativeMap() {
        generation++
        val map = Intent().setClassName(Target.MAP_PACKAGE, Target.MAP_ACTIVITY)
        try {
            mapPicker.launch(map)
        } catch (_: Exception) {
            toast("此系统未开放小米地图，请使用当前位置或搜索地址")
        }
    }

    private fun search() {
        if (!Geocoder.isPresent()) { toast("系统没有地址服务，请用当前位置或输入坐标"); return }
        ui.showDialog(RuleDialog(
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
                else ui.showDialog(RuleDialog("选择地点", choices = items, select = ::choose))
            }
            true
        })
    }

    private fun format(lat: Double, lon: Double) = RuleInput.formatCoordinates(lat, lon)

    private fun coordinates() {
        ui.showDialog(RuleDialog(
            "输入 WGS-84 坐标", "请按纬度、经度的顺序输入。高德或百度地图坐标须先转换。",
            "确定", "纬度, 经度", place?.let { format(it.lat, it.lon) }.orEmpty(),
        ) { input ->
            val p = RuleInput.parseCoordinates(input)
            if (p == null) toast("请检查纬度和经度") else choose(p)
            p != null
        })
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("bt", btMode?.toString())
        out.putString("device", device?.first)
        out.putString("name", device?.second)
        out.putString("mode", mode?.name)
        out.putString("radius", radiusInput)
        place?.let {
            out.putString("place", it.name)
            out.putDouble("lat", it.lat)
            out.putDouble("lon", it.lon)
        }
    }

    override fun onDestroy() {
        if (::ui.isInitialized) ui.dismissDialog()
        worker.shutdownNow()
        super.onDestroy()
    }
}
