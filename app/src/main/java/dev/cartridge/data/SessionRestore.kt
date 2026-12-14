package dev.cartridge.data

import android.content.Context
import dev.cartridge.cartridge.CartridgeArchive
import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.cartridge.sha256
import dev.cartridge.data.catalog.MirrorPreference
import dev.cartridge.engine.InferenceBackend
import java.io.File

internal data class SavedSession(
    val basePath: String?,
    val baseSha256: String?,
    val lastCartridgeId: String?,
)

internal data class RestoredSession(
    val base: File,
    val sha256: String,
    val cartridges: List<InstalledCartridge>,
    val lastCartridge: InstalledCartridge?,
)

internal fun resolveMmproj(files: File, savedPath: String?): File? {
    if (savedPath.isNullOrBlank()) return null
    val models = File(files, "models").canonicalFile
    val file = File(savedPath).canonicalFile
    if (!file.toPath().startsWith(models.toPath()) || !file.isFile) return null
    return file
}

internal fun resolveSession(files: File, saved: SavedSession): RestoredSession? {
    val models = File(files, "models").canonicalFile
    // Older builds copied every base to this path without persisting a hash.
    val base = if (saved.basePath == null) {
        File(models, "base.gguf")
    } else {
        if (saved.basePath.isBlank()) return null
        File(saved.basePath)
    }.canonicalFile
    if (!base.toPath().startsWith(models.toPath()) || !base.isFile) return null

    val hash = if (saved.basePath == null) {
        sha256(base)
    } else {
        saved.baseSha256?.takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) } ?: return null
    }
    val cartridges = CartridgeArchive.listInstalled(File(files, "cartridges"), hash)
    return RestoredSession(base, hash, cartridges, cartridges.firstOrNull { it.manifest.id == saved.lastCartridgeId })
}

internal class SessionPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("cartridge_session", Context.MODE_PRIVATE)

    fun read() = SavedSession(
        preferences.getString("base_model_path", null),
        preferences.getString("base_model_sha256", null),
        preferences.getString("last_cartridge_id", "").orEmpty().ifEmpty { null },
    )

    /** One disk commit keeps a cold start from mixing two different model configurations. */
    fun saveModel(
        base: File,
        sha256: String,
        backend: InferenceBackend,
        cartridgeId: String?,
        projectorPath: String?,
        capabilityId: String?,
    ): Boolean = preferences.edit()
        .putString("base_model_path", base.absolutePath)
        .putString("base_model_sha256", sha256)
        .putString("inference_backend", backend.wire)
        .putString("last_cartridge_id", cartridgeId.orEmpty())
        .putString("mmproj_path", projectorPath)
        .putString("active_capability_id", capabilityId)
        .commit()

    fun saveCartridge(id: String?) {
        preferences.edit().putString("last_cartridge_id", id.orEmpty()).apply()
    }

    fun readNames(): String = preferences.getString("cartridge_names", "").orEmpty()

    fun saveNames(encoded: String) {
        preferences.edit().putString("cartridge_names", encoded).apply()
    }

    fun readMmproj(): String? = preferences.getString("mmproj_path", null)?.takeIf { it.isNotBlank() }

    fun saveMmproj(path: String?) {
        val editor = preferences.edit()
        if (path.isNullOrBlank()) editor.remove("mmproj_path") else editor.putString("mmproj_path", path)
        editor.apply()
    }

    fun readSearchProvider(): String = preferences.getString("search_provider", "tavily").orEmpty().ifBlank { "tavily" }

    fun readTavilyKey(): String = preferences.getString("tavily_key", "").orEmpty()

    fun readSearxngUrl(): String = preferences.getString("searxng_url", "").orEmpty()

    fun readThreads(): Int? {
        if (!preferences.contains("n_threads")) return null
        return preferences.getInt("n_threads", 4)
    }

    fun saveThreads(count: Int) {
        preferences.edit().putInt("n_threads", count).apply()
    }

    fun readBackend(): InferenceBackend = InferenceBackend.fromWire(preferences.getString("inference_backend", null))

    fun saveBackend(backend: InferenceBackend) {
        preferences.edit().putString("inference_backend", backend.wire).apply()
    }

    fun readMirror(): MirrorPreference = when (preferences.getString("mirror_preference", null)) {
        "modelscope" -> MirrorPreference.MODELSCOPE_FIRST
        "huggingface" -> MirrorPreference.HUGGINGFACE_FIRST
        else -> MirrorPreference.AUTO
    }

    fun saveMirror(preference: MirrorPreference) {
        val wire = when (preference) {
            MirrorPreference.MODELSCOPE_FIRST -> "modelscope"
            MirrorPreference.HUGGINGFACE_FIRST -> "huggingface"
            MirrorPreference.AUTO -> "auto"
        }
        preferences.edit().putString("mirror_preference", wire).apply()
    }

    fun readCapability(): String? = preferences.getString("active_capability_id", null)?.takeIf { it.isNotBlank() }

    fun saveCapability(id: String?) {
        val editor = preferences.edit()
        if (id.isNullOrBlank()) editor.remove("active_capability_id") else editor.putString("active_capability_id", id)
        editor.apply()
    }

    fun vulkanInitPending(): Boolean = preferences.getBoolean("vulkan_init_pending", false)

    /** Synchronous. A crash after this line is visible on the next cold start. */
    fun markVulkanPending() {
        preferences.edit().putBoolean("vulkan_init_pending", true).commit()
    }

    fun clearVulkanPending() {
        preferences.edit().putBoolean("vulkan_init_pending", false).commit()
    }

    fun saveSearch(provider: String, tavilyKey: String, searxngUrl: String) {
        preferences.edit()
            .putString("search_provider", provider)
            .putString("tavily_key", tavilyKey)
            .putString("searxng_url", searxngUrl)
            .apply()
    }

    fun clear() {
        // An empty path records that migration was already attempted.
        // Custom cartridge names stay; they are not part of the package.
        preferences.edit().putString("base_model_path", "")
            .remove("base_model_sha256")
            .remove("last_cartridge_id")
            .remove("mmproj_path")
            .remove("active_capability_id")
            .apply()
    }
}
