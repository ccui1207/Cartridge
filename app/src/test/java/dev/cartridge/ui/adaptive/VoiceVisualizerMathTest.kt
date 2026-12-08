package dev.cartridge.ui.adaptive

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceVisualizerMathTest {
    @Test
    fun negativeExtremeIsSilence() {
        assertEquals(0f, normalizeRmsDb(-160f), 0f)
        assertEquals(0f, normalizeRmsDb(Float.NEGATIVE_INFINITY), 0f)
    }

    @Test
    fun silenceAtTheFloorIsZero() {
        assertEquals(0f, normalizeRmsDb(RmsDbFloor), 0f)
        assertEquals(0f, normalizeRmsDb(-60f), 0f)
    }

    @Test
    fun speechInsideTheWindowScalesLinearly() {
        assertEquals(0.5f, normalizeRmsDb(4f), 0.0001f)
        assertEquals(1f, normalizeRmsDb(RmsDbCeiling), 0f)
        assertEquals(1f, normalizeRmsDb(18f), 0f)
    }

    @Test
    fun nanAndInfinityAreSilence() {
        assertEquals(0f, normalizeRmsDb(Float.NaN), 0f)
        assertEquals(0f, normalizeRmsDb(Float.POSITIVE_INFINITY), 0f)
    }
}
