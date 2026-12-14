package dev.cartridge.ui

import android.app.Application
import android.os.Handler
import android.os.Looper
import dev.cartridge.R
import dev.cartridge.data.ChatImageStore
import dev.cartridge.data.ConversationStore
import dev.cartridge.data.MessageEntity
import dev.cartridge.data.promptBudgetChars
import dev.cartridge.data.voice.AndroidRealtimeVoiceController
import dev.cartridge.data.voice.AndroidSpeechInputEngine
import dev.cartridge.data.voice.AndroidTtsOutputEngine
import dev.cartridge.data.voice.VoiceLanguageModel
import dev.cartridge.engine.NativeEngine
import dev.cartridge.search.SearchConfig
import dev.cartridge.search.SearchProvider
import dev.cartridge.search.WebSearchRepository
import dev.cartridge.search.encodeSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns a single streamed turn, including voice interruption and the final Room write. */
internal class ChatGeneration(
    private val application: Application,
    private val uiState: MutableStateFlow<ChatUiState>,
    private val scope: CoroutineScope,
    private val gate: Mutex,
    private val conversations: ConversationStore,
    private val images: ChatImageStore,
    private val publishConversations: suspend () -> Unit,
) {
    @Volatile private var runId = 0L
    private val webSearch = WebSearchRepository()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var generation: Job? = null
    private var voiceRequest: Job? = null
    private var voiceGeneration: Job? = null
    @Volatile private var voiceTurn = 0L

    private fun message(@androidx.annotation.StringRes id: Int, vararg args: Any): String =
        application.getString(id, *args)

    val voice = AndroidRealtimeVoiceController(
        AndroidSpeechInputEngine(application),
        AndroidTtsOutputEngine(application),
        { application.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED },
        object : VoiceLanguageModel {
            override fun generate(text: String, listener: VoiceLanguageModel.Listener) {
                val request = ++voiceTurn
                voiceRequest?.cancel()
                voiceRequest = scope.launch {
                    // A barge-in may collect the next utterance while Room saves the interrupted turn.
                    generation?.join()
                    if (request != voiceTurn) return@launch
                    voiceGeneration = sendTurn(text, listener, request)
                    if (voiceGeneration == null) listener.onError(message(R.string.status_busy))
                }
            }

            override fun cancel() {
                voiceTurn++
                voiceRequest?.cancel()
                if (voiceGeneration?.isActive == true) NativeEngine.cancel()
                voiceGeneration = null
            }
        },
    )

    fun cancel() {
        runId++
        webSearch.cancel()
        NativeEngine.cancel()
        generation?.cancel()
        uiState.update { it.copy(generating = false, status = if (it.busy) it.status else "") }
    }

    fun send() {
        sendTurn()
    }

    private fun sendTurn(
        voiceText: String? = null,
        voiceListener: VoiceLanguageModel.Listener? = null,
        voiceRequestId: Long = 0L,
    ): Job? {
        val snapshot = uiState.value
        val text = (voiceText ?: snapshot.draft).trim()
        val image = snapshot.pendingImage.takeIf { voiceText == null }
        if ((text.isEmpty() && image == null) || !snapshot.modelReady || snapshot.generating || snapshot.busy) return null
        if (image != null && !snapshot.canAttachImage) {
            uiState.update { it.copy(error = message(R.string.status_need_projector)) }
            return null
        }
        val cartridge = snapshot.mountedCard
        val systemPrompt = cartridge?.manifest?.systemPrompt?.takeIf { it.isNotBlank() } ?: snapshot.capabilityPrompt
        val sentAt = android.os.SystemClock.elapsedRealtime()
        val storedImage = image?.let(images::keep)
        // A removed cartridge can still be read in history, but must never
        // supply examples to the base or receive replies from it.
        val previous = if (snapshot.sessionId == null) emptyList() else snapshot.messages
        val history = previous + ChatMessage("user", text, storedImage)
        val generationId = ++runId
        val shell = snapshot.shell
        val search = shell.allowsSearch && voiceText == null && snapshot.webSearch && text.isNotBlank()
        val opening = if (search) StatusSearching else StatusThinking
        uiState.update {
            it.copy(
                draft = if (voiceText == null) "" else it.draft,
                pendingImage = if (voiceText == null) null else it.pendingImage,
                error = "",
                hint = "",
                status = opening,
                generating = true,
                messages = history + ChatMessage("assistant", ""),
                telemetry = it.telemetry.copy(ttftMs = -1),
            )
        }
        generation = scope.launch(Dispatchers.IO) {
            val turnScope = this
            fun voiceIsCurrent(): Boolean = voiceListener == null || voiceTurn == voiceRequestId
            fun alive(): Boolean = turnScope.isActive && runId == generationId && voiceIsCurrent()
            fun emitVoice(event: (VoiceLanguageModel.Listener) -> Unit) {
                val listener = voiceListener ?: return
                mainHandler.post {
                    if (runId == generationId && voiceIsCurrent()) event(listener)
                }
            }
            val reply = StringBuilder()
            fun token(piece: String): Boolean {
                if (!appendToken(piece, alive(), sentAt)) return false
                reply.append(piece)
                emitVoice { it.onToken(piece) }
                return true
            }
            gate.withLock {
                if (runId != generationId) return@withLock
                val current = uiState.value
                // A completed background download can be adopted while a send
                // is waiting for the native engine. Drop any stale request.
                if (!current.matchesTurn(snapshot)) {
                    uiState.update { it.copy(generating = false, status = "") }
                    return@withLock
                }
                var assistantId = 0L
                var boundSession = snapshot.sessionId
                var sourcesJson: String? = null
                var failure: String? = null
                try {
                    val now = System.currentTimeMillis()
                    val relativeImage = storedImage?.let(images::relativePath)
                    val turn = conversations.beginTurn(
                        MessageEntity(
                            sessionId = snapshot.sessionId ?: 0L,
                            role = "user",
                            content = text,
                            imagePath = relativeImage,
                            createdAt = now,
                        ),
                        snapshot.modelSha256,
                        snapshot.mountedId,
                    )
                    val sessionId = turn.sessionId
                    boundSession = sessionId
                    assistantId = turn.assistantId
                    if (sessionId != snapshot.sessionId) uiState.update { it.copy(sessionId = sessionId) }
                    val plan = planTurn(
                        shell, history, systemPrompt, promptBudgetChars(snapshot.contextTokens, snapshot.maxTokens),
                    )
                    val digest = if (search) {
                        lookupSearch(text, generationId, ::alive)
                    } else {
                        null
                    }
                    if (!alive()) return@withLock
                    showPhase(generationId, StatusThinking, ::alive)
                    digest?.sources?.takeIf { it.isNotEmpty() }?.let { sources ->
                        sourcesJson = encodeSources(sources)
                        uiState.update { state ->
                            val messages = state.messages.toMutableList()
                            val last = messages.lastOrNull()
                            if (last?.role == "assistant") {
                                messages[messages.lastIndex] = last.copy(sources = sources)
                            }
                            state.copy(messages = messages)
                        }
                    }
                    val turns = plan.promptTurns(digest, { message(R.string.status_describe) })
                    val rendered = snapshot.renderPrompt(turns, plan.system)
                    if (!alive()) return@withLock
                    streamReply(
                        snapshot, plan, sessionId, rendered,
                        onEncoding = { showPhase(generationId, StatusEncoding, ::alive) },
                        token = ::token,
                    )
                } catch (ex: Exception) {
                    if (ex is CancellationException) throw ex
                    val raw = ex.message ?: message(R.string.status_generate_failed)
                    failure = raw
                    if (runId == generationId) uiState.update { it.copy(error = failure.orEmpty()) }
                } finally {
                    // A switch cancels generation before it waits for this lock.
                    // Finish saving the partial reply before another chat is read.
                    if (assistantId != 0L) withContext(NonCancellable) {
                        val partial = reply.toString()
                        runCatching { conversations.updateContent(assistantId, partial, sourcesJson) }
                        boundSession?.let { runCatching { conversations.touch(it, System.currentTimeMillis()) } }
                        runCatching { publishConversations() }
                    }
                    if (runId == generationId) uiState.update { it.copy(generating = false, status = "") }
                }
                if (alive()) {
                    val error = failure
                    if (error == null) emitVoice { it.onComplete() } else emitVoice { it.onError(error) }
                }
            }
        }
        return generation
    }

    private fun lookupSearch(
        query: String,
        generationId: Long,
        alive: () -> Boolean,
    ): dev.cartridge.search.SearchDigest? {
        if (!alive() || runId != generationId) throw CancellationException()
        showPhase(generationId, StatusSearching, alive)
        val outcome = webSearch.lookup(query, { uiState.value.searchConfig() }) { alive() && runId == generationId }
        if (outcome.offline) {
            uiState.update { if (runId == generationId) it.copy(hint = message(R.string.status_search_failed)) else it }
            return null
        }
        return outcome.digest
    }

    private fun showPhase(generationId: Long, status: String, alive: () -> Boolean) {
        uiState.update { state ->
            if (runId == generationId && alive()) state.copy(status = status) else state
        }
    }

    private fun appendToken(piece: String, alive: Boolean, sentAt: Long): Boolean {
        if (!alive) return false
        uiState.update { state ->
            val messages = state.messages.toMutableList()
            val last = messages.lastOrNull()
            if (last == null || last.role != "assistant") return@update state.copy(status = "")
            val firstToken = last.text.isEmpty()
            messages[messages.lastIndex] = last.copy(text = last.text + piece)
            val ttft = if (firstToken) {
                android.os.SystemClock.elapsedRealtime() - sentAt
            } else {
                state.telemetry.ttftMs
            }
            state.copy(messages = messages, status = "", telemetry = state.telemetry.copy(ttftMs = ttft))
        }
        return true
    }
}

internal fun ChatUiState.matchesTurn(snapshot: ChatUiState): Boolean =
    sessionId == snapshot.sessionId && mountedId == snapshot.mountedId &&
        modelSha256.equals(snapshot.modelSha256, ignoreCase = true)

internal fun ChatUiState.searchConfig() = SearchConfig(
    provider = if (searchProvider == "searxng") SearchProvider.SEARXNG else SearchProvider.TAVILY,
    tavilyKey = tavilyKey,
    searxngUrl = searxngUrl,
)
