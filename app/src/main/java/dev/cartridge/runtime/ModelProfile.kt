package dev.cartridge.runtime

import dev.cartridge.data.catalog.CapabilityCatalog
import dev.cartridge.data.modality.DetectedModelProfile
import dev.cartridge.data.modality.GgufHeader
import dev.cartridge.data.modality.GgufHeaderInspector
import dev.cartridge.data.modality.ProjectorKind
import dev.cartridge.data.modality.classifyProjector
import dev.cartridge.data.modality.detectModelModality

/** Read the actual binding on every mount. Replacing a projector can reuse its file path. */
internal fun RuntimeModel.detectProfile(header: GgufHeader): DetectedModelProfile {
    val kind = projector?.let {
        runCatching { classifyProjector(GgufHeaderInspector.inspect(it)) }.getOrDefault(ProjectorKind.UNKNOWN)
    } ?: ProjectorKind.UNKNOWN
    return detectModelModality(
        header, CapabilityCatalog.modalityForSha(sha256), projector != null, kind,
    )
}
