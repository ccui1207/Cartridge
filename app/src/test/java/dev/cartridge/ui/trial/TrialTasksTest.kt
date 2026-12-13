package dev.cartridge.ui.trial

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.cartridge.R
import dev.cartridge.data.formatBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN")
class TrialTasksTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun trialBaseIsThePublishedTextModel() {
        assertTrue(TrialTasks.baseSha256().length == 64)
        assertTrue(TrialTasks.baseBytes() > 0L)
        assertEquals("下载 Qwen2.5-3B · 2.0 GB", context.getString(R.string.ui_download_model, formatBytes(TrialTasks.baseBytes())))
        assertEquals("打开 Qwen2.5-3B", context.getString(R.string.ui_open_model))
    }

    @Test
    fun olderConversationsKeepTheirLocalizedFields() {
        assertEquals(listOf("巡检记录", "交接清单"), TrialTasks.tasks.map { context.getString(it.title) })
        TrialTasks.tasks.forEach { task ->
            assertTrue(task.fields.all { context.getString(it.label).isNotBlank() })
        }
    }

    @Test
    fun readableFieldsAndJsonComeFromTheSameObject() {
        val task = TrialTasks.task("inspection")!!
        val text = "结果如下 {\"site\":\"A\",\"item\":\"消防栓\",\"result\":\"偏低\",\"note\":\"复检\"}"
        assertEquals("A", readableTrialFields(task, text)?.first { context.getString(it.first) == "站点" }?.second)
        val handover = TrialTasks.task("handover")!!
        val listed = """{"shift":"夜班","pending":["两张未关闭的告警"],"owner":"李工","risk":"明早高峰前未处理"}"""
        assertEquals("两张未关闭的告警", readableTrialFields(handover, listed)?.first { context.getString(it.first) == "未完成" }?.second)
        assertTrue(trialJsonText(text)!!.contains("消防栓"))
        assertNull(readableTrialFields(task, "只有说明，没有结构"))
    }

    @Test
    fun renderedFieldsStayWithTheJsonThatProducedThem() {
        val text = """{"site":"A","item":"消防栓","result":"偏低","note":"复检"}"""
        val task = trialTaskFor(text, null)
        assertEquals("inspection", task?.id)
        assertEquals("A", readableTrialFields(task!!, text)?.first { context.getString(it.first) == "站点" }?.second)
    }

    @Test
    fun storedTaskWinsEvenWhenTheReplyIsInvalidOrHasTheWrongFields() {
        assertEquals("inspection", trialTaskFor("没有生成 JSON", "inspection")?.id)
        assertEquals("inspection", trialTaskFor("""{"owner":"李工"}""", "inspection")?.id)
        assertNull(trialTaskFor("没有生成 JSON", null))
    }

    @Test
    fun invalidJsonOffersTheOriginalReply() {
        assertTrue(context.getString(R.string.ui_trial_invalid).contains("查看原文"))
    }

    @Test
    fun modeLabelStaysHonestWithoutACartridge() {
        assertNull(trialTaskFor("""{"owner":"李工"}""", null))
        assertNull(trialTaskFor("""示例 {"site":"","item":"","result":"","note":""}""", null))
        assertTrue(showsTrialTasks(modelReady = true, modelSha256 = TrialTasks.baseSha256()))
        assertTrue(!showsTrialTasks(modelReady = false, modelSha256 = TrialTasks.baseSha256()))
        assertTrue(!showsTrialTasks(modelReady = true, modelSha256 = "ab".repeat(32)))
    }
}
