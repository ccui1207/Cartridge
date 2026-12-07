package dev.cartridge.engine

internal val ThreadChoices = intArrayOf(2, 4, 6, 8)

/** Nearest of 2 / 4 / 6 / 8. Ties stay on the smaller choice. */
internal fun snapThreadCount(requested: Int): Int {
    var best = ThreadChoices[0]
    var bestDistance = kotlin.math.abs(requested - best)
    for (choice in ThreadChoices) {
        val distance = kotlin.math.abs(requested - choice)
        if (distance < bestDistance) {
            best = choice
            bestDistance = distance
        }
    }
    return best
}

/** Prefer big cores: `min(6, max(2, cores / 2))`, then snap onto the settings choices. */
internal fun defaultThreadCount(cores: Int): Int {
    val guess = if (cores <= 0) 4 else minOf(6, maxOf(2, cores / 2))
    return snapThreadCount(guess)
}
