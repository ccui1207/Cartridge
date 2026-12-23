package dev.cartridge.runtime

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import dev.cartridge.engine.NativeEngine

/**
 * Zero-root Android memory trim & thermal monitor. Pushes OS pressure events
 * straight into the native MemoryBudgetController without modifying MainActivity.
 */
internal class SystemPressureMonitor(private val app: Application) : ComponentCallbacks2 {
    private var registered = false

    fun start() {
        if (registered) return
        registered = true
        app.registerComponentCallbacks(this)
        pushThermalSample()
    }

    fun stop() {
        if (!registered) return
        registered = false
        runCatching { app.unregisterComponentCallbacks(this) }
    }

    fun pushThermalSample() {
        val status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val pm = app.getSystemService(PowerManager::class.java)
                pm?.currentThermalStatus ?: 0
            }.getOrDefault(0)
        } else {
            0
        }
        val batteryTempC = runCatching {
            val intent = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            if (tenths >= 0) tenths / 10f else -1f
        }.getOrDefault(-1f)
        runCatching { NativeEngine.updateThermalState(status, batteryTempC) }
    }

    override fun onTrimMemory(level: Int) {
        runCatching { NativeEngine.onTrimMemory(level) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Deprecated in Android API 34; mapped to TRIM_MEMORY_RUNNING_CRITICAL.")
    override fun onLowMemory() {
        runCatching { NativeEngine.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) }
    }
}
