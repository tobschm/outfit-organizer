package de.schmelzle.outfitorganizer.model

import androidx.compose.runtime.Immutable

// @Immutable: Set<Tag> ist fuer Compose sonst instabil. Dann werden Karten bei jeder
// DB-Emission neu komponiert, weil das Repository neue Instanzen erzeugt.
// Mit @Immutable vergleicht Compose per equals(), und unveraenderte Karten werden uebersprungen.
@Immutable
data class Outfit(
    val id: Long,
    val imagePath: String,
    val tags: Set<Tag>
)
