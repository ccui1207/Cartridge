package dev.cartridge.ui.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceMemoryAdvisorTest {
    @get:org.junit.Rule val language = dev.cartridge.ChineseLocaleRule()

    @Test
    fun gigabyteBoundariesForTextOnlyAndBasePlusMmproj() {
        intArrayOf(8, 12, 16).forEach { gigabytes ->
            val total = gigabytes * GIB
            listOf(0.0, 0.4).forEach { companionFraction ->
                assertBand(total, gigabytes, companionFraction, 0.45, atOrBelow = true, MemoryFitLevel.COMFORTABLE)
                assertBand(total, gigabytes, companionFraction, 0.45, atOrBelow = false, MemoryFitLevel.TIGHT)
                assertBand(total, gigabytes, companionFraction, 0.70, atOrBelow = true, MemoryFitLevel.TIGHT)
                assertBand(total, gigabytes, companionFraction, 0.70, atOrBelow = false, MemoryFitLevel.HEAVY)
            }
        }
    }

    @Test
    fun estimatedRamMbWinsOverByteEstimate() {
        val total = 8 * GIB
        val heavyPayload = payloadForRatio(total, 0.70, atOrBelow = false)
        assertEquals(2048L * MIB, DeviceMemoryAdvisor.workingSetBytes(2048, heavyPayload, heavyPayload))
        assertEquals(
            MemoryFitLevel.COMFORTABLE,
            DeviceMemoryAdvisor.classify(
                totalMemBytes = total,
                availMemBytes = 1L,
                estimatedRamMb = 1024,
                modelBytes = heavyPayload,
                companionBytes = heavyPayload,
            ),
        )

        val lightPayload = payloadForRatio(total, 0.45, atOrBelow = true)
        val fromBytes = DeviceMemoryAdvisor.workingSetBytes(0, 4 * GIB, 0)
        assertEquals((4.0 * GIB * 1.25).toLong() + 512L * MIB, fromBytes)
        assertEquals(
            MemoryFitLevel.HEAVY,
            DeviceMemoryAdvisor.classify(
                totalMemBytes = total,
                availMemBytes = total,
                estimatedRamMb = 7 * 1024,
                modelBytes = lightPayload,
                companionBytes = 0L,
            ),
        )
    }

    @Test
    fun nonPositiveTotalMemoryIsUnknown() {
        listOf(0L, -1L).forEach { total ->
            assertEquals(
                MemoryFitLevel.UNKNOWN,
                DeviceMemoryAdvisor.classify(
                    totalMemBytes = total,
                    availMemBytes = 4 * GIB,
                    estimatedRamMb = 2048,
                    modelBytes = 2 * GIB,
                    companionBytes = GIB,
                ),
            )
        }
    }

    @Test
    fun labelsAndRamSummary() {
        assertEquals("适配本机", DeviceMemoryAdvisor.label(MemoryFitLevel.COMFORTABLE))
        assertEquals("内存偏紧", DeviceMemoryAdvisor.label(MemoryFitLevel.TIGHT))
        assertEquals("内存可能不足", DeviceMemoryAdvisor.label(MemoryFitLevel.HEAVY))
        assertEquals("", DeviceMemoryAdvisor.label(MemoryFitLevel.UNKNOWN))
        assertEquals("RAM 12 GB", DeviceMemoryAdvisor.ramLabel(12L * GIB))
        assertNull(DeviceMemoryAdvisor.ramLabel(0L))
        assertNull(DeviceMemoryAdvisor.ramLabel(-1L))
    }

    private fun assertBand(
        total: Long,
        gigabytes: Int,
        companionFraction: Double,
        ratio: Double,
        atOrBelow: Boolean,
        expected: MemoryFitLevel,
    ) {
        val payload = payloadForRatio(total, ratio, atOrBelow)
        val companion = (payload * companionFraction).toLong()
        val model = payload - companion
        val actual = DeviceMemoryAdvisor.workingSetBytes(0, model, companion).toDouble() / total
        val level = DeviceMemoryAdvisor.classify(
            totalMemBytes = total,
            availMemBytes = total / 3,
            estimatedRamMb = 0,
            modelBytes = model,
            companionBytes = companion,
        )
        assertEquals("$gigabytes GB fraction=$companionFraction target=$ratio actual=$actual", expected, level)
        when (expected) {
            MemoryFitLevel.COMFORTABLE -> assertTrue(actual <= 0.45)
            MemoryFitLevel.TIGHT -> assertTrue(actual > 0.45 && actual <= 0.70)
            MemoryFitLevel.HEAVY -> assertTrue(actual > 0.70)
            MemoryFitLevel.UNKNOWN -> error("boundary case cannot be unknown")
        }
        assertTrue(kotlin.math.abs(actual - ratio) < 0.01)
    }

    private fun payloadForRatio(total: Long, ratio: Double, atOrBelow: Boolean): Long {
        val overhead = 512L * MIB
        var payload = (((total * ratio) - overhead) / 1.25).toLong().coerceAtLeast(0L)
        payload -= payload % 4L
        fun actual(candidate: Long) = DeviceMemoryAdvisor.workingSetBytes(0, candidate, 0).toDouble() / total
        if (atOrBelow) {
            while (payload > 0L && actual(payload) > ratio) payload -= 4L
        } else {
            var guard = 0
            while (actual(payload) <= ratio) {
                payload += 4L
                guard += 1
                if (guard > 1_000_000) error("working set did not cross $ratio")
            }
        }
        return payload
    }

    private companion object {
        const val MIB = 1024L * 1024L
        const val GIB = 1024L * MIB
    }
}
