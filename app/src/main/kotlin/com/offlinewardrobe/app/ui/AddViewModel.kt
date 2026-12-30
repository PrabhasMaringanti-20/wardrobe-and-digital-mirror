package com.offlinewardrobe.app.ui

import android.content.ContentResolver
import android.database.SQLException
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.offlinewardrobe.app.data.ClothesFinder
import com.offlinewardrobe.app.data.CroppedImage
import com.offlinewardrobe.app.data.GarmentDraft
import com.offlinewardrobe.app.data.PhotoSource
import com.offlinewardrobe.app.data.StagedPhoto
import com.offlinewardrobe.app.data.WardrobeRepository
import com.offlinewardrobe.core.Categories
import com.offlinewardrobe.core.CropRect
import com.offlinewardrobe.core.FoundItem
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.ImageKind
import com.offlinewardrobe.core.ImageRef
import com.offlinewardrobe.core.Seed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream

/** The crop editor's work so far. Small enough to survive the app being closed by the system. */
@Serializable
data class AddSession(
    val stagedPath: String? = null,
    val extension: String? = null,
    val originalFile: String? = null,
    val drafts: List<GarmentDraft> = listOf(GarmentDraft()),
    val selected: Int = 0,
    val editingExisting: Boolean = false,
    /** Set before the automatic search starts. If the search ever took the app down, reopening does not repeat it. */
    val searched: Boolean = false,
) {
    val draft: GarmentDraft get() = drafts[selected]
}

data class AddUi(
    val session: AddSession? = null,
    val photo: Bitmap? = null,
    /** Crop previews by draft id. */
    val previews: Map<String, CroppedImage> = emptyMap(),
    val busy: Boolean = false,
    /** The automatic search is running. */
    val finding: Boolean = false,
    /** What the search did, in plain words. */
    val note: String? = null,
    val error: String? = null,
)

class AddViewModel(
    private val repository: WardrobeRepository,
    private val finder: ClothesFinder,
    private val resolver: ContentResolver,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val _ui = MutableStateFlow(AddUi())
    val ui: StateFlow<AddUi> = _ui.asStateFlow()
    private val previewJobs = HashMap<String, Job>()
    private var search: Job? = null

    init {
        saved.get<String>(KEY)?.let { text ->
            val session = try { Json.decodeFromString(AddSession.serializer(), text) } catch (_: IllegalArgumentException) { null }
            if (session != null) open(session)
        }
    }

    fun newCaptureFile(): File = repository.photos.newStagingFile()

    fun fromGallery(uri: Uri) = begin { repository.photos.stage(resolver, uri) }

    /** The made-up photo that comes with the app. It goes through the same steps as the owner's own. */
    fun fromSample(open: () -> InputStream) = begin { repository.photos.stage(open) }

    fun fromCapture(file: File) = begin { repository.photos.check(file) }

    private fun begin(stage: suspend () -> StagedPhoto) {
        discardFile()
        _ui.value = AddUi(busy = true)
        viewModelScope.launch {
            try {
                val photo = withContext(Dispatchers.IO) { stage() }
                open(AddSession(stagedPath = photo.file.path, extension = photo.extension))
            } catch (e: IOException) {
                fail(e.message ?: "That photo could not be read.")
            }
        }
    }

    /** Re-crops a saved garment, or marks another item on the same stored photo. */
    fun fromGarment(garment: Garment, another: Boolean) {
        discardFile()
        val draft = if (another) GarmentDraft() else GarmentDraft(
            garment.id, garment.crop, garment.name, garment.categoryId, garment.slot, garment.hideBackground,
            garment.colourKey.takeIf { garment.colourConfirmed }, garment.tags,
        )
        open(AddSession(originalFile = garment.originalFile, drafts = listOf(draft), editingExisting = !another))
    }

    private fun open(session: AddSession) {
        _ui.value = AddUi(busy = true)
        viewModelScope.launch {
            try {
                val file = session.stagedPath?.let(::File)
                    ?: repository.images.file(ImageRef(ImageKind.ORIGINAL, session.originalFile!!))
                val photo = withContext(Dispatchers.IO) { repository.photos.decodeUpright(file, VIEW_SIDE) }
                _ui.value = AddUi(photo = photo)
                if (session.stagedPath != null && !session.searched) {
                    keep(session.copy(searched = true))
                    findClothes(photo)
                } else {
                    keep(session)
                    session.drafts.forEach(::refreshPreview)
                }
            } catch (e: IOException) {
                fail(e.message ?: "That photo could not be read.")
            }
        }
    }

    private fun findClothes(photo: Bitmap) {
        _ui.update { it.copy(finding = true) }
        search = viewModelScope.launch {
            val found = withContext(Dispatchers.Default) { finder.find(photo) { isActive } }
            val drafts = found.orEmpty().map(::draftOf)
            change { s -> if (drafts.isEmpty()) s else s.copy(drafts = drafts, selected = 0) }
            _ui.update {
                it.copy(
                    finding = false,
                    note = when {
                        found == null -> "Automatic tools can't run on this phone. Draw a box around each item."
                        drafts.isEmpty() -> "No clothes stood out in this photo. Draw a box around each item."
                        drafts.size == 1 -> "Found 1 item. Check it, or tap another item in the photo to add it."
                        else -> "Found ${drafts.size} items. Check each one, or tap another item in the photo to add it."
                    },
                )
            }
            _ui.value.session?.drafts?.forEach(::refreshPreview)
        }
    }

    /** Stops the search and leaves one box to place by hand. */
    fun markByHand() {
        search?.cancel()
        _ui.update { it.copy(finding = false, note = null) }
        _ui.value.session?.drafts?.forEach(::refreshPreview)
    }

    /** The owner's own changes win over a search that has not finished. */
    private fun takeOver() { if (_ui.value.finding) markByHand() }

    private fun draftOf(item: FoundItem): GarmentDraft {
        val category = item.guess?.categoryId ?: Categories.SHIRTS
        return GarmentDraft(
            crop = item.crop, hideBackground = true, seeds = item.seeds, categoryId = category,
            slot = Categories.slotChoices(category).first(), guess = item.guess, unsure = item.guess == null,
        )
    }

    /** Adds the item under a tap on an unmarked part of the photo. */
    fun addAt(x: Float, y: Float) {
        val photo = _ui.value.photo ?: return
        if (_ui.value.finding || finder.works == false) return
        _ui.update { it.copy(finding = true, note = null) }
        search = viewModelScope.launch {
            val found = withContext(Dispatchers.Default) { finder.findAt(photo, Seed(x, y)) }
            if (found != null) change { s ->
                val draft = draftOf(found)
                refreshPreview(draft)
                s.copy(drafts = s.drafts + draft, selected = s.drafts.size)
            }
            _ui.update { it.copy(finding = false, note = if (found == null) "Nothing clear there. Use \"Mark another item\" to draw a box." else null) }
        }
    }

    private fun fail(message: String) {
        saved.remove<String>(KEY)
        _ui.value = AddUi(error = message)
    }

    private fun keep(session: AddSession) {
        _ui.update { it.copy(session = session) }
        saved[KEY] = Json.encodeToString(AddSession.serializer(), session)
    }

    private inline fun change(edit: (AddSession) -> AddSession) { _ui.value.session?.let { keep(edit(it)) } }

    fun select(index: Int) = change { it.copy(selected = index.coerceIn(it.drafts.indices)) }

    fun update(edit: (GarmentDraft) -> GarmentDraft) {
        takeOver()
        change { s ->
            val before = s.draft
            val after = edit(before)
            if (after.crop != before.crop || after.hideBackground != before.hideBackground) refreshPreview(after)
            s.copy(drafts = s.drafts.mapIndexed { i, d -> if (i == s.selected) after else d })
        }
    }

    fun setCategory(id: String) {
        clearError()
        update { it.copy(categoryId = id, slot = Categories.slotChoices(id).first(), guess = null, unsure = false) }
    }

    fun addDraft() { takeOver(); change(::withNewBox) }

    private fun withNewBox(s: AddSession): AddSession {
        // Offset each new box so it does not hide the one below it.
        val shift = 0.06f * (s.drafts.size % 5)
        val draft = GarmentDraft(crop = CropRect(0.25f, 0.25f, 0.65f, 0.65f).movedBy(shift, shift), hideBackground = s.draft.hideBackground)
        refreshPreview(draft)
        return s.copy(drafts = s.drafts + draft, selected = s.drafts.size)
    }

    fun removeDraft() {
        clearError()
        change { s -> if (s.drafts.size == 1) s else s.copy(drafts = s.drafts - s.draft, selected = (s.selected - 1).coerceAtLeast(0)) }
    }

    private fun refreshPreview(draft: GarmentDraft) {
        val photo = _ui.value.photo ?: return
        previewJobs[draft.id]?.cancel()
        previewJobs[draft.id] = viewModelScope.launch {
            delay(120) // Wait for the drag to pause.
            val preview = withContext(Dispatchers.Default) { repository.photos.crop(photo, draft.crop, draft.hideBackground, PREVIEW_SIDE, draft.seeds) }
            _ui.update { it.copy(previews = it.previews + (draft.id to preview)) }
        }
    }

    fun save(onSaved: (Int) -> Unit) {
        val session = _ui.value.session ?: return
        if (_ui.value.busy || _ui.value.finding) return
        val unnamed = session.drafts.indexOfFirst { it.unsure }
        if (unnamed >= 0) {
            select(unnamed)
            _ui.update { it.copy(error = if (session.drafts.size == 1) "Choose a category for this item." else "Choose a category for item ${unnamed + 1}, or remove it.") }
            return
        }
        val source = session.stagedPath?.let { PhotoSource.New(StagedPhoto(File(it), session.extension!!)) }
            ?: PhotoSource.Existing(session.originalFile!!)
        _ui.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val problem = try {
                val ids = repository.savePhoto(source, session.drafts)
                saved.remove<String>(KEY)
                _ui.value = AddUi()
                releaseFinder()
                onSaved(ids.size)
                null
            } catch (e: IOException) {
                e.message
            } catch (e: SQLException) {
                "The phone could not save this."
            }
            if (problem != null) _ui.update { it.copy(busy = false, error = "$problem Your existing items have not changed.") }
        }
    }

    fun cancel() {
        discardFile()
        releaseFinder()
        saved.remove<String>(KEY)
        _ui.value = AddUi()
    }

    fun clearError() = _ui.update { it.copy(error = null) }

    /** Waits for any running search off the main thread, then frees the networks' memory. */
    private fun releaseFinder() {
        previewJobs.values.forEach { it.cancel() }
        previewJobs.clear()
        viewModelScope.launch(Dispatchers.Default) { finder.release() }
    }

    private fun discardFile() {
        search?.cancel()
        previewJobs.values.forEach { it.cancel() }
        previewJobs.clear()
        _ui.value.session?.stagedPath?.let { File(it).delete() }
    }

    private companion object {
        const val KEY = "add-session"
        const val VIEW_SIDE = 1600
        const val PREVIEW_SIDE = 360
    }
}
