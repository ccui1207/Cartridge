package dev.cartridge.ui.catalog

import android.app.ActivityManager
import android.content.Context

internal fun readDeviceMemory(context: Context): DeviceMemorySnapshot {
    val manager = context.getSystemService(ActivityManager::class.java)
        ?: return DeviceMemorySnapshot(totalMemBytes = 0L, availMemBytes = 0L)
    val info = ActivityManager.MemoryInfo()
    manager.getMemoryInfo(info)
    return DeviceMemorySnapshot(totalMemBytes = info.totalMem, availMemBytes = info.availMem)
}
