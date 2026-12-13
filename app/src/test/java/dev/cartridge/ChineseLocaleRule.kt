package dev.cartridge

import org.junit.rules.ExternalResource
import java.util.Locale

/** Pin Chinese copy assertions without changing the locale of the next test. */
class ChineseLocaleRule : ExternalResource() {
    private lateinit var previous: Locale

    override fun before() {
        previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
    }

    override fun after() = Locale.setDefault(previous)
}
