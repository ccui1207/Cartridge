package dev.cartridge.runtime

import dev.cartridge.cartridge.InstalledCartridge
import dev.cartridge.engine.InferenceBackend
import java.io.File
import kotlinx.coroutines.CancellationException

internal data class RuntimeModel(
    val base: File,
    val sha256: String,
    val backend: InferenceBackend,
    val threads: Int,
    val contextTokens: Int,
    val projector: File? = null,
    val cartridge: InstalledCartridge? = null,
)

internal data class LoadedModel(
    val model: RuntimeModel,
    val switchMs: Long?,
    val fellBack: Boolean,
    val projectorFailed: Boolean = false,
)

/** Serialized by the same gate as generation. Only fully mounted models become active. */
internal class ModelRuntime(private val engine: ModelEngine) {
    @Volatile
    var active: RuntimeModel? = null
        private set

    /**
     * Saved accessories are optional on cold start. A live backend change must preserve
     * both accessories. A failed commit (including persistence) also restores the old mapping.
     */
    suspend fun switchTo(
        target: RuntimeModel,
        strict: Boolean = false,
        commit: suspend (LoadedModel) -> Unit = {},
    ): LoadedModel {
        val previous = active
        val sameFile = previous != null && previous.base.canonicalFile == target.base.canonicalFile
        val reuse = previous != null && sameFile && previous.sha256.equals(target.sha256, true) &&
            previous.backend == target.backend && previous.contextTokens == target.contextTokens &&
            previous.threads == target.threads
        try {
            val result = if (reuse) {
                val current = checkNotNull(previous)
                if (current.projector != target.projector) engine.project(target.projector)
                val ms = if (current.cartridge != target.cartridge) engine.mount(target.cartridge) else null
                LoadedModel(target, ms, false)
            } else {
                // Avoid rebuilding the outgoing context, and invalidate the native path cache
                // if a file was replaced in place.
                if (previous != null && (sameFile || previous.contextTokens != target.contextTokens ||
                        previous.threads != target.threads)
                ) engine.release()
                load(target, strict)
            }
            active = result.model
            commit(result)
            return result
        } catch (failure: Exception) {
            restore(previous, failure)
            throw failure
        }
    }

    private fun load(target: RuntimeModel, strict: Boolean): LoadedModel {
        val backend = try {
            engine.load(target)
            target.backend
        } catch (failure: RuntimeException) {
            if (failure is CancellationException || target.backend != InferenceBackend.VULKAN) throw failure
            engine.load(target.copy(backend = InferenceBackend.CPU))
            InferenceBackend.CPU
        }
        val projector = try {
            target.projector?.also { engine.project(it) }
        } catch (failure: Exception) {
            if (strict || failure is CancellationException) throw failure
            engine.project(null)
            null
        }
        val ms = try {
            target.cartridge?.let(engine::mount)
        } catch (failure: Exception) {
            if (strict || failure is CancellationException) throw failure
            engine.clearAdapters()
            null
        }
        val model = target.copy(backend = backend, projector = projector, cartridge = target.cartridge?.takeIf { ms != null })
        return LoadedModel(model, ms, backend != target.backend, target.projector != null && projector == null)
    }

    fun switchCartridge(card: InstalledCartridge?): Long {
        val previous = checkNotNull(active)
        if (card == previous.cartridge) return 0
        return try {
            engine.mount(card).also { active = previous.copy(cartridge = card) }
        } catch (failure: Exception) {
            // Native validation can fail either before or after the old adapter was detached.
            repair(previous, failure) { engine.mount(previous.cartridge) }
            throw failure
        }
    }

    /** The archive transaction owns staging and remounts the prior card on rollback. */
    fun installCartridge(
        install: (mount: (InstalledCartridge?) -> Unit) -> InstalledCartridge,
    ): Long {
        val previous = checkNotNull(active)
        var elapsed = -1L
        try {
            val card = install { elapsed = engine.mount(it) }
            active = previous.copy(cartridge = card)
            return elapsed
        } catch (failure: Exception) {
            if (failure.suppressed.isNotEmpty()) restore(previous, failure)
            throw failure
        }
    }

    /** The temporary projector is mapped first and renamed only after validation. */
    fun switchProjector(file: File?, promote: (() -> File)? = null) {
        val previous = checkNotNull(active)
        try {
            // The staging name is reused across imports. Bypass native same-path reuse.
            if (promote != null) engine.project(null)
            engine.project(file)
            active = previous.copy(projector = promote?.invoke() ?: file)
        } catch (failure: Exception) {
            repair(previous, failure) { engine.project(previous.projector) }
            throw failure
        }
    }

    fun setThreads(count: Int) {
        engine.threads(count)
        active = active?.copy(threads = count)
    }

    fun setContextTokens(tokens: Int) {
        engine.context(tokens)
        active = active?.copy(contextTokens = tokens)
    }

    private inline fun repair(previous: RuntimeModel, failure: Exception, remount: () -> Unit) {
        try {
            remount()
        } catch (repair: Exception) {
            failure.addSuppressed(repair)
            restore(previous, failure)
        }
    }

    private fun restore(previous: RuntimeModel?, failure: Exception) {
        try {
            release()
            if (previous == null) return
            engine.load(previous)
            previous.projector?.let(engine::project)
            previous.cartridge?.let(engine::mount)
            active = previous
        } catch (rollback: Exception) {
            failure.addSuppressed(rollback)
            runCatching { release() }.onFailure(failure::addSuppressed)
        }
    }

    fun suspendAdapters() {
        val previous = active ?: return
        try {
            engine.clearAdapters()
            active = previous.copy(cartridge = null)
        } catch (failure: Exception) {
            restore(previous, failure)
            throw failure
        }
    }

    fun release() {
        active = null
        engine.release()
    }
}
