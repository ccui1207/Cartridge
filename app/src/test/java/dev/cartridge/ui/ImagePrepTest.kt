package dev.cartridge.ui

import dev.cartridge.data.decodeSampleSize
import dev.cartridge.data.scaledSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ImagePrepTest {
    @Test
    fun longEdgeStopsAt672() {
        assertEquals(672 to 448, scaledSize(1344, 896))
        assertEquals(300 to 200, scaledSize(300, 200))
        assertEquals(672 to 672, scaledSize(2000, 2000))
    }

    @Test
    fun sampleSizeKeepsTheFirstDecodeNearTheLimit() {
        assertEquals(1, decodeSampleSize(672, 400))
        assertEquals(2, decodeSampleSize(2000, 1000))
        assertEquals(4, decodeSampleSize(4000, 3000))
    }
}
