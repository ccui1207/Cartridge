package dev.cartridge.cartridge

import dev.cartridge.data.catalog.CapabilityCatalog
import java.io.File

/** Only these fixed asset names may enter the normal archive importer. */
internal object BundledCartridges {
    val ids = listOf("issue-triage", "sentiment")

    /** Upgrade only the known v0.5 assets in memory. Never replace user files or trust a name alone. */
    fun upgradeLegacy(card: CartridgeManifest, adapter: File): CartridgeManifest {
        if (card.schemaVersion != null || card.interfaceType != null || card.version != "1.0.0" ||
            card.grammarFile == null || card.id !in ids || card.id !in available(card.baseModelSha256, emptyList())
        ) return card
        val labels = when (card.id to sha256(adapter)) {
            "issue-triage" to "caa0086fd855ea1a662d079bc941dade9280f167a197ba55bf586fe635144d88" ->
                listOf("bug", "feature", "question")
            "sentiment" to "8125ef80a0b70d0818e692dd29a15b0c815fc1325c190de1d2a02dafb87eee2e" ->
                listOf("positive", "neutral", "negative")
            else -> return card
        }
        return card.copy(schemaVersion = 1, interfaceType = "classification", labels = labels)
    }

    fun available(baseSha: String, installedIds: Collection<String>): List<String> {
        val recommended = CapabilityCatalog.artifact("qwen25-3b-q4km") ?: return emptyList()
        if (baseSha.isBlank() || !baseSha.equals(recommended.sha256, ignoreCase = true)) return emptyList()
        return ids.filterNot { it in installedIds }
    }
}
