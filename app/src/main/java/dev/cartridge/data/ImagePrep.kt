package dev.cartridge.data

internal const val kImageMaxEdge = 672
internal const val kJpegQuality = 85

internal fun scaledSize(width: Int, height: Int, maxEdge: Int = kImageMaxEdge): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return 1 to 1
    val longEdge = maxOf(width, height)
    if (longEdge <= maxEdge) return width to height
    val scale = maxEdge.toDouble() / longEdge.toDouble()
    return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
}

/** Power-of-two sample so the first decode stays near the long-edge limit. */
internal fun decodeSampleSize(width: Int, height: Int, maxEdge: Int = kImageMaxEdge): Int {
    var sample = 1
    var wide = width
    var high = height
    while (wide / 2 >= maxEdge || high / 2 >= maxEdge) {
        wide /= 2
        high /= 2
        sample *= 2
        if (sample >= 32) break
    }
    return sample
}
