package dev.cartridge.ui

import dev.cartridge.cartridge.CartridgeArchive
import dev.cartridge.cartridge.CartridgeFormatException
import dev.cartridge.data.modality.DetectedModelProfile
import dev.cartridge.data.modality.ModelModality
import dev.cartridge.ui.adaptive.ChatShell
import dev.cartridge.ui.adaptive.chatShell
import dev.cartridge.ui.chat.parseClassification
import org.junit.Assert.*
import org.junit.Test

class CartridgeUiTest {
    private val text = DetectedModelProfile(ModelModality.TEXT, null, false, false, "test")
    private val schema = """"schema_version":1,"interface":"classification","labels":["yes","no"]"""
    private fun card(fields: String, hasGrammar: Boolean = true) = CartridgeArchive.parseManifest(
        """{
            "id":"custom","name":"Custom","version":"1","base_model_sha256":"abcdef",
            "adapter_file":"a.gguf","scale":1,"sampling":{"temperature":0,"top_p":1},
            ${if (hasGrammar) """"grammar_file":"g.gbnf",""" else ""}
            $fields
        }""",
    )

    @Test fun modelCapabilitiesTakePriorityOverCardLayout() {
        val classifier = card(schema)
        assertEquals(ChatShell.CLASSIFICATION, chatShell(text, classifier))
        assertEquals(ChatShell.TEXT, chatShell(text, null))
        assertEquals(ChatShell.MATH, chatShell(text, card(""""interface":"math"""")))
        assertEquals(ChatShell.TEXT, chatShell(text.copy(mathSpecialist = true), card(""""interface":"chat"""")))
        assertEquals(ChatShell.REALTIME_VOICE, chatShell(text.copy(modality = ModelModality.REALTIME_VOICE), classifier))
        assertEquals(ChatShell.MULTIMODAL_VISION, chatShell(text.copy(modality = ModelModality.MULTIMODAL_VISION), classifier))
    }

    @Test fun malformedDeclarationsAreRejected() {
        for (fields in listOf(
            """"schema_version":2""", """"schema_version":"1"""", """"schema_version":1,"interface":"other"""",
            schema.replace("no", "yes"), schema.replace("no", " "), schema.replace("yes", "x".repeat(33)),
            schema.replace("\"yes\"", "1"), schema.replace("classification", "chat"),
        )) assertThrows(CartridgeFormatException::class.java) { card(fields) }
        assertThrows(CartridgeFormatException::class.java) { card(schema, false) }
    }

    @Test fun onlyCompleteResultsFromTheAllowedSetAreHighlighted() {
        val labels = card(schema).labels
        assertEquals("yes", parseClassification("""{"label":"yes"}""", labels))
        for (value in listOf("""{"label":"yes" """, """{"label":"other"}""", """{"label":1}""",
            """{"label":"yes","extra":true}""", "yes")) {
            assertNull(parseClassification(value, labels))
        }
    }

    @Test fun classificationPrefillsOnlyTheCurrentInputWhileChatRetainsHistory() {
        val turns = listOf(ChatMessage("user", "old"), ChatMessage("assistant", "result"), ChatMessage("user", "new"))
        val single = planTurn(ChatShell.CLASSIFICATION, turns, "classify", 2048)
        assertEquals("classify", single.system)
        assertEquals("new", single.turns.single().content)
        assertEquals(3, planTurn(ChatShell.TEXT, turns, "chat", 2048).turns.size)
    }
}
