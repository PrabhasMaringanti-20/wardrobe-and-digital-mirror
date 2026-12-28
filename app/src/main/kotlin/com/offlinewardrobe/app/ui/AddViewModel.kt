package com.offlinewardrobe.app.ui

import android.content.ContentResolver
import android.database.SQLException
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.offlinewardrobe.app.data.CroppedImage
import com.offlinewardrobe.app.data.GarmentDraft
import com.offlinewardrobe.app.data.PhotoSource
import com.offlinewardrobe.app.data.StagedPhoto
import com.offlinewardrobe.app.data.WardrobeRepository
import com.offlinewardrobe.core.Categories
import com.offlinewardrobe.core.CropRect
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.ImageKind
import com.offlinewardrobe.core.ImageRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/** The crop editor's work so far. Small enough to survive the app being closed by the system. */
@Serializable
data class AddSession(
    val stagedPath: String? = null,
    val extension: String? = null,
    val originalFile: String? = null,
    val drafts: List<GarmentDraft> = listOf(GarmentDraft()),
    val selected: Int = 0,
    val editingExisting: Boolean = false,
) {
    val draft: GarmentDraft get() = drafts[selected]
}

data class AddUi(
    val session: AddSession? = null,
    val photo: Bitmap? = null,
    /** Crop previews by draft id. */
    val previews: Map<String, CroppedImage> = emptyMap(),
    val busy: Boolean = false,
    val error: String? = null,
)

class AddViewModel(
    private val repository: WardrobeRepository,
    private val resolver: ContentResolver,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val _ui = MutableStateFlow(AddUi())
    val ui: StateFlow<AddUi> = _ui.asStateFlow()
    private val previewJobs = HashMap<String, Job>()

    init {
        saved.get<String>(KEY)?.let { text ->
            val session = try { Json.decodeFromString(AddSession.serializer(), text) } catch (_: IllegalArgumentException) { null }
            if (session != null) open(session)
        }
    }

    fun newCaptureFile(): File = repository.photos.newStagingFile()

    fun fromGallery(uri: Uri) = begin { repository.photos.stage(resolver, uri) }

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
                keep(session)
                session.drafts.forEach(::refreshPreview)
            } catch (e: IOException) {
                fail(e.message ?: "That photo could not be read.")
            }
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

    fun update(edit: (GarmentDraft) -> GarmentDraft) = change { s ->
        val before = s.draft
        val after = edit(before)
        if (after.crop != before.crop || after.hideBackground != before.hideBackground) refreshPreview(after)
        s.copy(drafts = s.drafts.mapIndexed { i, d -> if (i == s.selected) after else d })
    }

    fun setCategory(id: String) = update { it.copy(categoryId = id, slot = Categories.slotChoices(id).first()) }

    fun addDraft() = change { s ->
        // Offset each new box so it does not hide the one below it.
        val shift = 0.06f * (s.drafts.size % 5)
        val draft = GarmentDraft(crop = CropRect(0.25f, 0.25f, 0.65f, 0.65f).movedBy(shift, shift), hideBackground = s.draft.hideBackground)
        refreshPreview(draft)
        s.copy(drafts = s.drafts + draft, selected = s.drafts.size)
    }

    fun removeDraft() = change { s ->
        if (s.drafts.size == 1) s else s.copy(drafts = s.drafts - s.draft, selected = (s.selected - 1).coerceAtLeast(0))
    }

    private fun refreshPreview(draft: GarmentDraft) {
        val photo = _ui.value.photo ?: return
        previewJobs[draft.id]?.cancel()
        previewJobs[draft.id] = viewModelScope.launch {
            delay(120) // Wait for the drag to pause.
            val preview = withContext(Dispatchers.Default) { repository.photos.crop(photo, draft.crop, draft.hideBackground, PREVIEW_SIDE) }
            _ui.update { it.copy(previews = it.previews + (draft.id to preview)) }
        }
    }

    fun save(onSaved: (Int) -> Unit) {
        val session = _ui.value.session ?: return
        if (_ui.value.busy) return
        val source = session.stagedPath?.let { PhotoSource.New(StagedPhoto(File(it), session.extension!!)) }
            ?: PhotoSource.Existing(session.originalFile!!)
        _ui.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val problem = try {
                val ids = repository.savePhoto(source, session.drafts)
                saved.remove<String>(KEY)
                _ui.value = AddUi()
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
        saved.remove<String>(KEY)
        _ui.value = AddUi()
    }

    fun clearError() = _ui.update { it.copy(error = null) }

    private fun discardFile() {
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
