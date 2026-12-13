package dev.cartridge.ui.chat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.cartridge.R
import dev.cartridge.ui.trial.TrialTasks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ChatLocalizationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    @Config(qualifiers = "en-rUS")
    fun englishProgressAndComparisonPrompt() {
        assertEquals("Downloading · 42%", context.getString(R.string.ui_downloading, 42))
        assertEquals(
            "After the update the gallery crashes every time. So frustrating!",
            context.getString(R.string.ui_demo_prompt),
        )
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun chineseProgressAndComparisonPrompt() {
        assertEquals("正在下载 · 42%", context.getString(R.string.ui_downloading, 42))
        assertEquals("更新后每次打开相册就闪退，太糟糕了。", context.getString(R.string.ui_demo_prompt))
    }

    @Test
    fun suggestionsRequireAMountedDemoAndMatchingBase() {
        val base = TrialTasks.baseSha256()
        assertEquals(R.string.ui_triage_hint, demoHint("issue-triage", base))
        assertEquals(R.string.ui_sentiment_hint, demoHint("sentiment", base.uppercase()))
        assertNull(demoHint("issue-triage", "00".repeat(32)))
        assertNull(demoHint("sentiment", ""))
        assertNull(demoHint("custom", base))
        assertNull(demoHint(null, base))
    }
}
