package dev.cartridge.ui

import dev.cartridge.context.ContextMessage
import dev.cartridge.context.PromptPlan
import dev.cartridge.context.PromptTemplate
import dev.cartridge.context.PromptTurn
import dev.cartridge.search.SearchDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnInferenceTest {
    private val turns = listOf(PromptTurn("user", "hello"))

    @Test
    fun explicitTemplateSkipsNativeRenderer() {
        var called = false
        val state = ChatUiState(promptTemplate = PromptTemplate.CHATML)
        val result = state.renderPrompt(turns, "system") { _, _ ->
            called = true
            "native"
        }
        assertFalse(called)
        assertEquals(PromptTemplate.CHATML, result.template)
        assertTrue(result.text.contains("<|im_start|>user\nhello"))
    }

    @Test
    fun automaticTemplatePreservesSystemAndRoleOrder() {
        val result = ChatUiState().renderPrompt(turns, "instruction") { roles, content ->
            assertEquals(listOf("system", "user"), roles.toList())
            assertEquals(listOf("instruction", "hello"), content.toList())
            "native"
        }
        assertEquals(RenderedPrompt("native", PromptTemplate.AUTO), result)
    }

    @Test
    fun unusableNativeTemplateFallsBackToModelFamily() {
        val state = ChatUiState(modelLabel = "gemma-3")
        val missing = state.renderPrompt(turns, "") { _, _ -> error("no template") }
        val blank = state.renderPrompt(turns, "") { _, _ -> " " }
        assertEquals(PromptTemplate.GEMMA, missing.template)
        assertTrue(missing.text.contains("hello"))
        assertEquals(missing, blank)
    }

    @Test
    fun onlyLatestUserGetsSearchAndImageContext() {
        val plan = PromptPlan(
            system = "",
            turns = listOf(
                ContextMessage("user", "previous", "old.jpg"),
                ContextMessage("assistant", "answer"),
                ContextMessage("user", "", "new.jpg"),
            ),
            imagePath = "new.jpg",
        )
        val result = plan.promptTurns(SearchDigest("context", emptyList()), { "describe" }, { "<image>" })
        assertEquals("previous", result[0].content)
        assertEquals("answer", result[1].content)
        assertTrue(result.last().content.startsWith("<image>\n"))
        assertTrue(result.last().content.contains("context"))
        assertTrue(result.last().content.endsWith("describe"))
    }

    @Test
    fun queuedTurnCannotMoveBetweenModelsCartridgesOrSessions() {
        val state = ChatUiState(modelSha256 = "ab", mountedId = "one", sessionId = 1L)
        assertTrue(state.copy(modelSha256 = "AB", draft = "edited").matchesTurn(state))
        assertFalse(state.copy(modelSha256 = "cd").matchesTurn(state))
        assertFalse(state.copy(mountedId = null).matchesTurn(state))
        assertFalse(state.copy(sessionId = 2L).matchesTurn(state))
    }
}
