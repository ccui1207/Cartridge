package dev.cartridge.ui

import android.app.Application
import dev.cartridge.R
import dev.cartridge.context.PromptTemplate
import dev.cartridge.data.ModelTuning
import dev.cartridge.data.ModelTuningStore
import dev.cartridge.data.autoContextTokens
import dev.cartridge.data.modality.GgufHeader
import dev.cartridge.data.modality.GgufHeaderInspector
import dev.cartridge.data.samplingDefaults
import dev.cartridge.data.updateTuning
import dev.cartridge.runtime.ModelRuntime
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ModelTuningController(
    private val application: Application,
    private val uiState: MutableStateFlow<ChatUiState>,
    private val scope: CoroutineScope,
    private val gate: Mutex,
    private val runtime: ModelRuntime,
) {
    private val store = ModelTuningStore(application)
    @Volatile private var tunings = store.read()
    @Volatile private var cachedHeader: Pair<String, GgufHeader>? = null

    // A mapped base is immutable. Keep the header for slider and adapter changes.
    fun modelHeader(hash: String, file: File): GgufHeader {
        cachedHeader?.takeIf { it.first.equals(hash, ignoreCase = true) }?.let { return it.second }
        val header = GgufHeaderInspector.inspect(file)
        if (header.valid && hash.isNotBlank()) cachedHeader = hash to header
        return header
    }

    fun contextTokensFor(sha256: String, path: String): Int {
        tunings[sha256.lowercase()]?.contextTokens?.let { return it }
        val file = File(path)
        return autoContextTokens(modelHeader(sha256, file).contextLength, file.length())
    }

    fun publishTuning(sha256: String) {
        val file = runtime.active?.base
        val header = file?.let { modelHeader(sha256, it) }
        val bytes = file?.length() ?: 0L
        uiState.update { state ->
            if (!state.modelSha256.equals(sha256, ignoreCase = true)) state
            else state.withModelTuning(tunings[sha256.lowercase()] ?: ModelTuning(), header, bytes)
        }
    }

    fun setPromptTemplate(template: PromptTemplate) = update {
        it.copy(template = template.id.takeUnless { template == PromptTemplate.AUTO })
    }

    fun setContextTokens(tokens: Int?) {
        if (uiState.value.generating) return
        update(resize = true) { it.copy(contextTokens = tokens) }
    }

    fun setTemperature(value: Float) = update { it.copy(temperature = value.coerceIn(0f, 2f)) }

    fun setTopP(value: Float) = update { it.copy(topP = value.coerceIn(0.05f, 1f)) }

    fun setTopK(value: Int) = update { it.copy(topK = value.coerceIn(0, 200)) }

    fun setMaxTokens(value: Int) = update { it.copy(maxTokens = value.coerceIn(64, 2048)) }

    /** Reset context and sampler overrides, keeping the prompt template. */
    fun resetTuning() = update(resize = true) { ModelTuning(template = it.template) }

    private fun update(resize: Boolean = false, transform: (ModelTuning) -> ModelTuning) {
        val state = uiState.value
        val hash = state.modelSha256
        if (hash.isBlank()) return
        tunings = updateTuning(tunings, hash, transform)
        store.write(tunings)
        publishTuning(hash)
        if (!resize || state.generating || runtime.active == null) return
        scope.launch(Dispatchers.IO) {
            gate.withLock {
                // A base switch may have completed while the resize was queued.
                val current = uiState.value
                if (!current.modelReady || !current.modelSha256.equals(hash, ignoreCase = true)) return@withLock
                try {
                    runtime.setContextTokens(current.contextTokens)
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    uiState.update { it.copy(error = ex.message ?: application.getString(R.string.status_context_failed)) }
                }
            }
        }
    }
}

/** One set of effective values for both settings and generation. */
internal fun ChatUiState.withModelTuning(tuning: ModelTuning, header: GgufHeader?, bytes: Long): ChatUiState {
    val defaults = samplingDefaults(header?.architecture ?: modelProfile.architecture, header?.name ?: modelLabel)
    val sampling = cartridges.firstOrNull { it.manifest.id == mountedId }?.manifest?.sampling
    return copy(
        promptTemplate = PromptTemplate.fromId(tuning.template),
        contextTokens = tuning.contextTokens ?: autoContextTokens(header?.contextLength, bytes),
        contextAuto = tuning.contextTokens == null,
        temperature = tuning.temperature ?: sampling?.temperature ?: defaults.temperature,
        topP = tuning.topP ?: sampling?.topP ?: defaults.topP,
        topK = tuning.topK ?: defaults.topK,
        maxTokens = tuning.maxTokens ?: defaults.maxTokens,
    )
}
