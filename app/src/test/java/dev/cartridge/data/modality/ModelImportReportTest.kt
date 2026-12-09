package dev.cartridge.data.modality

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelImportReportTest {
    private fun header(
        valid: Boolean = true,
        version: Int = 3,
        architecture: String? = "qwen2",
        hasChatTemplate: Boolean = true,
        contextLength: Int? = 4096,
        splitCount: Int? = null,
    ) = GgufHeader(
        valid = valid,
        version = version,
        architecture = architecture,
        hasChatTemplate = hasChatTemplate,
        contextLength = contextLength,
        splitCount = splitCount,
    )

    @Test
    fun aHealthyModelImportsWithoutWarnings() {
        val report = buildImportReport("qwen.gguf", 2L * 1024 * 1024 * 1024, header())

        assertTrue(report.canImport)
        assertNull(report.blocker)
        assertTrue(report.warnings.isEmpty())
        assertEquals("qwen2", report.architecture)
        assertEquals(4096, report.contextLength)
    }

    @Test
    fun aMissingTemplateIsReportedButAllowed() {
        val report = buildImportReport("custom.gguf", 1_000L, header(hasChatTemplate = false))

        assertTrue(report.canImport)
        assertTrue(report.warnings.any { it.contains("对话模板") })
    }

    @Test
    fun olderGgufVersionsAreBlockedForNow() {
        val report = buildImportReport("old.gguf", 1_000L, header(version = 2))

        assertFalse(report.canImport)
        assertTrue(report.blocker!!.contains("v2"))
    }

    @Test
    fun splitModelsAreBlockedByHeaderOrName() {
        assertTrue(
            !buildImportReport("a.gguf", 1_000L, header(splitCount = 4)).canImport,
        )
        assertTrue(
            !buildImportReport("model-00001-of-00004.gguf", 1_000L, header()).canImport,
        )
        assertTrue(buildImportReport("a.gguf", 1_000L, header()).canImport)
    }

    @Test
    fun invalidFilesAreBlocked() {
        assertFalse(buildImportReport("x.gguf", 10L, null).canImport)
        assertFalse(buildImportReport("x.gguf", 10L, GgufHeader(false, version = 0)).canImport)
        assertTrue(buildImportReport("x.gguf", 10L, GgufHeader(false, version = 0)).blocker!!.contains("不是有效"))
    }

    @Test
    fun largeModelsAndMissingContextWarn() {
        val report = buildImportReport(
            "huge.gguf",
            7L * 1024 * 1024 * 1024,
            header(contextLength = null),
        )

        assertTrue(report.canImport)
        assertTrue(report.warnings.any { it.contains("较大") })
        assertTrue(report.warnings.any { it.contains("上下文") })
    }

    @Test
    fun multimodalModelsMentionTheProjector() {
        val report = buildImportReport(
            "vl.gguf",
            1_000L,
            header().copy(hasVisionEncoder = true),
        )

        assertTrue(report.warnings.any { it.contains("mmproj") })
    }
}
