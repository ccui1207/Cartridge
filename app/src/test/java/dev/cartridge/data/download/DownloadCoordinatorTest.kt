package dev.cartridge.data.download

import dev.cartridge.cartridge.sha256
import dev.cartridge.data.catalog.Artifact
import dev.cartridge.data.catalog.ArtifactType
import dev.cartridge.data.catalog.CapabilityInstallStatus
import dev.cartridge.data.catalog.DependencyPlan
import dev.cartridge.data.catalog.DownloadMirror
import dev.cartridge.data.catalog.LocalArtifactRegistry
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.data.catalog.MirrorSource
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadCoordinatorTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun queueWaitsForForegroundAndStopsAfterBothRequests() = runTest {
        val root = folder.newFolder()
        val content = "download body".toByteArray()
        val sha = hash(root, content)
        val requests = mutableListOf<String>()
        var starts = 0
        val coordinator = DownloadCoordinator(
            backgroundScope,
            DownloadTransport { url, _ ->
                requests += url
                stream(content)
            },
            LocalArtifactRegistry(),
        ) { starts++ }
        val first = File(root, "first.gguf")
        val second = File(root, "second.gguf")
        coordinator.download("first", first, "https://modelscope.cn/first", sha, 13)
        coordinator.download("second", second, "https://huggingface.co/second", sha, 13)
        runCurrent()
        assertEquals(1, starts)
        assertTrue(requests.isEmpty())
        assertTrue(coordinator.notification.value != null)

        coordinator.serviceStarted()
        runCurrent()
        assertEquals(listOf("https://modelscope.cn/first", "https://huggingface.co/second"), requests)
        assertEquals(DownloadStatus.Completed, coordinator.states.value["first"])
        assertEquals(DownloadStatus.Completed, coordinator.states.value["second"])
        assertNull(coordinator.notification.value)
        assertTrue(second.isFile)
    }

    @Test
    fun secondFileProgressReportsBothFilePercentageAndAggregatePercentage() = runBlocking {
        val root = folder.newFolder()
        val content = ByteArray(8)
        val sha = hash(root, content)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val coordinator = DownloadCoordinator(
            scope,
            DownloadTransport { url, _ ->
                if (url.endsWith("projector")) stream(content, pauseAfterFirstChunk(started, release)) else stream(content)
            },
            LocalArtifactRegistry(),
        ) {}
        val base = artifact("base", sha)
        val companion = artifact("projector", sha).copy(mirrors = listOf(
            DownloadMirror(MirrorSource.HUGGINGFACE, "https://huggingface.co/projector"),
        ))
        val files = listOf(base, companion)
        try {
            coordinator.install("vision", DependencyPlan(files, emptyList(), files, 16, CapabilityInstallStatus.NOT_INSTALLED),
                root, MirrorPreference.AUTO)
            coordinator.serviceStarted()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val notification = checkNotNull(coordinator.notification.value)
            val progress = checkNotNull(coordinator.progress.value)
            assertEquals(2, notification.index)
            assertEquals(2, notification.total)
            assertEquals(50, notification.filePercent)
            assertEquals("Hugging Face", notification.mirrorLabel)
            assertEquals(75, progress.percent)
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test
    fun cancelFromNotificationCleansPartialBeforeBecomingIdle() = runBlocking {
        val root = folder.newFolder()
        val destination = File(root, "model.gguf")
        val temp = File(root, "model.gguf.tmp")
        val content = ByteArray(8)
        val sha = hash(root, content)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val coordinator = DownloadCoordinator(
            scope,
            DownloadTransport { _, _ -> stream(content, pauseAfterFirstChunk(started, release)) },
            LocalArtifactRegistry(),
        ) {}
        try {
            coordinator.download("model", destination, "https://huggingface.co/model", sha, 8)
            coordinator.serviceStarted()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertEquals(4L, temp.length())
            coordinator.cancelFromNotification(checkNotNull(coordinator.notification.value).requestId)
            release.countDown()
            withTimeout(5_000) { coordinator.notification.first { it == null } }
            assertFalse(temp.exists())
            assertFalse(destination.exists())
            assertEquals(DownloadStatus.Idle, coordinator.states.value["model"])
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test
    fun failedRequestCleansTempAndReleasesForeground() = runTest {
        val root = folder.newFolder()
        val destination = File(root, "model.gguf")
        val temp = File(root, "model.gguf.tmp").apply { writeText("partial") }
        val coordinator = DownloadCoordinator(
            backgroundScope,
            DownloadTransport { _, _ -> DownloadStream(404, ByteArrayInputStream(ByteArray(0)), -1, -1) {} },
            LocalArtifactRegistry(),
        ) {}
        coordinator.download("model", destination, "https://huggingface.co/model", "a".repeat(64), 8)
        coordinator.serviceStarted()
        runCurrent()
        assertNull(coordinator.notification.value)
        assertFalse(temp.exists())
        assertTrue(coordinator.states.value["model"] is DownloadStatus.Error)
    }

    @Test
    fun importedGgufAndCompanionAreContentAddressedAndAdoptedOnceAfterNextTask() = runTest {
        val root = folder.newFolder()
        val model = gguf(1)
        val projector = gguf(2)
        val modelSha = hash(root, model)
        val projectorSha = hash(root, projector)
        val colliding = File(root, "models/base.gguf").apply {
            parentFile?.mkdirs()
            writeText("existing local model")
        }
        val coordinator = DownloadCoordinator(
            backgroundScope,
            DownloadTransport { url, _ -> stream(if (url.endsWith("base")) model else projector) },
            LocalArtifactRegistry(),
        ) {}
        val base = artifact("base", "").copy(sizeBytes = 0)
        val companion = artifact("projector", projectorSha).copy(type = ArtifactType.MMPROJ, sizeBytes = projector.size.toLong())
        coordinator.installRemote(base, companion, root, MirrorPreference.AUTO)
        coordinator.install(
            "cached", DependencyPlan(emptyList(), emptyList(), emptyList(), 0, CapabilityInstallStatus.INSTALLED),
            root, MirrorPreference.AUTO,
        )
        coordinator.serviceStarted()
        runCurrent()

        val adoption = checkNotNull(coordinator.pendingAdoption.value)
        assertEquals("cached", coordinator.progress.value?.capabilityId)
        assertEquals(modelSha, adoption.adoptedSha256)
        val registryAfterRestart = LocalArtifactRegistry()
        assertEquals(adoption.adoptedPath, registryAfterRestart.findVerified(modelSha, root)?.absolutePath)
        assertEquals(adoption.adoptedMmprojPath, registryAfterRestart.findVerified(projectorSha, root)?.absolutePath)
        assertEquals("existing local model", colliding.readText())
        assertTrue(coordinator.claimAdoption(adoption))
        assertFalse(coordinator.claimAdoption(adoption))
        assertNull(coordinator.pendingAdoption.value)
    }

    private fun artifact(id: String, sha: String) = Artifact(
        id, ArtifactType.BASE_MODEL, id, "$id.gguf", 8, sha, null,
        listOf(DownloadMirror(MirrorSource.MODELSCOPE, "https://modelscope.cn/$id")),
    )

    private fun hash(root: File, content: ByteArray) = sha256(File(root, "hash-input").apply { writeBytes(content) })

    private fun gguf(tag: Byte): ByteArray = ByteBuffer.allocate(25).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(0x46554747).putInt(3).putLong(0).putLong(0).put(tag).array()

    private fun stream(content: ByteArray, input: InputStream = ByteArrayInputStream(content)) =
        DownloadStream(200, input, content.size.toLong(), content.size.toLong()) {}

    private fun pauseAfterFirstChunk(started: CountDownLatch, release: CountDownLatch) = object : InputStream() {
        private var first = true
        override fun read(): Int = error("Expected a chunk read")

        override fun read(bytes: ByteArray, offset: Int, count: Int): Int {
            if (first) {
                first = false
                bytes.fill(0, offset, offset + 4)
                return 4
            }
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            return -1
        }
    }
}
