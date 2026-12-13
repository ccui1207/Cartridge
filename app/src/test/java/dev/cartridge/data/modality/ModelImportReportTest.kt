package dev.cartridge.data.modality

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelImportReportTest {
    @get:org.junit.Rule val language = dev.cartridge.ChineseLocaleRule()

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
    fun olderGgufVersionsImportWithAWarning() {
        val report = buildImportReport("old.gguf", 1_000L, header(version = 2))

        assertTrue(report.canImport)
        assertTrue(report.warnings.any { it.contains("v2") })
    }

    @Test
    fun unsupportedGgufVersionsAreBlocked() {
        assertFalse(buildImportReport("v1.gguf", 1_000L, header(version = 1)).canImport)
        assertFalse(buildImportReport("v4.gguf", 1_000L, header(version = 4)).canImport)
        assertTrue(buildImportReport("v1.gguf", 1_000L, header(version = 1)).blocker!!.contains("v1"))
        assertTrue(buildImportReport("v4.gguf", 1_000L, header(version = 4)).blocker!!.contains("v4"))
    }

    @Test
    fun splitModelsNeedTheWholeGroup() {
        assertFalse(buildImportReport("a.gguf", 1_000L, header(splitCount = 4)).canImport)
        assertFalse(buildImportReport("model-00001-of-00004.gguf", 1_000L, header()).canImport)
        val complete = buildImportReport("model-00001-of-00004.gguf", 4_000L, header(splitCount = 4), shards = 4)
        assertTrue(complete.canImport)
        assertTrue(complete.warnings.any { it.contains("分片") })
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
