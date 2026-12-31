package dev.alarmplus

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class Place(val name: String, val lat: Double, val lon: Double) {
    init {
        require(lat in -90.0..90.0 && lon in -180.0..180.0 && name.isNotBlank())
    }
}

internal data class BluetoothRule(val address: String, val name: String, val ringWhenConnected: Boolean)

internal data class Conditions(val fence: Fence?, val bluetooth: BluetoothRule?) {
    init { require(fence != null || bluetooth != null) }

    fun decide(location: Location?, connected: Boolean?) = LocationPolicy.combine(
        if (location != null && fence != null) fence.decide(location) else LocationPolicy.Decision.RING,
        bluetooth?.ringWhenConnected, connected)
}

internal data class Fence(val place: Place, val mode: LocationPolicy.Mode, val radius: Int) {
    init { require(radius in LocationPolicy.MIN_RADIUS..LocationPolicy.MAX_RADIUS) }

    fun distance(location: Location): Double {
        val out = FloatArray(1)
        Location.distanceBetween(place.lat, place.lon, location.latitude, location.longitude, out)
        return out[0].toDouble()
    }

    fun decide(location: Location) =
        LocationPolicy.decide(LocationPolicy.Rule(mode, radius.toDouble()),
            LocationPolicy.Fix(distance(location), location.accuracy.toDouble(), age(location)))
}

// The clock retains only an opaque rule. Drafts disappear when the editor is cancelled.
internal object Vault {
    private const val alias = "alarmplus_places_v1"

    @Synchronized private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or
                KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun pack(rule: Conditions): String {
        val json = JSONObject()
        rule.fence?.let { f ->
            json.put("name", f.place.name).put("lat", f.place.lat)
                .put("lon", f.place.lon).put("mode", f.mode.name).put("radius", f.radius)
        }
        rule.bluetooth?.let { json.put("btAddress", it.address).put("btName", it.name)
            .put("btRingConnected", it.ringWhenConnected) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(json.toString().toByteArray())
        return ConditionText.label(rule) + "|" + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun unpack(token: String): Conditions {
        require(token.length in 32..4096)
        val bytes = Base64.decode(token.substringAfter('|'), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val json = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        val bluetooth = if (json.has("btAddress")) BluetoothRule(json.getString("btAddress"),
            json.optString("btName", "蓝牙设备"), json.optBoolean("btRingConnected", true)) else null
        val fence = if (json.has("mode")) Fence(Place(json.getString("name"), json.getDouble("lat"), json.getDouble("lon")),
            LocationPolicy.Mode.valueOf(json.getString("mode")), json.getInt("radius")) else null
        return Conditions(fence, bluetooth)
    }
}



internal fun Context.allowed(permission: String) =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

internal fun Context.ready() = allowed(Manifest.permission.ACCESS_FINE_LOCATION) &&
    allowed(Manifest.permission.ACCESS_BACKGROUND_LOCATION) &&
    getSystemService(LocationManager::class.java).isLocationEnabled


internal fun age(l: Location) =
    (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000L

/** Runs on a worker thread only. No subscriptions remain after the deadline. */
internal fun Context.locate(waitMs: Long): Location? {
    val manager = getSystemService(LocationManager::class.java)
    if (!manager.isLocationEnabled || !allowed(Manifest.permission.ACCESS_FINE_LOCATION)) return null
    val candidates = mutableListOf<Location>()
    val signal = CancellationSignal()
    val done = CountDownLatch(1)
    fun collect(l: Location?) {
        if (l == null || !l.hasAccuracy() || l.isMock || age(l) !in 0..120000L ||
            l.accuracy <= 0 || l.accuracy > 100) return
        synchronized(candidates) { candidates.add(l) }
        if (age(l) < 15000 && l.accuracy <= 40) done.countDown()
    }
    try {
        for (source in listOf("fused", "network", "gps")) {
            runCatching {
                if (manager.isProviderEnabled(source)) {
                    collect(manager.getLastKnownLocation(source))
                    if (done.count != 0L) manager.getCurrentLocation(source, signal,
                        mainExecutor) { collect(it) }
                }
            }
        }
        done.await(waitMs, TimeUnit.MILLISECONDS)
    } finally {
        signal.cancel()
    }
    return synchronized(candidates) {
        candidates.filter { age(it) in 0..120000L }
            .minByOrNull { LocationPolicy.fixScore(it.accuracy.toDouble(), age(it)) }
    }
}
