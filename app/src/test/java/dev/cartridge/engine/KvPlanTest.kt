package dev.cartridge.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KvPlanTest {
    @Test
    fun commonPrefixStopsAtTheFirstFork() {
        assertEquals(3, commonPrefixLength(listOf(1, 2, 3, 4), listOf(1, 2, 3, 9)))
        assertEquals(4, commonPrefixLength(listOf(1, 2, 3, 4), listOf(1, 2, 3, 4, 5)))
        assertEquals(0, commonPrefixLength(emptyList(), listOf(1)))
        assertEquals(0, commonPrefixLength(listOf(7, 8), listOf(1, 8)))
    }

    @Test
    fun forkTrimKeepsTheSharedPrefixOnly() {
        assertEquals(3, forkTrimStart(3, 6))
        assertNull(forkTrimStart(6, 6))
        assertNull(forkTrimStart(4, 4))
    }

    @Test
    fun windowDropsTheOldestTurnsAfterTheSystemPrefix() {
        val discard = windowDiscard(promptLength = 1900, nKeep = 10, nCtx = 2048)
        assertEquals(108, discard)
        val shift = windowShift(10, discard)
        assertEquals(10, shift.removeStart)
        assertEquals(118, shift.removeEnd)
        assertEquals(118, shift.shiftStart)
        assertEquals(-108, shift.delta)
    }

    @Test
    fun shortPromptDoesNotMovePositions() {
        assertEquals(0, windowDiscard(promptLength = 400, nKeep = 12, nCtx = 2048))
    }

    @Test
    fun windowReportsWhenTheKeptPrefixCannotFit() {
        assertEquals(-1, windowDiscard(promptLength = 101, nKeep = 100, nCtx = 200, reserve = 256))
    }

    @Test
    fun reuseAfterWindowMatchesTheShiftedTail() {
        assertEquals(80, reuseAfterWindow(prefixLength = 100, nKeep = 10, nDiscard = 20))
        assertEquals(10, reuseAfterWindow(prefixLength = 15, nKeep = 10, nDiscard = 20))
        assertEquals(5, reuseAfterWindow(prefixLength = 5, nKeep = 10, nDiscard = 20))
        assertEquals(40, reuseAfterWindow(prefixLength = 40, nKeep = 8, nDiscard = 0))
    }

    @Test
    fun sessionCartridgeImageAndCancelForceAFullReset() {
        assertFalse(shouldResetKv(sessionId = 4, activeSessionId = 4, cartridgeChanged = false, hasImage = false, cancelled = false))
        assertTrue(shouldResetKv(sessionId = 5, activeSessionId = 4, cartridgeChanged = false, hasImage = false, cancelled = false))
        assertTrue(shouldResetKv(sessionId = -1, activeSessionId = 4, cartridgeChanged = false, hasImage = false, cancelled = false))
        assertTrue(shouldResetKv(sessionId = 4, activeSessionId = 4, cartridgeChanged = true, hasImage = false, cancelled = false))
        assertTrue(shouldResetKv(sessionId = 4, activeSessionId = 4, cartridgeChanged = false, hasImage = true, cancelled = false))
        assertTrue(shouldResetKv(sessionId = 4, activeSessionId = 4, cartridgeChanged = false, hasImage = false, cancelled = true))
    }
}

class ThreadCountTest {
    @Test
    fun snapsOntoEvenChoicesAndPrefersBigCores() {
        assertEquals(4, snapThreadCount(5))
        assertEquals(6, snapThreadCount(6))
        assertEquals(8, snapThreadCount(12))
        assertEquals(4, defaultThreadCount(8))
        assertEquals(6, defaultThreadCount(16))
        assertEquals(2, defaultThreadCount(1))
        assertEquals(4, defaultThreadCount(0))
    }
}
