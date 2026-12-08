package dev.cartridge.ui.trial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrialTasksTest {
    @Test
    fun trialBaseIsThePublishedTextModel() {
        assertTrue(TrialTasks.baseSha256().length == 64)
        assertTrue(TrialTasks.baseBytes() > 0L)
        assertEquals("下载并试用 · 2.0 GB", TrialTasks.downloadLabel(alreadyInstalled = false))
        assertEquals("开始试用", TrialTasks.downloadLabel(alreadyInstalled = true))
    }

    @Test
    fun bothTasksShareExamplesThatCanBeFilled() {
        assertEquals(listOf("巡检记录", "交接清单"), TrialTasks.tasks.map { it.title })
        TrialTasks.tasks.forEach { task ->
            assertTrue(task.example.isNotBlank())
            assertTrue(task.prompt.contains("JSON"))
        }
    }

    @Test
    fun readableFieldsAndJsonComeFromTheSameObject() {
        val task = TrialTasks.task("inspection")!!
        val text = "结果如下 {\"site\":\"A\",\"item\":\"消防栓\",\"result\":\"偏低\",\"note\":\"复检\"}"
        assertEquals("A", readableTrialFields(task, text)?.first { it.first == "站点" }?.second)
        val handover = TrialTasks.task("handover")!!
        val listed = """{"shift":"夜班","pending":["两张未关闭的告警"],"owner":"李工","risk":"明早高峰前未处理"}"""
        assertEquals("两张未关闭的告警", readableTrialFields(handover, listed)?.first { it.first == "未完成" }?.second)
        assertTrue(trialJsonText(text)!!.contains("消防栓"))
        assertNull(readableTrialFields(task, "只有说明，没有结构"))
    }

    @Test
    fun renderedFieldsStayWithTheJsonThatProducedThem() {
        val text = """{"site":"A","item":"消防栓","result":"偏低","note":"复检"}"""
        val task = trialTaskFor(text, null)
        assertEquals("inspection", task?.id)
        assertEquals("A", readableTrialFields(task!!, text)?.first { it.first == "站点" }?.second)
    }

    @Test
    fun storedTaskWinsEvenWhenTheReplyIsInvalidOrHasTheWrongFields() {
        assertEquals("inspection", trialTaskFor("没有生成 JSON", "inspection")?.id)
        assertEquals("inspection", trialTaskFor("""{"owner":"李工"}""", "inspection")?.id)
        assertNull(trialTaskFor("没有生成 JSON", null))
    }

    @Test
    fun failureHintTellsTheUserToRetryTheExample() {
        assertTrue(trialFailureHint("").contains("再试"))
        assertTrue(trialFailureHint("生成失败").contains("示例"))
    }

    @Test
    fun modeLabelStaysHonestWithoutACartridge() {
        assertEquals("基座提示词试用，未挂载卡带", trialModeLabel(null))
        assertEquals("卡带 · hello", trialModeLabel("hello"))
        assertTrue(showsTrialTasks(modelReady = true, modelSha256 = TrialTasks.baseSha256()))
        assertTrue(!showsTrialTasks(modelReady = false, modelSha256 = TrialTasks.baseSha256()))
        assertTrue(!showsTrialTasks(modelReady = true, modelSha256 = "ab".repeat(32)))
    }
}
