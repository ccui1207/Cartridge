package dev.cartridge.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelLibraryTest {
    private fun sha(seed: Char): String = seed.toString().repeat(64)

    private fun model(
        seed: Char = 'a',
        path: String = "/data/models/import-1/model.gguf",
        used: Long = 100L,
        cartridge: String? = null,
    ) = StoredModel(
        sha256 = sha(seed),
        path = path,
        label = "Model $seed",
        bytes = 1_000L,
        addedAt = 10L,
        lastUsedAt = used,
        lastCartridgeId = cartridge,
    )

    @Test
    fun decodeIgnoresBlankAndMalformedPayloads() {
        assertTrue(decodeModels("").isEmpty())
        assertTrue(decodeModels("not json").isEmpty())
        assertTrue(decodeModels("""{"sha256":"x"}""").isEmpty())
        assertTrue(decodeModels("[]").isEmpty())
    }

    @Test
    fun encodeThenDecodeKeepsEveryField() {
        val source = listOf(
            model(seed = 'b', used = 300L, cartridge = "notes"),
            model(seed = 'a', used = 100L),
        )

        val decoded = decodeModels(encodeModels(source))

        assertEquals(source, decoded)
    }

    @Test
    fun decodeDropsInvalidShaAndDuplicateEntries() {
        val raw = """
            [
              {"sha256": "${sha('a').uppercase()}", "path": "/p/first.gguf", "bytes": 5},
              {"sha256": "not-a-sha", "path": "/p/invalid.gguf"},
              {"sha256": "${sha('a')}", "path": "/p/duplicate.gguf", "bytes": 9}
            ]
        """.trimIndent()

        val decoded = decodeModels(raw)

        assertEquals(1, decoded.size)
        assertEquals(sha('a'), decoded.single().sha256)
        assertEquals("/p/first.gguf", decoded.single().path)
        assertEquals(5L, decoded.single().bytes)
    }

    @Test
    fun decodeFallsBackToTheFileNameForAMissingLabel() {
        val raw = """[{"sha256":"${sha('a')}","path":"/p/model.gguf"}]"""

        assertEquals("model.gguf", decodeModels(raw).single().label)
    }

    @Test
    fun upsertRefreshesTheSameModelAndKeepsItsHistory() {
        val first = model(used = 100L, cartridge = "notes")
        val moved = first.copy(path = "/data/models/import-2/model.gguf", lastUsedAt = 900L, label = "Renamed")

        val merged = upsertModel(upsertModel(emptyList(), first), moved).single()

        assertEquals("/data/models/import-2/model.gguf", merged.path)
        assertEquals("Renamed", merged.label)
        assertEquals(900L, merged.lastUsedAt)
        assertEquals("addedAt from the first record is kept", 10L, merged.addedAt)
        assertEquals("notes", merged.lastCartridgeId)
    }

    @Test
    fun upsertDropsAnotherModelThatPointedAtTheSamePath() {
        val old = model(seed = 'a', path = "/data/models/base.gguf")
        val replacement = model(seed = 'b', path = "/data/models/base.gguf", used = 500L)

        val merged = upsertModel(listOf(old), replacement)

        assertEquals(listOf(sha('b')), merged.map { it.sha256 })
    }

    @Test
    fun upsertOrdersByLastUse() {
        val older = model(seed = 'a', path = "/data/models/import-a/model.gguf", used = 100L)
        val newer = model(seed = 'b', path = "/data/models/import-b/model.gguf", used = 900L)

        val merged = upsertModel(upsertModel(emptyList(), older), newer)

        assertEquals(listOf(sha('b'), sha('a')), merged.map { it.sha256 })
    }

    @Test
    fun upsertKeepsTheRecordedCartridgeWhenTheNewEntryHasNone() {
        val first = model(cartridge = "notes")
        val reload = first.copy(lastUsedAt = 500L, lastCartridgeId = null)

        assertEquals("notes", upsertModel(listOf(first), reload).single().lastCartridgeId)
    }

    @Test
    fun withCartridgeOnlyTouchesTheMatchingModel() {
        val a = model(seed = 'a')
        val b = model(seed = 'b')

        val updated = withCartridge(listOf(a, b), sha('b').uppercase(), "summary")

        assertNull(updated[0].lastCartridgeId)
        assertEquals("summary", updated[1].lastCartridgeId)
        assertNull(withCartridge(listOf(a), sha('c'), "x").single().lastCartridgeId)
    }

    @Test
    fun dropModelRemovesOneEntry() {
        val a = model(seed = 'a')
        val b = model(seed = 'b')

        val left = dropModel(listOf(a, b), sha('a'))

        assertEquals(1, left.size)
        assertEquals(sha('b'), left.single().sha256)
        assertNull(left.firstOrNull { it.sha256 == sha('a') })
    }

    @Test
    fun availableModelsKeepsRecentOrderAndSkipsMissingFiles() {
        val newer = model(seed = 'a', path = "/models/a.gguf", used = 300L)
        val missing = model(seed = 'b', path = "/models/b.gguf", used = 200L)
        val older = model(seed = 'c', path = "/models/c.gguf", used = 100L)

        val available = availableModels(listOf(newer, missing, older)) { it != "/models/b.gguf" }

        assertEquals(listOf(sha('a'), sha('c')), available.map { it.sha256 })
        assertEquals(emptyList<StoredModel>(), availableModels(emptyList()) { true })
    }
}
