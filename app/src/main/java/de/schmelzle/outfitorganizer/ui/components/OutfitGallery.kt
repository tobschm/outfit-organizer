package de.schmelzle.outfitorganizer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.schmelzle.outfitorganizer.model.Outfit
import de.schmelzle.outfitorganizer.model.Tag

@Composable
fun OutfitGallery(
    outfits: List<Outfit>,
    filters: Set<Tag>,
    onOutfitClick: (index: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val gridState = rememberLazyGridState()
    // Nach einem Filterwechsel oben beginnen. Sonst folgt die Scrollposition wegen der Keys
    // dem bisher ersten sichtbaren Outfit. filters kommt zusammen mit der passenden Liste an.
    val shownFilters = remember { arrayOf(filters) }
    SideEffect {
        if (shownFilters[0] != filters) {
            shownFilters[0] = filters
            gridState.requestScrollToItem(0)
        }
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxSize()
    ) {
        itemsIndexed(
            items = outfits,
            key = { _, outfit -> outfit.id },
            contentType = { _, _ -> "outfit" }
        ) { index, outfit ->
            OutfitCard(outfit = outfit, onClick = { onOutfitClick(index) })
        }
    }
}
