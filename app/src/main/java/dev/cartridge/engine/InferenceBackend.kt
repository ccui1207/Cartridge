package dev.cartridge.engine

import dev.cartridge.localized
enum class InferenceBackend(val wire: String, val shortLabel: String, val nativeId: Int) {
    CPU("CPU", "CPU", 0),
    VULKAN("VULKAN", "VK", 1),
    ;

    companion object {
        fun fromWire(value: String?): InferenceBackend {
            return entries.firstOrNull { it.wire.equals(value, ignoreCase = true) } ?: CPU
        }
    }
}

data class BackendBoot(
    val backend: InferenceBackend,
    val notice: String?,
)

val VulkanFallbackNotice: String get() = localized("检测到 Vulkan 驱动异常，已自动回退至 CPU 模式", "Vulkan driver error. Switched back to CPU.")

/**
 * A pending flag left behind means the last Vulkan load died inside the driver.
 * The next cold start stays on CPU and surfaces [VulkanFallbackNotice].
 */
fun bootInferenceBackend(saved: InferenceBackend, vulkanInitPending: Boolean): BackendBoot {
    if (!vulkanInitPending) return BackendBoot(saved, null)
    return BackendBoot(InferenceBackend.CPU, VulkanFallbackNotice)
}

/** The Vulkan segment is selectable only when the APK contains the backend and a GPU was found. */
fun vulkanOptionEnabled(buildHasVulkan: Boolean, deviceAvailable: Boolean): Boolean {
    return buildHasVulkan && deviceAvailable
}
