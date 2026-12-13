package dev.cartridge.ui.catalog

import dev.cartridge.localized
enum class MemoryFitLevel {
    COMFORTABLE,
    TIGHT,
    HEAVY,
    UNKNOWN,
}

data class DeviceMemorySnapshot(
    val totalMemBytes: Long,
    val availMemBytes: Long,
)

object DeviceMemoryAdvisor {
    private const val MIB = 1024L * 1024L

    /**
     * Prefer a catalog RAM estimate when it is known. Otherwise scale the model and
     * companion files by 1.25 and add a 512 MB working-set overhead.
     */
    fun workingSetBytes(estimatedRamMb: Int, modelBytes: Long, companionBytes: Long): Long {
        if (estimatedRamMb > 0) return estimatedRamMb.toLong() * MIB
        val payload = modelBytes.coerceAtLeast(0L) + companionBytes.coerceAtLeast(0L)
        return (payload.toDouble() * 1.25).toLong() + 512L * MIB
    }

    @Suppress("UNUSED_PARAMETER")
    fun classify(
        totalMemBytes: Long,
        availMemBytes: Long,
        estimatedRamMb: Int,
        modelBytes: Long,
        companionBytes: Long,
    ): MemoryFitLevel {
        if (totalMemBytes <= 0L) return MemoryFitLevel.UNKNOWN
        val estimated = workingSetBytes(estimatedRamMb, modelBytes, companionBytes).coerceAtLeast(0L)
        val ratio = estimated.toDouble() / totalMemBytes.toDouble()
        return when {
            ratio <= 0.45 -> MemoryFitLevel.COMFORTABLE
            ratio <= 0.70 -> MemoryFitLevel.TIGHT
            else -> MemoryFitLevel.HEAVY
        }
    }

    fun label(level: MemoryFitLevel): String = when (level) {
        MemoryFitLevel.COMFORTABLE -> localized("适配本机", "Fits this device")
        MemoryFitLevel.TIGHT -> localized("内存偏紧", "Limited memory")
        MemoryFitLevel.HEAVY -> localized("内存可能不足", "May exceed device memory")
        MemoryFitLevel.UNKNOWN -> ""
    }

    /** Rounded device total, such as `RAM 12 GB`. Unknown totals omit the number. */
    fun ramLabel(totalMemBytes: Long): String? {
        if (totalMemBytes <= 0L) return null
        val rounded = kotlin.math.round(totalMemBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)).toInt()
        if (rounded <= 0) return null
        return "RAM $rounded GB"
    }
}
