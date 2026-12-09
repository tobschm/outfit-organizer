package de.schmelzle.outfitorganizer.ui

import android.app.Application
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.schmelzle.outfitorganizer.data.OutfitDatabase
import de.schmelzle.outfitorganizer.data.OutfitRepository
import de.schmelzle.outfitorganizer.model.Outfit
import de.schmelzle.outfitorganizer.model.Tag
import de.schmelzle.outfitorganizer.util.ImageStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Gefilterte Liste samt der Filter, mit denen sie entstanden ist. */
data class GalleryContent(
    val filters: Set<Tag> = emptySet(),
    val outfits: List<Outfit> = emptyList()
)

class OutfitViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = OutfitRepository(
        OutfitDatabase.getInstance(application).outfitDao()
    )

    val activeFilters = MutableStateFlow<Set<Tag>>(emptySet())

    val gallery: StateFlow<GalleryContent> = combine(
        repository.allOutfits,
        activeFilters
    ) { outfits, filters ->
        val matching = if (filters.isEmpty()) outfits
        else outfits.filter { outfit -> filters.all { it in outfit.tags } }
        GalleryContent(filters, matching)
    }
        // Entity-Mapping (Repository) und Filtern laufen so nicht auf dem Main-Thread
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GalleryContent())

    init {
        // Thumbnails fuer Fotos nachziehen, die vor Version 1.2 importiert wurden
        viewModelScope.launch { ImageStorage.ensureThumbnails(application) }
    }

    // Index into gallery.outfits; null = overlay not visible
    private val _selectedIndex = MutableStateFlow<Int?>(null)
    val selectedIndex: StateFlow<Int?> = _selectedIndex

    fun toggleFilter(tag: Tag) {
        activeFilters.value = activeFilters.value.toMutableSet().apply {
            if (contains(tag)) remove(tag) else add(tag)
        }
        // If the selected outfit is no longer in the filtered list, close the overlay
        _selectedIndex.value?.let { idx ->
            if (idx >= gallery.value.outfits.size) _selectedIndex.value = null
        }
    }

    fun selectOutfit(index: Int) {
        _selectedIndex.value = index
    }

    fun clearSelection() {
        _selectedIndex.value = null
    }

    fun showNext() {
        val current = _selectedIndex.value ?: return
        val max = gallery.value.outfits.lastIndex
        _selectedIndex.value = if (current < max) current + 1 else null
    }

    fun showPrevious() {
        val current = _selectedIndex.value ?: return
        _selectedIndex.value = if (current > 0) current - 1 else null
    }

    fun deleteSelectedOutfit() {
        val index = _selectedIndex.value ?: return
        val outfit = gallery.value.outfits.getOrNull(index) ?: return
        // Groesse vor dem Loeschen festhalten: Nach den suspendierenden Aufrufen kann die
        // Liste bereits per Flow aktualisiert sein, und "size - 1" waere dann doppelt abgezogen.
        val newSize = gallery.value.outfits.size - 1
        viewModelScope.launch {
            repository.deleteOutfit(outfit.id)
            ImageStorage.delete(outfit.imagePath)
            // After deletion, the list will update via Flow.
            // Adjust the selected index: stay at same index (now points to next item),
            // or close if the list becomes empty or we were at the last item.
            _selectedIndex.value = when {
                newSize == 0 -> null
                index >= newSize -> newSize - 1
                else -> index
            }
        }
    }

    fun toggleOutfitTag(tag: Tag) {
        val index = _selectedIndex.value ?: return
        val outfit = gallery.value.outfits.getOrNull(index) ?: return
        val newTags = outfit.tags.toMutableSet().apply {
            if (contains(tag)) remove(tag) else add(tag)
        }
        viewModelScope.launch {
            repository.updateOutfitTags(outfit.id, newTags)
        }
    }

    fun importOutfit(uri: Uri, tags: Set<Tag>) {
        viewModelScope.launch {
            // NonCancellable: Wird die Activity waehrend des Kopierens beendet,
            // soll der Import trotzdem in der Datenbank landen.
            withContext(NonCancellable) {
                try {
                    val path = ImageStorage.copyToAppStorage(getApplication(), uri)
                    repository.insertOutfit(path, tags)
                } catch (e: Exception) {
                    Log.w("OutfitViewModel", "Import fehlgeschlagen", e)
                    Toast.makeText(
                        getApplication(),
                        "Foto konnte nicht importiert werden",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
}
