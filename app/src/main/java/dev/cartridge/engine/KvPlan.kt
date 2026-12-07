package dev.cartridge.engine

/**
 * KV reuse decisions shared with `LlamaEngine`.
 *
 * A full reset clears the cache. Otherwise the engine keeps the common prefix,
 * drops a middle span when the prompt nears `n_ctx`, and prefills only the tail.
 */
internal fun shouldResetKv(
    sessionId: Long,
    activeSessionId: Long,
    cartridgeChanged: Boolean,
    hasImage: Boolean,
    cancelled: Boolean,
): Boolean {
    return cancelled || cartridgeChanged || hasImage || sessionId < 0L || sessionId != activeSessionId
}

internal fun commonPrefixLength(cached: List<Int>, prompt: List<Int>): Int {
    val limit = minOf(cached.size, prompt.size)
    var index = 0
    while (index < limit && cached[index] == prompt[index]) {
        index += 1
    }
    return index
}

/** Tokens removed from the cached tail when the prompt forks. Null when the cache is already a prefix. */
internal fun forkTrimStart(prefixLength: Int, cachedSize: Int): Int? {
    return if (prefixLength < cachedSize) prefixLength else null
}

/**
 * How many tokens to drop after [nKeep] so the prompt fits in `nCtx - reserve`.
 * Returns 0 when no trim is needed, and -1 when the kept prefix cannot fit.
 */
internal fun windowDiscard(promptLength: Int, nKeep: Int, nCtx: Int, reserve: Int = 256): Int {
    val keep = nKeep.coerceIn(0, promptLength)
    val limit = (nCtx - reserve).coerceAtLeast(1)
    if (promptLength <= limit) return 0
    val overflow = promptLength - limit
    val maxDiscard = promptLength - keep - 1
    if (maxDiscard <= 0) return -1
    return minOf(overflow, maxDiscard)
}

internal data class KvWindowShift(
    val removeStart: Int,
    val removeEnd: Int,
    val shiftStart: Int,
    val delta: Int,
)

/** Positions passed to `llama_memory_seq_rm` / `llama_memory_seq_add` (seq 0, shift end -1). */
internal fun windowShift(nKeep: Int, nDiscard: Int): KvWindowShift {
    return KvWindowShift(
        removeStart = nKeep,
        removeEnd = nKeep + nDiscard,
        shiftStart = nKeep + nDiscard,
        delta = -nDiscard,
    )
}

/** Cached prefix that still matches the prompt after the middle span is removed. */
internal fun reuseAfterWindow(prefixLength: Int, nKeep: Int, nDiscard: Int): Int {
    if (nDiscard <= 0) return prefixLength
    if (prefixLength <= nKeep) return prefixLength
    val overlap = minOf(nDiscard, prefixLength - nKeep)
    return prefixLength - overlap
}
