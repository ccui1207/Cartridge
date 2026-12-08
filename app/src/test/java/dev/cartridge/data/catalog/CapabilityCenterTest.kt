package dev.cartridge.data.catalog

import dev.cartridge.data.DownloadStatus
import dev.cartridge.data.modality.ModelModality
import dev.cartridge.data.DownloadTransport
import dev.cartridge.data.DownloadStream
import dev.cartridge.data.mirrorFailureCanRetry
import dev.cartridge.data.runMirroredDownload
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityCenterTest {
    private val q4km = Artifact(
        id = "q4km",
        type = ArtifactType.BASE_MODEL,
        displayName = "Qwen",
        fileName = "q4km.gguf",
        sizeBytes = 100,
        sha256 = "aa".repeat(32),
        quantization = "Q4_K_M",
        mirrors = listOf(DownloadMirror(MirrorSource.HUGGINGFACE, "https://example.com/q4km")),
    )
    private val q4 = q4km.copy(
        id = "q4",
        fileName = "q4.gguf",
        sha256 = "bb".repeat(32),
        quantization = "Q4_0",
        sizeBytes = 80,
    )
    private val lora = Artifact(
        id = "lora",
        type = ArtifactType.CARTRIDGE,
        displayName = "JSON",
        fileName = "json.cartridge",
        sizeBytes = 20,
        sha256 = "cc".repeat(32),
        quantization = "LoRA",
        mirrors = listOf(DownloadMirror(MirrorSource.HUGGINGFACE, "https://example.com/json")),
    )
    private val dedicated = Artifact(
        id = "dedicated",
        type = ArtifactType.BASE_MODEL,
        displayName = "Math",
        fileName = "math.gguf",
        sizeBytes = 50,
        sha256 = "dd".repeat(32),
        quantization = "Q4_K_M",
        mirrors = emptyList(),
    )
    private val artifacts = listOf(q4km, q4, lora, dedicated)
    private val shared = Capability(
        id = "json",
        title = "结构化提取",
        subtitle = "JSON",
        category = "效率",
        baseArtifactId = "q4km",
        cartridgeArtifactId = "lora",
    )
    private val otherQuant = shared.copy(id = "other", baseArtifactId = "q4", cartridgeArtifactId = null)
    private val standalone = Capability(
        id = "math",
        title = "小学数学",
        subtitle = "专用基座",
        category = "学习",
        baseArtifactId = "dedicated",
    )

    @Test
    fun resolveReusesASharedBaseAndIsolatesADifferentQuant() {
        val root = tempRoot()
        val registry = LocalArtifactRegistry()
        val base = artifactFile(root, q4km)
        base.parentFile?.mkdirs()
        base.writeText("base")
        registry.scan(root, artifacts)

        val sharedPlan = resolve(shared, artifacts, registry)
        assertEquals(CapabilityInstallStatus.PARTIAL_REUSE, sharedPlan.status)
        assertEquals(listOf("q4km"), sharedPlan.reusedArtifacts.map { it.id })
        assertEquals(listOf("lora"), sharedPlan.missingArtifacts.map { it.id })
        assertEquals(20L, sharedPlan.totalDownloadBytes)

        val quantPlan = resolve(otherQuant, artifacts, registry)
        assertEquals(CapabilityInstallStatus.NOT_INSTALLED, quantPlan.status)
        assertTrue(quantPlan.reusedArtifacts.isEmpty())
        assertEquals("q4", quantPlan.missingArtifacts.single().id)

        val full = resolve(standalone, artifacts, LocalArtifactRegistry())
        assertEquals(CapabilityInstallStatus.NOT_INSTALLED, full.status)
        assertEquals(50L, full.totalDownloadBytes)
        assertEquals(listOf("dedicated"), full.requiredArtifacts.map { it.id })
        root.deleteRecursively()
    }

    @Test
    fun switchModeFollowsTheLoadedBaseHash() {
        assertEquals(SwitchMode.HOT_SWAP, determineSwitchMode(shared, artifacts, q4km.sha256))
        assertEquals(SwitchMode.BASE_RELOAD, determineSwitchMode(otherQuant, artifacts, q4km.sha256))
        assertEquals(SwitchMode.BASE_RELOAD, determineSwitchMode(shared, artifacts, null))
    }

    @Test
    fun dependentCapabilitiesStayWithTheirBase() {
        val caps = listOf(shared, otherQuant, standalone)
        val users = findDependentCapabilities(caps, artifacts, q4km.sha256).map { it.id }
        assertEquals(listOf("json"), users)
        assertTrue(findDependentCapabilities(caps, artifacts, dedicated.sha256).single().id == "math")
    }

    @Test
    fun publishedCatalogKeepsRealHashesAndDoesNotOfferPlaceholderDownloads() {
        val qwen = CapabilityCatalog.artifact("qwen25-3b-q4km")!!
        assertEquals("626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d", qwen.sha256)
        assertTrue(qwen.mirrors.any { it.source == MirrorSource.HUGGINGFACE })
        assertTrue(qwen.mirrors.any { it.source == MirrorSource.MODELSCOPE })
        assertTrue(CapabilityCatalog.capabilities.none { it.availability == ArtifactAvailability.COMING_SOON })
        assertTrue(CapabilityCatalog.capability("english") == null)
        assertTrue(CapabilityCatalog.capability("math-primary") == null)
        assertTrue(CapabilityCatalog.artifact("json-extractor") == null)
        assertTrue(CapabilityCatalog.artifacts.flatMap { it.mirrors }.all {
            it.source == MirrorSource.MODELSCOPE || it.source == MirrorSource.HUGGINGFACE
        })
        assertEquals(ModelModality.MULTIMODAL_VISION, CapabilityCatalog.capability("vision")!!.modality)
        val vision = resolve(
            CapabilityCatalog.capability("vision")!!,
            CapabilityCatalog.artifacts,
            LocalArtifactRegistry(),
        )
        assertEquals(listOf("qwen25-vl-3b-q4km", "qwen25-vl-3b-mmproj"), vision.missingArtifacts.map { it.id })
        assertEquals(
            listOf(MirrorSource.MODELSCOPE, MirrorSource.HUGGINGFACE),
            orderMirrors(qwen.mirrors, MirrorPreference.AUTO).map { it.source },
        )
        assertEquals(
            MirrorSource.HUGGINGFACE,
            parseModelLink("https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf")!!.source,
        )
        assertEquals(
            MirrorSource.MODELSCOPE,
            parseModelLink("https://modelscope.cn/models/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/master/qwen2.5-3b-instruct-q4_k_m.gguf")!!.source,
        )
        assertTrue(parseModelLink("https://github.com/ccui1207/Cartridge/releases/download/v0.3.0/model.gguf") == null)
        assertTrue(parseModelLink("https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF") == null)
    }

    @Test
    fun firstMirrorTimeoutFallsBackAndABadHashDeletesTheTempFile() {
        val payload = "ok-body".toByteArray()
        val root = tempRoot()
        val dest = File(root, "model.gguf")
        val mirrors = listOf(
            DownloadMirror(MirrorSource.MODELSCOPE, "https://modelscope.example/file"),
            DownloadMirror(MirrorSource.HUGGINGFACE, "https://hf.example/file"),
        )
        val transport = object : DownloadTransport {
            val opened = mutableListOf<String>()
            override fun open(url: String, offset: Long): DownloadStream {
                opened += url
                if (url.contains("modelscope")) throw IOException("connect timed out")
                return bytes(payload, offset)
            }
        }
        val status = runBlocking {
            runMirroredDownload(
                transport = transport,
                destination = dest,
                mirrors = mirrors,
                preference = MirrorPreference.AUTO,
                expectedSha256 = sha(payload),
                fallbackTotal = payload.size.toLong(),
                report = {},
            )
        }
        assertTrue(status is DownloadStatus.Completed)
        assertEquals(listOf("https://modelscope.example/file", "https://hf.example/file"), transport.opened)
        assertEquals("ok-body", dest.readText())

        val badRoot = tempRoot()
        val badDest = File(badRoot, "model.gguf")
        val bad = runBlocking {
            runMirroredDownload(
                transport = object : DownloadTransport {
                    override fun open(url: String, offset: Long): DownloadStream = bytes("nope".toByteArray(), offset)
                },
                destination = badDest,
                mirrors = listOf(DownloadMirror(MirrorSource.HUGGINGFACE, "https://hf.example/only")),
                preference = MirrorPreference.HUGGINGFACE_FIRST,
                expectedSha256 = sha(payload),
                fallbackTotal = 4,
                report = {},
            )
        }
        assertTrue(bad is DownloadStatus.Error)
        assertTrue((bad as DownloadStatus.Error).message.contains("SHA-256"))
        assertFalse(File(badRoot, "model.gguf.tmp").exists())
        assertTrue(mirrorFailureCanRetry(bad))
        badRoot.deleteRecursively()
        root.deleteRecursively()
    }

    private fun tempRoot(): File = File.createTempFile("capability", "").apply { delete(); mkdirs() }

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun bytes(payload: ByteArray, offset: Long): DownloadStream {
        val start = offset.toInt().coerceIn(0, payload.size)
        return DownloadStream(
            code = if (offset > 0L) 206 else 200,
            body = ByteArrayInputStream(payload.copyOfRange(start, payload.size)),
            contentLength = (payload.size - start).toLong(),
            totalLength = payload.size.toLong(),
            release = {},
        )
    }
}
