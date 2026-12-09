package dev.cartridge.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTuningTest {
    private fun sha(seed: Char): String = seed.toString().repeat(64)

    @Test
    fun encodeThenDecodeKeepsEveryField() {
        val tuning = ModelTuning(
            template = "llama3",
            contextTokens = 4096,
            temperature = 0.6f,
            topP = 0.9f,
            topK = 20,
            maxTokens = 768,
            stop = listOf("<|eot_id|>", "\nUser:"),
        )

        val decoded = decodeTunings(encodeTunings(mapOf(sha('a') to tuning)))

        assertEquals(tuning, decoded[sha('a')])
    }

    @Test
    fun automaticEntriesAreNotStored() {
        val encoded = encodeTunings(mapOf(sha('a') to ModelTuning(), sha('b') to ModelTuning(template = "gemma")))
        val decoded = decodeTunings(encoded)

        assertEquals(setOf(sha('b')), decoded.keys)
    }

    @Test
    fun decodeSkipsMalformedEntriesAndOutOfRangeValues() {
        val raw = """
            {
              "not-a-sha": {"template":"llama3"},
              "${sha('a')}": {"template":"chatml","context":12,"temperature":9,"topP":0,"topK":-1,"maxTokens":0},
              "${sha('b')}": {"template":"gemma","context":4096,"temperature":0.7,"topP":0.9,"topK":40,"maxTokens":512}
            }
        """.trimIndent()

        val decoded = decodeTunings(raw)

        assertEquals(setOf(sha('a'), sha('b')), decoded.keys)
        val a = decoded.getValue(sha('a'))
        assertEquals("chatml", a.template)
        assertNull(a.contextTokens)
        assertNull(a.temperature)
        assertNull(a.topP)
        assertNull(a.topK)
        assertNull(a.maxTokens)
        assertEquals(4096, decoded.getValue(sha('b')).contextTokens)
    }

    @Test
    fun updateTuningRemovesAnEntryThatBecomesAutomatic() {
        val withTemplate = updateTuning(emptyMap(), sha('a')) { it.copy(template = "llama3") }
        assertEquals("llama3", withTemplate.getValue(sha('a')).template)

        val automatic = updateTuning(withTemplate, sha('a')) { it.copy(template = null) }
        assertTrue(automatic.isEmpty())
    }

    @Test
    fun updateTuningIgnoresInvalidSha() {
        val unchanged = updateTuning(emptyMap(), "nope") { it.copy(template = "llama3") }
        assertTrue(unchanged.isEmpty())
    }
}
