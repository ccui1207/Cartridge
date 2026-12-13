package dev.cartridge.cartridge

import dev.cartridge.data.catalog.CapabilityCatalog

/** Only these fixed asset names may enter the normal archive importer. */
internal object BundledCartridges {
    val ids = listOf("issue-triage", "sentiment")

    fun available(baseSha: String, installedIds: Collection<String>): List<String> {
        val recommended = CapabilityCatalog.artifact("qwen25-3b-q4km") ?: return emptyList()
        if (baseSha.isBlank() || !baseSha.equals(recommended.sha256, ignoreCase = true)) return emptyList()
        return ids.filterNot { it in installedIds }
    }
}
