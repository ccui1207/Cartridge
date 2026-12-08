package dev.cartridge.ui.adaptive

/**
 * Normalizes a microphone level into `0..1`.
 *
 * Clamp window: **[-2, 10]**. The attached recognizer
 * (`SpeechRecognizer.onRmsChanged`) idles near -2 and rises toward about 10
 * while someone is speaking. That is the scale stored on `VoicePresentation.rmsDb`,
 * not a -60..0 dBFS meter. Readings at or below -2 are silence. Non-finite
 * values (NaN, ±Infinity) are silence as well. Readings at or above 10 are full scale.
 */
internal const val RmsDbFloor = -2f

internal const val RmsDbCeiling = 10f

internal fun normalizeRmsDb(rmsDb: Float): Float {
    if (!rmsDb.isFinite()) return 0f
    if (rmsDb <= RmsDbFloor) return 0f
    if (rmsDb >= RmsDbCeiling) return 1f
    return (rmsDb - RmsDbFloor) / (RmsDbCeiling - RmsDbFloor)
}
