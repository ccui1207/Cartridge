package dev.cartridge.ui

import android.app.Application
import dev.cartridge.data.ModelFiles
import dev.cartridge.data.ModelLibraryStore
import dev.cartridge.data.RestoredSession
import dev.cartridge.data.SessionPreferences
import dev.cartridge.data.StoredModel
import dev.cartridge.data.availableModels
import dev.cartridge.data.catalog.ArtifactType
import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.data.dropModel
import dev.cartridge.data.modality.GgufHeaderInspector
import dev.cartridge.data.parseSplitGgufName
import dev.cartridge.data.splitSiblings
import dev.cartridge.data.upsertModel
import dev.cartridge.data.withCartridge
import dev.cartridge.data.withProjection
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The engine gate serializes changes to the model index with model loads and removals. */
internal class ModelLibraryController(
    application: Application,
    private val models: ModelFiles,
    private val sessions: SessionPreferences,
    private val gate: Mutex,
    private val uiState: MutableStateFlow<ChatUiState>,
) {
    private val modelsDir = File(application.filesDir, "models")
    private val modelLibrary = ModelLibraryStore(application)
    @Volatile private var storedModels: List<StoredModel> = modelLibrary.read()

    init {
        publishLibrary()
    }

    fun available() = availableModels(storedModels) { File(it).isFile }

    fun find(hash: String): StoredModel? =
        storedModels.firstOrNull { it.sha256.equals(hash, ignoreCase = true) }

    fun forget(hash: String) = save(dropModel(storedModels, hash))

    private fun save(records: List<StoredModel>) {
        modelLibrary.write(records)
        storedModels = records
        publishLibrary()
    }

    fun rememberProjection(path: String?) {
        sessions.saveMmproj(path)
        save(withProjection(storedModels, uiState.value.modelSha256, path))
    }

    /**
     * Records a base model in the library so the hub can map it again later. A cartridge
     * recorded before is kept when the new load does not mount one (a plain base reload).
     * Paths are canonicalized because Android exposes one file as both `/data/user/0/...`
     * and `/data/data/...`, and comparing the raw strings can delete the live copy.
     */
    fun rememberLoadedModel(restored: RestoredSession, cartridgeId: String?) {
        val now = System.currentTimeMillis()
        val loadedPath = canonicalPath(restored.base.absolutePath) ?: restored.base.absolutePath
        val entry = StoredModel(
            sha256 = restored.sha256.lowercase(),
            path = loadedPath,
            label = modelLabel(restored.sha256, restored.base.name),
            bytes = restored.base.length(),
            addedAt = now,
            lastUsedAt = now,
            lastCartridgeId = cartridgeId,
            projectionPath = sessions.readMmproj(),
        )
        val duplicateImport = storedModels.firstOrNull { model ->
            model.sha256.equals(entry.sha256, ignoreCase = true) &&
                models.isImportCopy(model.path) &&
                canonicalPath(model.path) != loadedPath
        }
        if (duplicateImport != null) models.deleteModelFile(duplicateImport.path)
        val kept = storedModels.filterNot { model ->
            canonicalPath(model.path) == loadedPath &&
                !model.sha256.equals(entry.sha256, ignoreCase = true)
        }
        save(upsertModel(kept, entry))
    }

    private fun canonicalPath(path: String): String? = runCatching { File(path).canonicalPath }.getOrNull()

    fun rememberCartridge(cartridgeId: String?) {
        val sha = uiState.value.modelSha256
        if (sha.isBlank()) return
        val existing = find(sha) ?: return
        if (existing.lastCartridgeId == cartridgeId) return
        save(withCartridge(storedModels, sha, cartridgeId))
    }

    private fun libraryModel(entry: StoredModel): LibraryModel = LibraryModel(
        sha256 = entry.sha256,
        label = entry.label,
        path = entry.path,
        bytes = entry.bytes,
        available = entry.path.isNotBlank() && File(entry.path).isFile,
    )

    private fun modelLabel(sha256: String, fallback: String): String =
        CapabilityCatalog.artifacts.firstOrNull {
            it.type == ArtifactType.BASE_MODEL && it.sha256.equals(sha256, ignoreCase = true)
        }?.displayName?.takeIf { it.isNotBlank() } ?: fallback

    /**
     * One-time migration for models older builds left on disk: local import copies and
     * catalog bases are hashed once and added to the library, so they stay switchable.
     * Projectors (`clip` architecture) and partial downloads are skipped.
     */
    suspend fun adoptExistingModels() {
        if (modelLibrary.scanDone) return
        val entries = modelsDir.listFiles().orEmpty()
        val candidates = buildList {
            entries
                .filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
                .let(::addAll)
            entries
                .filter { it.isDirectory && it.name.startsWith("import-") }
                .forEach { directory ->
                    directory.listFiles()
                        ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
                        ?.let(::addAll)
                }
        }
        for (file in candidates) {
            val split = parseSplitGgufName(file.name)
            if (split != null && !split.isFirst) continue
            val size = if (split != null) {
                splitSiblings(file)?.sumOf { it.length() } ?: file.length()
            } else {
                file.length()
            }
            if (size < MIN_ADOPTED_MODEL_BYTES) continue
            val path = canonicalPath(file.absolutePath) ?: file.absolutePath
            if (storedModels.any { it.path == path }) continue
            val header = GgufHeaderInspector.inspect(file)
            if (!header.valid || header.architecture.isNullOrBlank()) continue
            // Projectors store a `clip` architecture; they are companions, not bases.
            if (header.architecture == "clip") continue
            val hash = runCatching { models.checksum(file) }.getOrNull() ?: continue
            if (find(hash) != null) continue
            val changedAt = file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
            gate.withLock {
                if (find(hash) != null) return@withLock
                val updated = upsertModel(
                    storedModels,
                    StoredModel(
                        sha256 = hash.lowercase(),
                        path = path,
                        label = modelLabel(hash, file.name),
                        bytes = size,
                        addedAt = changedAt,
                        lastUsedAt = changedAt,
                    ),
                )
                save(updated)
            }
        }
        modelLibrary.scanDone = true
    }

    fun publishLibrary() {
        uiState.update { it.copy(library = storedModels.map(::libraryModel)) }
    }
}

/** Anything smaller is unlikely to be a base model, so the library migration skips it. */
private const val MIN_ADOPTED_MODEL_BYTES = 64L * 1024L * 1024L
