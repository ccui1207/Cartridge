package dev.cartridge.data.catalog

import dev.cartridge.data.modality.ModelModality
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteRepoResolverTest {
    @get:org.junit.Rule val language = dev.cartridge.ChineseLocaleRule()

    @Test
    fun huggingFaceModelInfoParsesGgufSizesLfsHashesAndQuantizations() = runTest {
        val api = "https://huggingface.co/api/models/acme/Vision-GGUF?blobs=true"
        val resolver = resolverFor("GET", api, RemoteRepoResponse(200, body = """
            {"id":"acme/Vision-GGUF","siblings":[
              {"rfilename":"README.md","size":50},
              {"rfilename":"nested folder/model.Q4_K_M.gguf","size":5000,
                "lfs":{"size":4500000000,"sha256":"$BASE_SHA","pointerSize":135}},
              {"rfilename":"model_Q4_0_variant.gguf","size":2},
              {"rfilename":"model.Q5_K_M.gguf","size":3},
              {"rfilename":"model.Q8_0.gguf","size":4},
              {"rfilename":"model.IQ4_XS.GGUF","size":5},
              {"rfilename":"model.F16.gguf","size":6},
              {"rfilename":"model.gguf","size":7}
            ]}
        """))

        for (input in listOf("acme/Vision-GGUF", "https://huggingface.co/acme/Vision-GGUF/tree/main")) {
            val result = resolver.resolve(input)
            val models = result.models.map { it.model }.associateBy { it.fileName }
            val base = models.getValue("model.Q4_K_M.gguf")
            assertEquals(MirrorSource.HUGGINGFACE, result.source)
            assertFalse(result.isDirectLink)
            assertEquals(7, models.size)
            assertEquals(4_500_000_000L, base.sizeBytes)
            assertEquals(BASE_SHA, base.sha256)
            assertEquals("https://huggingface.co/acme/Vision-GGUF/resolve/main/nested%20folder/model.Q4_K_M.gguf", base.mirrors.single().url)
            assertEquals("Q4_K_M", base.quantization)
            assertEquals("Q4_0", models.getValue("model_Q4_0_variant.gguf").quantization)
            assertEquals("Q5_K_M", models.getValue("model.Q5_K_M.gguf").quantization)
            assertEquals("Q8_0", models.getValue("model.Q8_0.gguf").quantization)
            assertEquals("IQ4_XS", models.getValue("model.IQ4_XS.GGUF").quantization)
            assertEquals("F16", models.getValue("model.F16.gguf").quantization)
            assertNull(models.getValue("model.gguf").quantization)
        }
    }

    @Test
    fun sharedDirectoryPairsIdentifiableProjectorsByModelName() = runTest {
        val api = "https://huggingface.co/api/models/acme/demo?blobs=true"
        val resolver = resolverFor("GET", api, RemoteRepoResponse(200, body = """
            {"sha":"0123456789012345678901234567890123456789","siblings":[
              {"rfilename":"alpha-7b-instruct-q4_k_m.gguf"},
              {"rfilename":"beta-3b-instruct-q4_k_m.gguf"},
              {"rfilename":"mmproj-alpha-7b-instruct-f16.gguf"},
              {"rfilename":"mmproj-beta-3b-f16.gguf"}
            ]}
        """))

        val models = resolver.resolve("acme/demo").models.associateBy { it.model.fileName }
        val beta = models.getValue("beta-3b-instruct-q4_k_m.gguf")

        assertEquals("mmproj-alpha-7b-instruct-f16.gguf", models.getValue("alpha-7b-instruct-q4_k_m.gguf").mmproj?.fileName)
        assertEquals("mmproj-beta-3b-f16.gguf", beta.mmproj?.fileName)
        assertEquals("https://huggingface.co/acme/demo/resolve/0123456789012345678901234567890123456789/beta-3b-instruct-q4_k_m.gguf", beta.model.mirrors.single().url)
    }

    @Test
    fun modelScopeFilesGroupsGgufsWithProjectorInTheirOwnDirectory() = runTest {
        val api = "https://modelscope.cn/api/v1/models/acme/Vision-GGUF/repo/files?Revision=master&Recursive=True"
        val resolver = resolverFor("GET", api, RemoteRepoResponse(200, body = """
            {"Code":200,"Success":true,"Data":{"Files":[
              {"Name":"README.md","Path":"README.md","Type":"blob","Size":30},
              {"Name":"model.Q4_K_M.gguf","Path":"vision/model.Q4_K_M.gguf","Type":"blob","Size":20,"Sha256":"${BASE_SHA.uppercase()}"},
              {"Name":"mmproj-f16.gguf","Path":"vision/mmproj-f16.gguf","Type":"blob","Size":10,"Sha256":"$PROJECTOR_SHA"},
              {"Name":"projector-q8.gguf","Path":"other/projector-q8.gguf","Type":"blob","Size":5},
              {"Name":"folder.gguf","Path":"folder.gguf","Type":"tree","Size":0}
            ]}}
        """))

        val result = resolver.resolve("https://www.modelscope.cn/models/acme/Vision-GGUF/files")
        val option = result.models.single()
        val mmproj = checkNotNull(option.mmproj)

        assertEquals(MirrorSource.MODELSCOPE, result.source)
        assertEquals(ModelModality.MULTIMODAL_VISION, option.modality)
        assertEquals(20L, option.model.sizeBytes)
        assertEquals(BASE_SHA, option.model.sha256)
        assertEquals(ArtifactType.MMPROJ, mmproj.type)
        assertEquals("mmproj-f16.gguf", mmproj.fileName)
        assertEquals(PROJECTOR_SHA, mmproj.sha256)
        assertEquals("https://modelscope.cn/models/acme/Vision-GGUF/resolve/master/vision/mmproj-f16.gguf", mmproj.mirrors.single().url)
    }

    @Test
    fun huggingFaceBlobIsNormalizedAndHeadUsesOriginLfsMetadata() = runTest {
        val url = "https://huggingface.co/acme/demo/resolve/main/sub/model-q8_0.gguf?download=true"
        val resolver = resolverFor("HEAD", url, RemoteRepoResponse(302, headers = mapOf(
            "Location" to "https://cas-bridge.xethub.hf.co/object",
            "x-linked-size" to "54277",
            "content-length" to "96",
            "X-Linked-Etag" to "\"$BASE_SHA\"",
        )))

        val result = resolver.resolve("https://huggingface.co/acme/demo/blob/main/sub/model-q8_0.gguf?download=true#file")
        val option = result.models.single()
        assertTrue(result.isDirectLink)
        assertEquals(54_277L, option.model.sizeBytes)
        assertEquals(BASE_SHA, option.model.sha256)
        assertEquals("Q8_0", option.model.quantization)
        assertEquals(url, option.model.mirrors.single().url)
        assertEquals(ModelModality.TEXT, option.modality)
    }

    @Test
    fun modelScopeFileViewIsNormalizedAndOpaqueEtagDoesNotBecomeHash() = runTest {
        val url = "https://modelscope.cn/models/acme/demo/resolve/master/demo.gguf"
        val resolver = resolverFor("HEAD", url, RemoteRepoResponse(200, headers = mapOf(
            "Content-Length" to "12000",
            "ETag" to "\"$BASE_SHA\"",
        )))

        val result = resolver.resolve("https://modelscope.cn/models/acme/demo/file/view/master/demo.gguf")
        val model = result.models.single().model

        assertEquals(MirrorSource.MODELSCOPE, result.source)
        assertEquals(12_000L, model.sizeBytes)
        assertEquals("", model.sha256)
        assertEquals(url, model.mirrors.single().url)
    }

    @Test
    fun unsupportedDomainsAreRejectedBeforeAnyHttpRequest() = runTest {
        val resolver = RemoteRepoResolver { method, url -> error("Unexpected $method $url") }
        for (url in listOf(
            "https://example.org/acme/demo",
            "https://evil.modelscope.cn/models/acme/demo",
            "https://huggingface.co.example.org/acme/demo",
            "https://hf.co/acme/demo",
            "https://github.com/acme/demo/releases/download/v1/model.gguf",
        )) {
            val failure = runCatching { resolver.resolve(url) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertTrue(failure?.message.orEmpty().contains("域名"))
        }
    }

    @Test
    fun headRedirectUsesTrustedCdnContentLengthWhileKeepingCanonicalDownloadUrl() = runTest {
        val direct = "https://huggingface.co/acme/demo/resolve/main/demo.gguf"
        val cdn = "https://cdn-lfs.hf.co/lfs-signed-url"
        val resolver = RemoteRepoResolver { method, url ->
            assertEquals("HEAD", method)
            when (url) {
                direct -> RemoteRepoResponse(302, headers = mapOf("Location" to cdn, "Content-Length" to "96"))
                cdn -> RemoteRepoResponse(200, headers = mapOf("Content-Length" to "4000000000"))
                else -> error("Unexpected $url")
            }
        }

        val model = resolver.resolve(direct).models.single().model
        assertEquals(4_000_000_000L, model.sizeBytes)
        assertEquals(direct, model.mirrors.single().url)
    }

    @Test
    fun huggingFaceKeepsShardsDisabledBesideSingleFileModels() = runTest {
        val resolver = RemoteRepoResolver { _, _ ->
            RemoteRepoResponse(200, body = """
                {"siblings":[{"rfilename":"model-00001-of-00002.gguf"},
                {"rfilename":"model-00002-of-00002.GGUF"},{"rfilename":"model-Q4_K_M.gguf"}]}
            """.trimIndent())
        }
        val result = resolver.resolve("acme/demo")
        assertEquals(listOf(true, true, false), result.models.map { it.isSplitShard })
        assertFalse(result.onlySplitShards)
    }

    @Test
    fun modelScopeMarksShardOnlyRepository() = runTest {
        val resolver = RemoteRepoResolver { _, _ ->
            RemoteRepoResponse(200, body = """
                {"Data":{"Files":[{"Path":"model-00001-of-00002.gguf"},
                {"Path":"model-00002-of-00002.gguf"},{"Path":"mmproj-F16.gguf"}]}}
            """.trimIndent())
        }
        val result = resolver.resolve("https://modelscope.cn/models/acme/demo")
        assertTrue(result.onlySplitShards)
        assertTrue(result.models.all { it.isSplitShard && it.mmproj == null })
    }

    @Test
    fun directShardIsMarkedWithoutProbingEitherProvider() = runTest {
        val resolver = RemoteRepoResolver { method, url -> error("Unexpected $method $url") }
        for (url in listOf(
            "https://huggingface.co/acme/demo/blob/main/model-00001-of-00002.gguf",
            "https://modelscope.cn/models/acme/demo/file/view/master/model-00001-of-00002.gguf",
        )) {
            val result = resolver.resolve(url)
            assertTrue(result.isDirectLink)
            assertTrue(result.models.single().isSplitShard)
        }
    }

    @Test
    fun huggingFaceConnectionFailuresSuggestModelScope() = runTest {
        for (cause in listOf(
            java.net.SocketTimeoutException(),
            java.net.UnknownHostException(),
            java.net.SocketException("Connection reset"),
        )) {
            val resolver = RemoteRepoResolver { _, _ -> throw cause }
            val failure = runCatching { resolver.resolve("acme/demo") }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertEquals(cause, generateSequence(failure) { it.cause }.last())
            assertEquals("无法连接 Hugging Face，请检查当前网络，或改用魔搭（ModelScope）仓库链接导入。", failure?.message)
        }
    }

    @Test
    fun standaloneProjectorKeepsItsArtifactTypeForExplicitBinding() = runTest {
        val url = "https://huggingface.co/owner/model/resolve/main/vision-projector-f16.gguf"
        val result = resolverFor("HEAD", url, RemoteRepoResponse(200, mapOf("Content-Length" to "1024")))
            .resolve(url)

        assertEquals(ArtifactType.MMPROJ, result.models.single().model.type)
    }

    private fun resolverFor(method: String, url: String, response: RemoteRepoResponse) =
        RemoteRepoResolver { actualMethod, actualUrl ->
            assertEquals(method, actualMethod)
            assertEquals(url, actualUrl)
            response
        }

    private companion object {
        val BASE_SHA = "1a".repeat(32)
        val PROJECTOR_SHA = "c3".repeat(32)
    }
}
