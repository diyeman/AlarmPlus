package dev.alarmplus

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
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

internal const val CLOCK = "com.android.deskclock"
internal const val MODULE = "dev.alarmplus"
internal const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
internal val decisionUri: Uri get() = Uri.parse("content://dev.alarmplus.decision/check")

internal data class Place(val name: String, val lat: Double, val lon: Double) {
    init {
        require(lat in -90.0..90.0 && lon in -180.0..180.0 && name.isNotBlank())
    }
}

internal data class Fence(val place: Place, val mode: LocationPolicy.Mode, val radius: Int) {
    init { require(radius in 50..50000) }

    fun distance(location: Location): Double {
        val out = FloatArray(1)
        Location.distanceBetween(place.lat, place.lon, location.latitude, location.longitude, out)
        return out[0].toDouble()
    }

    fun decide(location: Location): LocationPolicy.Decision =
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

    fun pack(f: Fence): String {
        val json = JSONObject().put("name", f.place.name).put("lat", f.place.lat)
            .put("lon", f.place.lon).put("mode", f.mode.name).put("radius", f.radius)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(json.toString().toByteArray())
        val label = if (f.mode == LocationPolicy.Mode.INSIDE_ONLY) "范围内" else "范围外"
        return "$label · ${f.radius} 米|" + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun unpack(token: String): Fence {
        require(token.length in 32..4096)
        val bytes = Base64.decode(token.substringAfter('|'), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val json = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        return Fence(Place(json.getString("name"), json.getDouble("lat"), json.getDouble("lon")),
            LocationPolicy.Mode.valueOf(json.getString("mode")), json.getInt("radius"))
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
        candidates.filter { age(it) in 0..120000L }.maxByOrNull { it.elapsedRealtimeNanos }
    }
}
