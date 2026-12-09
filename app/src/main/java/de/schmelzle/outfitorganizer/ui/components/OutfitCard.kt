package de.schmelzle.outfitorganizer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.schmelzle.outfitorganizer.model.Outfit
import de.schmelzle.outfitorganizer.model.Tag
import de.schmelzle.outfitorganizer.util.ImageStorage
import java.io.File

private val TagShape = RoundedCornerShape(8.dp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OutfitCard(outfit: Outfit, onClick: () -> Unit) {
    val context = LocalContext.current
    // Grid laedt das Thumbnail. Fehlt es (z. B. vor dem Backfill), wird auf das Original
    // zurueckgefallen, ohne auf dem Main-Thread File.exists() aufzurufen.
    var useOriginal by remember(outfit.imagePath) { mutableStateOf(false) }
    val request = remember(outfit.imagePath, useOriginal) {
        val path = if (useOriginal) outfit.imagePath else ImageStorage.thumbPathFor(outfit.imagePath)
        ImageRequest.Builder(context)
            .data(File(path))
            .memoryCacheKey(path)
            .apply { if (!useOriginal) listener(onError = { _, _ -> useOriginal = true }) }
            .build()
    }

    Card(
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column {
            AsyncImage(
                model = request,
                contentDescription = "Outfit Bild",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f)
            )
            if (outfit.tags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(6.dp)
                ) {
                    outfit.tags.forEach { tag -> TagLabel(tag) }
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/**
 * Leichtgewichtiges, nicht interaktives Tag-Label.
 * Ersetzt SuggestionChip (Ripple, InteractionSource, Semantics, 32-dp-Mindesthoehe),
 * das beim Scrollen fuer jede neu sichtbare Karte teuer zu komponieren war.
 */
@Composable
private fun TagLabel(tag: Tag) {
    Text(
        text = tag.label,
        fontSize = 10.sp,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.primaryContainer, TagShape)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}
