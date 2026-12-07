package dev.cartridge.cartridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CartridgeNamesTest {
    @Test
    fun blankNameRestoresTheManifestName() {
        assertNull(normalizeCustomName("   "))
        assertEquals("JSON", displayName(null, "JSON"))
        assertEquals("JSON", displayName("  ", "JSON"))
    }

    @Test
    fun customNameRoundTripsAndFallsBackWhenMissing() {
        val stored = encodeCartridgeNames(mapOf("json" to "  结构化  ", "bad id" to "nope", "" to "x"))
        val names = decodeCartridgeNames(stored)

        assertEquals(mapOf("json" to "结构化"), names)
        assertEquals("结构化", displayName(names["json"], "JSON"))
        assertEquals("Style", displayName(names["style"], "Style"))
    }

    @Test
    fun corruptNameFileDoesNotHideManifestNames() {
        assertEquals(emptyMap<String, String>(), decodeCartridgeNames("{"))
        assertEquals(emptyMap<String, String>(), decodeCartridgeNames("[1]"))
        assertEquals("JSON", displayName(decodeCartridgeNames("{")["json"], "JSON"))
    }
}
