package dev.cartridge

import java.util.Locale

/** For diagnostics produced by Kotlin code that has no Android Context. */
internal fun localized(zh: String, en: String): String =
    if (Locale.getDefault().language == "zh") zh else en
