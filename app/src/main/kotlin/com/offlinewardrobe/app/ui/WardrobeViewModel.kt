package com.offlinewardrobe.app.ui

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.offlinewardrobe.app.AppContainer
import com.offlinewardrobe.app.data.Settings
import com.offlinewardrobe.core.Combination
import com.offlinewardrobe.core.CombinationEngine
import com.offlinewardrobe.core.Edits
import com.offlinewardrobe.core.FiveDayPlanner
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.LaundryState
import com.offlinewardrobe.core.MirrorState
import com.offlinewardrobe.core.Outfit
import com.offlinewardrobe.core.OutfitWish
import com.offlinewardrobe.core.RankContext
import com.offlinewardrobe.core.RankedCombination
import com.offlinewardrobe.core.RulesEngine
import com.offlinewardrobe.core.WardrobePool
import com.offlinewardrobe.core.WardrobeSnapshot
import com.offlinewardrobe.core.lastWorn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.random.Random

data class Message(val text: String, val canUndo: Boolean = false)

data class MirrorUi(
    val wardrobe: WardrobeSnapshot,
    val mirror: MirrorState,
    /** What the mirror can show. Includes dirty pieces only when allowed or when editing an outfit that has them. */
    val pool: WardrobePool,
    /** What the combination count is based on. */
    val countPool: WardrobePool,
) {
    val editing: Outfit? get() = wardrobe.outfits.firstOrNull { it.id == mirror.editingOutfitId }
}

data class IdeasUi(
    val occasion: String?, val fullOutfits: Boolean, val total: Long, val ideas: List<RankedCombination>,
    val wish: String = "", val unknown: List<String> = emptyList(),
)

private data class IdeaFilter(val occasion: String? = null, val fullOutfits: Boolean = false, val wish: String = "")

class WardrobeViewModel(private val app: AppContainer) : ViewModel() {
    private val repository = app.repository
    private val newId = { UUID.randomUUID().toString() }

    val settings: StateFlow<Settings> = app.preferences.settings
    val undoLabel = repository.undoLabel
    val wardrobe: StateFlow<WardrobeSnapshot?> = repository.snapshots.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _today = MutableStateFlow(LocalDate.now())
    val today: StateFlow<LocalDate> = _today

    private val messageChannel = Channel<Message>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    private val mirror = MutableStateFlow(app.preferences.mirror)
    private val ideaFilter = MutableStateFlow(IdeaFilter())

    val mirrorUi: StateFlow<MirrorUi?> = combine(wardrobe.filterNotNull(), settings, mirror) { w, s, m ->
        val pool = poolFor(w, s, m)
        MirrorUi(w, m.reconciled(pool), pool, WardrobePool.of(w.garments, w.dirtyIds, s.includeDirty))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val ideas: StateFlow<IdeasUi?> = combine(mirrorUi.filterNotNull(), ideaFilter, _today, ::Triple).mapLatest { (ui, filter, day) ->
        val wish = OutfitWish.from(filter.wish)
        val occasion = wish.occasion ?: filter.occasion
        val full = filter.fullOutfits || wish.fullOutfits
        val context = RankContext(
            occasion = occasion, today = day.toEpochDay(), lastWorn = ui.wardrobe.lastWorn(day.toEpochDay()),
            locked = ui.mirror.locked.mapNotNull { slot -> ui.mirror.selected[slot]?.let { slot to it } }.toMap(),
        )
        val source = if (full) CombinationEngine.fullOutfits(ui.countPool) else CombinationEngine.base(ui.countPool)
        IdeasUi(
            occasion, full,
            if (full) ui.countPool.fullOutfitCount else ui.countPool.baseCount,
            RulesEngine.rank(source.filter(wish::allows), context),
            filter.wish, wish.unknown,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        app.scope.launch {
            try {
                val recovered = repository.prepare().recovered
                if (recovered > 0) say("The wardrobe file was damaged. Put back $recovered items from the safety copy.")
            } catch (e: IOException) { say("Tidying photos failed: ${e.message}") }
        }
    }

    fun refreshDay() { _today.value = LocalDate.now() }

    /** After the crop editor has stored items through the repository. */
    fun saved(count: Int) { messageChannel.trySend(Message(if (count == 1) "Item saved" else "$count items saved", canUndo = true)) }

    fun say(text: String) { messageChannel.trySend(Message(text)) }

    /** Saves a change, then offers undo. On failure Room rolls back and the owner is told nothing changed. */
    private fun edit(label: String, change: (WardrobeSnapshot) -> WardrobeSnapshot) {
        viewModelScope.launch {
            try {
                if (repository.edit(label, change)) messageChannel.send(Message(label, canUndo = true))
                else say("Nothing to change")
            } catch (e: CancellationException) {
                throw e
            } catch (e: SQLException) {
                say("Could not save. Nothing was changed.")
            } catch (e: IllegalArgumentException) {
                say(e.message ?: "Could not save. Nothing was changed.")
            }
        }
    }

    fun addSamples() {
        viewModelScope.launch {
            try {
                // The mirror shows the new count, and undo is at the top. A message here would cover the buttons to try next.
                if (!repository.addSamples(app.openDemo())) say("The sample clothes are already in your closet")
            } catch (e: IOException) {
                say("Could not add the sample clothes. Nothing was changed.")
            } catch (e: SQLException) {
                say("Could not add the sample clothes. Nothing was changed.")
            }
        }
    }

    fun hasSamples(w: WardrobeSnapshot) = w.garments.any { Edits.isSample(it, app.samplePhotoName) }

    fun removeSamples() = edit("Removed sample clothes") { Edits.removeSamples(it, app.samplePhotoName) }

    fun undo() {
        viewModelScope.launch { repository.undo()?.let { say("Undone: $it") } }
    }

    // --- mirror

    private fun poolFor(w: WardrobeSnapshot, s: Settings, m: MirrorState): WardrobePool {
        val pinned = m.editingOutfitId?.let { id -> w.itemsOf(id).mapTo(HashSet()) { it.garmentId } }.orEmpty()
        return WardrobePool.of(w.garments, w.dirtyIds, s.includeDirty, pinned)
    }

    fun changeMirror(change: (MirrorState, WardrobePool) -> MirrorState) {
        val w = wardrobe.value ?: return
        val pool = poolFor(w, settings.value, mirror.value)
        mirror.value = change(mirror.value.reconciled(pool), pool)
        app.preferences.mirror = mirror.value
    }

    fun shuffle() = changeMirror { m, pool -> m.shuffled(pool, Random.Default) }

    fun show(combination: Combination) = changeMirror { m, _ -> m.showing(combination).copy(editingOutfitId = null) }

    fun openOutfit(outfit: Outfit) {
        val w = wardrobe.value ?: return
        mirror.value = MirrorState.editing(outfit, w.itemsOf(outfit.id))
        app.preferences.mirror = mirror.value
    }

    fun stopEditing() = changeMirror { m, _ -> m.copy(editingOutfitId = null) }

    fun saveOutfit(name: String, asNew: Boolean) {
        val m = mirrorUi.value?.mirror ?: return
        val id = m.editingOutfitId?.takeIf { !asNew } ?: newId()
        val now = System.currentTimeMillis()
        edit(if (id == m.editingOutfitId) "Updated $name" else "Saved $name") { Edits.saveOutfit(it, id, name, m.shownIds, now) }
        stopEditing()
    }

    // --- settings

    fun updateSettings(change: (Settings) -> Settings) = app.preferences.update(change)

    fun setWish(value: String) { ideaFilter.value = ideaFilter.value.copy(wish = value.take(120)) }

    fun setOccasion(value: String?) { ideaFilter.value = ideaFilter.value.copy(occasion = value) }

    fun showFullOutfitIdeas(value: Boolean) { ideaFilter.value = ideaFilter.value.copy(fullOutfits = value) }

    // --- wardrobe

    fun setDirty(id: String, name: String, dirty: Boolean) = edit(if (dirty) "$name moved to laundry" else "$name marked clean") {
        Edits.setLaundry(it, setOf(id), if (dirty) LaundryState.DIRTY else LaundryState.CLEAN, System.currentTimeMillis())
    }

    fun washAll() = edit("Marked all laundry clean") { Edits.setLaundry(it, it.dirtyIds, LaundryState.CLEAN, System.currentTimeMillis()) }

    fun saveGarment(garment: Garment) = edit("Saved ${garment.name}") { s ->
        val now = System.currentTimeMillis()
        // Take the edited fields only, so a favourite tapped meanwhile is not lost.
        val live = s.garments.firstOrNull { it.id == garment.id } ?: throw IllegalArgumentException("That item no longer exists.")
        Edits.putGarments(s, listOf(garment.copy(favourite = live.favourite, cropFile = live.cropFile, crop = live.crop, updatedAt = now)), now)
    }

    fun toggleFavourite(garmentId: String) = edit("Changed favourite") { Edits.toggleGarmentFavourite(it, garmentId) }

    fun deleteGarment(id: String, name: String) = edit("Deleted $name") { Edits.deleteGarment(it, id) }

    fun toggleOutfitFavourite(id: String) = edit("Changed favourite") { Edits.toggleOutfitFavourite(it, id) }

    fun renameOutfit(id: String, name: String) = edit("Renamed outfit") { Edits.renameOutfit(it, id, name, System.currentTimeMillis()) }

    fun deleteOutfit(outfit: Outfit) = edit("Deleted ${outfit.name}") { Edits.deleteOutfit(it, outfit.id) }

    // --- planner

    fun plan(day: LocalDate, outfitId: String?) = edit(if (outfitId == null) "Cleared ${dayName(day)}" else "Planned ${dayName(day)}") {
        Edits.plan(it, day.toEpochDay(), outfitId, newId)
    }

    fun fillPlan() {
        val first = _today.value
        val days = (0L until FiveDayPlanner.DAYS).map { first.plusDays(it).toEpochDay() }
        edit("Filled the plan") { s ->
            val pool = WardrobePool.of(s.garments, s.dirtyIds)
            val ranked = RulesEngine.rank(
                CombinationEngine.base(pool) + CombinationEngine.fullOutfits(pool),
                RankContext(today = first.toEpochDay(), lastWorn = s.lastWorn(first.toEpochDay())),
            )
            Edits.fillPlan(s, days, ranked, System.currentTimeMillis(), { "Plan for ${dayName(LocalDate.ofEpochDay(it))}" }, newId)
        }
    }

    fun wearToday(outfit: Outfit, moveToLaundry: Boolean) = edit("Marked ${outfit.name} as worn today") {
        Edits.wear(it, _today.value.toEpochDay(), outfit.id, moveToLaundry, System.currentTimeMillis(), newId)
    }

    companion object {
        private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM")
        fun dayName(day: LocalDate): String = dayFormat.format(day)
    }
}
