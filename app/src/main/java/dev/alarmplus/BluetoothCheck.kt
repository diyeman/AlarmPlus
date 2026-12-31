package dev.alarmplus

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// Query on a worker. Audio profiles require a proxy, unlike GATT.
@SuppressLint("MissingPermission")
internal fun Context.connection(address: String, timeout: Long): Boolean? = runCatching {
    if (!allowed(BLUETOOTH_CONNECT)) return null
    val manager = getSystemService(BluetoothManager::class.java) ?: return null
    val adapter = manager.adapter ?: return null
    when (adapter.state) {
        BluetoothAdapter.STATE_OFF -> return false
        BluetoothAdapter.STATE_ON -> Unit
        else -> return null
    }
    val device = adapter.getRemoteDevice(address)
    if (manager.getConnectedDevices(BluetoothProfile.GATT).contains(device)) return true
    val profiles = mutableListOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP, BluetoothProfile.HEARING_AID)
    if (Build.VERSION.SDK_INT >= 33) profiles.add(BluetoothProfile.LE_AUDIO)
    val active = profiles.filter {
        when (adapter.getProfileConnectionState(it)) {
            BluetoothProfile.STATE_CONNECTED -> true
            BluetoothProfile.STATE_DISCONNECTED -> false
            else -> return null
        }
    }
    val done = CountDownLatch(active.size)
    val found = AtomicBoolean()
    val failed = AtomicBoolean()
    val lock = Any()
    val registered = mutableSetOf<Int>()
    val open = mutableMapOf<Int, BluetoothProfile>()
    // Close every proxy we may still hold; also marks them stale so late callbacks close their own.
    fun closeAll() {
        val pending = synchronized(lock) {
            val snapshot = open.toList()
            open.clear()
            registered.clear()
            snapshot
        }
        for ((profile, proxy) in pending) runCatching { adapter.closeProfileProxy(profile, proxy) }
    }
    for (id in active) {
        synchronized(lock) { registered.add(id) }
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val current = synchronized(lock) {
                    if (registered.contains(profile)) {
                        open[profile] = proxy
                        true
                    } else {
                        false
                    }
                }
                try {
                    if (current && proxy.connectedDevices.contains(device)) found.set(true)
                } catch (_: Exception) {
                    failed.set(true)
                } finally {
                    val owned = synchronized(lock) { open.remove(profile) }
                    runCatching { adapter.closeProfileProxy(profile, owned ?: proxy) }
                    done.countDown()
                }
            }
            override fun onServiceDisconnected(profile: Int) { failed.set(true) }
        }
        if (!adapter.getProfileProxy(applicationContext, listener, id)) {
            synchronized(lock) { registered.remove(id) }
            closeAll()
            return null
        }
    }
    val complete = try {
        done.await(timeout, TimeUnit.MILLISECONDS)
    } finally {
        closeAll()
    }
    when {
        !allowed(BLUETOOTH_CONNECT) || adapter.state != BluetoothAdapter.STATE_ON -> null
        found.get() -> true
        !complete || failed.get() -> null
        else -> false
    }
}.getOrNull()
