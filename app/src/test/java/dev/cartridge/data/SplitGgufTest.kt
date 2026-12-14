package dev.cartridge.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitGgufTest {
    @Test
    fun localCopiesKeepDistinctShardNamesForLongModelIds() {
        val prefix = "component".repeat(15)
        val first = importFileName("$prefix-00001-of-00002.gguf")
        val second = importFileName("$prefix-00002-of-00002.gguf")
        assertTrue(first.length <= 80)
        assertEquals(listOf(first, second), completeSplitGroupNames(listOf(second, first)))
    }

    @Test
    fun documentDisplayNamesStayInsideImportDirectory() {
        assertEquals("base.gguf", importFileName(".."))
        assertEquals("model.gguf", importFileName("../a\\model.gguf"))
        assertEquals("base.gguf", importFileName("directory/"))
    }

    @Test
    fun parsesShardNames() {
        val name = parseSplitGgufName("Qwen3-30B-Q4_K_M-00002-of-00004.gguf")
        assertEquals(2, name?.index)
        assertEquals(4, name?.total)
        assertFalse(name!!.isFirst)

        assertEquals("Qwen3-30B-Q4_K_M", splitGroupPrefix("Qwen3-30B-Q4_K_M-00002-of-00004.gguf"))
        assertNull(parseSplitGgufName("plain-model.gguf"))
        assertNull(parseSplitGgufName("model-00005-of-00004.gguf"))
        assertTrue(isSplitGgufName("model-00001-of-00002.gguf"))
    }

    @Test
    fun acceptsOnlyACompleteGroupWithEveryIndex() {
        val names = completeSplitGroupNames(
            listOf("m-00001-of-00003.gguf", "m-00003-of-00003.gguf", "m-00002-of-00003.gguf"),
        )
        assertEquals(listOf("m-00001-of-00003.gguf", "m-00002-of-00003.gguf", "m-00003-of-00003.gguf"), names)

        assertNull(completeSplitGroupNames(listOf("m-00001-of-00003.gguf", "m-00002-of-00003.gguf")))
        assertNull(
            completeSplitGroupNames(
                listOf("m-00001-of-00002.gguf", "other-00002-of-00002.gguf"),
            ),
        )
        assertNull(completeSplitGroupNames(listOf("plain.gguf")))
    }

    @Test
    fun findsSiblingsOnlyWhenEveryShardExists() {
        val directory = File.createTempFile("split", ".dir").let { temp ->
            temp.delete()
            temp.mkdirs()
            temp
        }
        try {
            File(directory, "m-00001-of-00002.gguf").writeText("a")
            File(directory, "m-00002-of-00002.gguf").writeText("b")
            val siblings = splitSiblings(File(directory, "m-00001-of-00002.gguf"))
            assertEquals(2, siblings?.size)
            assertEquals("m-00002-of-00002.gguf", siblings?.get(1)?.name)

            File(directory, "m-00002-of-00002.gguf").delete()
            assertNull(splitSiblings(File(directory, "m-00001-of-00002.gguf")))
        } finally {
            directory.deleteRecursively()
        }
    }
}
