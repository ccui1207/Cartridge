package dev.cartridge.cartridge

import dev.cartridge.localized
import java.io.File

/**
 * Stages a cartridge beside the installed copy, checks the base hash, and asks the caller to
 * mount the staged adapter before the old directory is replaced. A failed mount or an invalid
 * archive leaves the previous directory in place.
 */
internal object CartridgeReplacement {
    fun replace(
        archive: File,
        destRoot: File,
        baseHash: String,
        previouslyMounted: InstalledCartridge?,
        mount: (InstalledCartridge?) -> Unit,
    ): InstalledCartridge {
        val staged = CartridgeArchive.stage(archive, destRoot)
        if (!staged.installed.manifest.baseModelSha256.equals(baseHash, ignoreCase = true)) {
            CartridgeArchive.discardStaged(staged)
            throw CartridgeFormatException(localized("卡带要求的基座 SHA-256 与当前模型不一致", "Cartridge requires a different base model SHA-256"))
        }
        try {
            mount(staged.installed)
        } catch (ex: Exception) {
            CartridgeArchive.discardStaged(staged)
            restoreMount(ex, previouslyMounted, mount)
            throw ex
        }
        val promoted = try {
            CartridgeArchive.promote(staged, destRoot)
        } catch (ex: Exception) {
            CartridgeArchive.discardStaged(staged)
            restoreMount(ex, previouslyMounted, mount)
            throw ex
        }
        return try {
            mount(promoted.installed)
            CartridgeArchive.discardBackup(promoted.backup)
            promoted.installed
        } catch (ex: Exception) {
            runCatching { CartridgeArchive.rollback(promoted, destRoot) }
                .onFailure(ex::addSuppressed)
            restoreMount(ex, previouslyMounted, mount)
            throw ex
        }
    }

    private fun restoreMount(
        failure: Exception,
        previouslyMounted: InstalledCartridge?,
        mount: (InstalledCartridge?) -> Unit,
    ) {
        runCatching { mount(previouslyMounted) }.onFailure(failure::addSuppressed)
    }
}
