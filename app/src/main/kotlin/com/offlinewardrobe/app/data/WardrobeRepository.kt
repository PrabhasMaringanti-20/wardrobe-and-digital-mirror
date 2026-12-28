package com.offlinewardrobe.app.data

import com.offlinewardrobe.core.BackupArchive
import com.offlinewardrobe.core.BackupManifest
import com.offlinewardrobe.core.Categories
import com.offlinewardrobe.core.Colours
import com.offlinewardrobe.core.CropRect
import com.offlinewardrobe.core.Edits
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.ImageKind
import com.offlinewardrobe.core.ImageRef
import com.offlinewardrobe.core.ImageStore
import com.offlinewardrobe.core.NamedColour
import com.offlinewardrobe.core.RestorePlanner
import com.offlinewardrobe.core.RestorePolicy
import com.offlinewardrobe.core.RestorePreview
import com.offlinewardrobe.core.Silhouette
import com.offlinewardrobe.core.Slot
import com.offlinewardrobe.core.StagedBackup
import com.offlinewardrobe.core.Text
import com.offlinewardrobe.core.WardrobeSnapshot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** One marked crop and what the owner said about it. */
@Serializable
data class GarmentDraft(
    val id: String = UUID.randomUUID().toString(),
    val crop: CropRect = CropRect.DEFAULT,
    val name: String = "",
    val categoryId: String = Categories.SHIRTS,
    val slot: Slot = Slot.TOP,
    val hideBackground: Boolean = false,
    /** Null means "use the app's estimate". */
    val confirmedColour: String? = null,
    val tags: List<String> = emptyList(),
)

sealed interface PhotoSource {
    data class New(val photo: StagedPhoto) : PhotoSource
    data class Existing(val originalFile: String) : PhotoSource
}

/** The only place that changes the wardrobe or its photo files. One change runs at a time. */
class WardrobeRepository(
    private val db: WardrobeDatabase,
    val images: ImageStore,
    val photos: Photos,
    private val cacheDir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class UndoStep(val label: String, val before: WardrobeSnapshot)

    private val lock = Mutex()
    private val undoSteps = ArrayDeque<UndoStep>()
    private val _undoLabel = MutableStateFlow<String?>(null)

    /** What the next undo would reverse, or null. */
    val undoLabel: StateFlow<String?> = _undoLabel.asStateFlow()

    val snapshots: Flow<WardrobeSnapshot> = db.invalidationTracker.createFlow(*WardrobeDatabase.tables)
        .conflate().map { db.wardrobe().read() }.distinctUntilChanged().flowOn(io)

    suspend fun current(): WardrobeSnapshot = withContext(io) { db.wardrobe().read() }

    /** Runs at start-up: adds built-in categories and tidies files no one refers to. */
    suspend fun prepare(): ImageStore.SweepReport = withContext(io) {
        lock.withLock {
            db.wardrobe().update { s ->
                val known = s.categories.mapTo(HashSet()) { it.id }
                s.copy(categories = s.categories + Categories.builtIn.filter { it.id !in known })
            }
            photos.clearOldStaging(now())
            File(cacheDir, RESTORE_DIR).deleteRecursively()
            sweepLocked()
        }
    }

    /** Applies a change and remembers how to undo it. Returns false if the change made no difference. */
    suspend fun edit(label: String, change: (WardrobeSnapshot) -> WardrobeSnapshot): Boolean =
        withContext(io) { lock.withLock { editLocked(label, change) } }

    private suspend fun editLocked(label: String, change: (WardrobeSnapshot) -> WardrobeSnapshot): Boolean {
        val (before, after) = db.wardrobe().update(change)
        if (before != after) {
            undoSteps.addLast(UndoStep(label, before))
            // ponytail: whole-snapshot undo. Fine for thousands of items; store row diffs if wardrobes grow past that.
            if (undoSteps.size > MAX_UNDO) undoSteps.removeFirst()
            _undoLabel.value = label
        }
        return before != after
    }

    /** Reverses the latest change and returns its label. */
    suspend fun undo(): String? = withContext(io) {
        lock.withLock {
            val step = undoSteps.lastOrNull() ?: return@withLock null
            db.wardrobe().update { step.before }
            undoSteps.removeLast()
            _undoLabel.value = undoSteps.lastOrNull()?.label
            step.label
        }
    }

    /**
     * Saves every crop marked on one photo. The original is stored once, unchanged.
     * Files go first and rows last, so a failure leaves the wardrobe as it was.
     */
    suspend fun savePhoto(source: PhotoSource, drafts: List<GarmentDraft>): List<String> = withContext(io) {
        require(drafts.isNotEmpty() && drafts.all { it.crop.isValid }) { "Mark at least one item" }
        lock.withLock {
            val existing = db.wardrobe().read().garments.associateBy { it.id }
            val original = when (source) {
                is PhotoSource.Existing -> source.originalFile
                is PhotoSource.New -> source.photo.file.inputStream().use { images.put(ImageKind.ORIGINAL, source.photo.extension, it) }
            }
            val upright = photos.decodeUpright(images.file(ImageRef(ImageKind.ORIGINAL, original)), Photos.WORK_SIDE)
            val time = now()
            val garments = drafts.mapIndexed { i, draft ->
                val cropped = photos.crop(upright, draft.crop, draft.hideBackground)
                val (extension, bytes) = photos.encode(cropped)
                val before = existing[draft.id]
                Garment(
                    id = draft.id,
                    name = Text.cleanName(draft.name, defaultName(draft, cropped.colour.label)),
                    categoryId = draft.categoryId,
                    slot = draft.slot,
                    originalFile = original,
                    cropFile = images.put(ImageKind.CROP, extension, bytes.inputStream()),
                    crop = draft.crop,
                    hideBackground = draft.hideBackground,
                    colourKey = draft.confirmedColour ?: cropped.colour.key,
                    // When the owner overrules the estimate, the measured shade is wrong too.
                    colourHex = NamedColour.of(draft.confirmedColour ?: cropped.colour.key)
                        ?.takeIf { it != cropped.colour }?.hex ?: Colours.hex(cropped.rgb),
                    colourConfirmed = draft.confirmedColour != null,
                    tags = Text.cleanTags(draft.tags),
                    favourite = before?.favourite ?: false,
                    createdAt = before?.createdAt ?: (time + i),
                    updatedAt = time,
                )
            }
            val label = if (garments.size == 1) "Saved ${garments[0].name}" else "Saved ${garments.size} items"
            editLocked(label) { Edits.putGarments(it, garments, time) }
            if (source is PhotoSource.New) source.photo.file.delete()
            garments.map { it.id }
        }
    }

    private fun defaultName(draft: GarmentDraft, colour: String): String {
        val category = Categories.builtIn.firstOrNull { it.id == draft.categoryId }?.name ?: "Item"
        return "$colour ${category.removeSuffix("s").lowercase()}"
    }

    /** Moves unreferenced photos to a holding folder and deletes ones held for a week. */
    suspend fun sweep(): ImageStore.SweepReport = withContext(io) { lock.withLock { sweepLocked() } }

    private suspend fun sweepLocked(): ImageStore.SweepReport {
        val referenced = db.wardrobe().read().imageRefs + undoSteps.flatMap { it.before.imageRefs }
        return images.sweep(referenced)
    }

    suspend fun export(out: OutputStream, silhouette: Silhouette, appVersion: String): BackupManifest = withContext(io) {
        lock.withLock { BackupArchive.write(out, db.wardrobe().read(), silhouette, images, now(), appVersion) }
    }

    class PendingRestore(val staged: StagedBackup, val valid: WardrobeSnapshot, val preview: RestorePreview)

    /** Unpacks and checks a backup. The wardrobe is only read. */
    suspend fun previewRestore(input: InputStream): PendingRestore = withContext(io) {
        val staged = BackupArchive.stage(input, File(cacheDir, "$RESTORE_DIR/${UUID.randomUUID()}"))
        val current = db.wardrobe().read()
        val (valid, problems) = RestorePlanner.validate(staged, current)
        PendingRestore(staged, valid, RestorePlanner.preview(current, valid, staged.manifest.createdAt, problems))
    }

    suspend fun restore(pending: PendingRestore, policy: RestorePolicy) = withContext(io) {
        lock.withLock {
            for (ref in pending.valid.imageRefs) {
                val stored = pending.staged.file(ref).inputStream().use { images.put(ref.kind, ref.name.substringAfterLast('.'), it) }
                check(stored == ref.name) { "Photo changed while restoring" }
            }
            editLocked("Restored a backup") { RestorePlanner.merge(it, pending.valid, policy) }
        }
        pending.staged.discard()
    }

    companion object {
        private const val MAX_UNDO = 20
        private const val RESTORE_DIR = "restore"
    }
}
