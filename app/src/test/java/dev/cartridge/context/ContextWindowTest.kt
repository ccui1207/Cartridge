package dev.cartridge.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextWindowTest {
    private val system = "Answer in JSON."

    @Test
    fun keepsSystemPromptAndStartsWithUserWhenRoundsAreCut() {
        val history = (1..8).flatMap { index ->
            listOf(
                ContextMessage("user", "question $index " + "x".repeat(80)),
                ContextMessage("assistant", "answer $index"),
            )
        }

        val plan = planPrompt(history, system, maxChars = 3000, maxRounds = 6)

        assertEquals(system, plan.system)
        assertEquals("user", plan.turns.first().role)
        assertTrue(plan.turns.none { it.content.contains("question 1") })
        assertTrue(plan.turns.any { it.content.contains("question 8") })
        assertNull(plan.imagePath)
    }

    @Test
    fun charBudgetDropsOlderRoundsButNeverTheSystemPrompt() {
        val history = (1..4).flatMap { index ->
            listOf(
                ContextMessage("user", "U$index-" + "a".repeat(100)),
                ContextMessage("assistant", "A$index"),
            )
        }

        val plan = planPrompt(history, "  $system  ", maxChars = 150, maxRounds = 6)

        assertEquals(system, plan.system)
        assertEquals("user", plan.turns.first().role)
        assertTrue(plan.turns.last { it.role == "user" }.content.contains("U4"))
        assertTrue(plan.turns.none { it.content.contains("U1-") })
        assertTrue(plan.turns.sumOf { it.content.length } <= 150)
    }

    @Test
    fun replacesHistoricalImagesAndEncodesOnlyTheLatest() {
        val history = listOf(
            ContextMessage("user", "look", "chat_images/old.jpg"),
            ContextMessage("assistant", "I see it"),
            ContextMessage("user", "", "chat_images/mid.jpg"),
            ContextMessage("assistant", "next"),
            ContextMessage("user", "what changed?", "chat_images/new.jpg"),
        )

        val plan = planPrompt(history, system)

        assertEquals(system, plan.system)
        assertEquals("[Image]\nlook", plan.turns[0].content)
        assertNull(plan.turns[0].imagePath)
        assertEquals("[Image]", plan.turns[2].content)
        assertEquals("what changed?", plan.turns.last().content)
        assertEquals("chat_images/new.jpg", plan.imagePath)
    }

    @Test
    fun plainFollowUpDoesNotResendAnOlderImage() {
        val history = listOf(
            ContextMessage("user", "a photo", "chat_images/only.jpg"),
            ContextMessage("assistant", "described"),
            ContextMessage("user", "and the title?"),
        )

        val plan = planPrompt(history, system)

        assertNull(plan.imagePath)
        assertEquals("[Image]\na photo", plan.turns.first().content)
        assertEquals("and the title?", plan.turns.last().content)
    }
}
