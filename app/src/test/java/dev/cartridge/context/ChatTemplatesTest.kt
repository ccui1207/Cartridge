package dev.cartridge.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTemplatesTest {
    private val turns = listOf(
        PromptTurn("user", "你好"),
        PromptTurn("assistant", "你好！"),
        PromptTurn("user", "再说一句"),
    )

    @Test
    fun everyTemplateEndsWithAnAssistantPrefix() {
        val endings = mapOf(
            PromptTemplate.CHATML to "<|im_start|>assistant\n",
            PromptTemplate.LLAMA3 to "<|start_header_id|>assistant<|end_header_id|>\n\n",
            PromptTemplate.GEMMA to "<start_of_turn>model\n",
            PromptTemplate.PHI3 to "<|assistant|>\n",
            PromptTemplate.ALPACA to "### Response:\n",
            PromptTemplate.PLAIN to "Assistant: ",
        )
        for ((template, ending) in endings) {
            val prompt = renderPromptTemplate(template, "你是助手", turns)
            assertTrue("$template must end with its assistant prefix", prompt.endsWith(ending))
        }
        assertTrue(renderPromptTemplate(PromptTemplate.MISTRAL, "你是助手", turns).endsWith("[/INST]"))
    }

    @Test
    fun chatmlKeepsSystemAndTurns() {
        val prompt = renderPromptTemplate(PromptTemplate.CHATML, "系统", turns)
        assertTrue(prompt.startsWith("<|im_start|>system\n系统<|im_end|>\n"))
        assertTrue(prompt.contains("<|im_start|>user\n你好<|im_end|>\n"))
        assertTrue(prompt.contains("<|im_start|>assistant\n你好！<|im_end|>\n"))
    }

    @Test
    fun llama3UsesHeaderBlocks() {
        val prompt = renderPromptTemplate(PromptTemplate.LLAMA3, "系统", turns)
        assertTrue(prompt.contains("<|start_header_id|>system<|end_header_id|>\n\n系统<|eot_id|>"))
        assertTrue(prompt.contains("<|start_header_id|>user<|end_header_id|>\n\n你好<|eot_id|>"))
    }

    @Test
    fun gemmaMergesTheSystemPromptIntoTheFirstUserTurn() {
        val prompt = renderPromptTemplate(PromptTemplate.GEMMA, "系统", turns)
        assertTrue(prompt.contains("<start_of_turn>user\n系统\n\n你好<end_of_turn>\n"))
        assertFalse(prompt.contains("system"))
    }

    @Test
    fun phiAndAlpacaUseTheirOwnMarkers() {
        assertTrue(renderPromptTemplate(PromptTemplate.PHI3, "系统", turns).contains("<|system|>\n系统<|end|>"))
        assertTrue(renderPromptTemplate(PromptTemplate.ALPACA, "系统", turns).contains("### Instruction:\n你好"))
        assertTrue(renderPromptTemplate(PromptTemplate.PLAIN, "系统", turns).contains("System: 系统"))
    }

    @Test
    fun guessingPrefersTheModelFamily() {
        assertEquals(PromptTemplate.GEMMA, guessPromptTemplate("gemma3", "gemma-3-4b"))
        assertEquals(PromptTemplate.LLAMA3, guessPromptTemplate("llama", "Llama-3.2-3B-Instruct"))
        assertEquals(PromptTemplate.MISTRAL, guessPromptTemplate("mistral", "Mistral-7B-Instruct"))
        assertEquals(PromptTemplate.PHI3, guessPromptTemplate("phi3", "Phi-3-mini"))
        assertEquals(PromptTemplate.CHATML, guessPromptTemplate("qwen2", "Qwen2.5-3B-Instruct"))
        assertEquals(PromptTemplate.CHATML, guessPromptTemplate(null, "unknown-model"))
    }

    @Test
    fun stopStringsCoverTheTemplateMarkers() {
        assertTrue(promptStopStrings(PromptTemplate.LLAMA3).contains("<|eot_id|>"))
        assertTrue(promptStopStrings(PromptTemplate.GEMMA).contains("<end_of_turn>"))
        assertTrue(promptStopStrings(PromptTemplate.AUTO).contains("<|im_end|>"))
        assertTrue(promptStopStrings(PromptTemplate.CHATML, listOf("自定义")).contains("自定义"))
    }

    @Test
    fun stopFilterDropsTheMarker() {
        val filter = StreamStopFilter(listOf("<|im_end|>"))
        assertEquals("你好", filter.push("你好"))
        assertEquals("", filter.push("<|im_end|>"))
        assertTrue(filter.stopped)
        assertEquals("", filter.push("后面的内容"))
    }

    @Test
    fun stopFilterHoldsBackAPartialMarker() {
        val filter = StreamStopFilter(listOf("<|im_end|>"))
        assertEquals("", filter.push("<|im"))
        assertEquals("", filter.push("_end|>"))
        assertTrue(filter.stopped)
    }

    @Test
    fun stopFilterEmitsTextBeforeAMarkerInsideOnePiece() {
        val filter = StreamStopFilter(listOf("<|eot_id|>"))
        assertEquals("答案", filter.push("答案<|eot_id|>多余"))
        assertTrue(filter.stopped)
    }

    @Test
    fun stopFilterFlushesPendingPrefixesWhenStoppingNormally() {
        val filter = StreamStopFilter(listOf("<|im_end|>"))
        assertEquals("", filter.push("<|im"))
        assertEquals("<|im", filter.flush())
        assertFalse(filter.stopped)
        val plain = StreamStopFilter(emptyList())
        assertEquals("全部", plain.push("全部"))
    }
}
