package com.offlinewardrobe.app.data

import com.offlinewardrobe.core.BackupArchive
import com.offlinewardrobe.core.BackupManifest
import com.offlinewardrobe.core.Categories
import com.offlinewardrobe.core.Colours
import com.offlinewardrobe.core.CropRect
import com.offlinewardrobe.core.Edits
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.Guess
import com.offlinewardrobe.core.ImageKind
import com.offlinewardrobe.core.ImageRef
import com.offlinewardrobe.core.ImageStore
import com.offlinewardrobe.core.NamedColour
import com.offlinewardrobe.core.RestorePlanner
import com.offlinewardrobe.core.RestorePolicy
import com.offlinewardrobe.core.RestorePreview
import com.offlinewardrobe.core.SafetyCopy
import com.offlinewardrobe.core.Seed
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
    /** Points known to be on the item, found automatically or by a tap. */
    val seeds: List<Seed> = emptyList(),
    /** What the app thinks it is, until the owner picks a category. */
    val guess: Guess? = null,
    /** True when the app marked it but could not tell what it is. */
    val unsure: Boolean = false,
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
    private val safety: SafetyCopy? = null,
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

    class Prepared(val sweep: ImageStore.SweepReport?, val recovered: Int)

    /** Runs at start-up: recovers a lost database, adds built-in categories and tidies files no one refers to. */
    suspend fun prepare(): Prepared = withContext(io) {
        lock.withLock {
            val found = db.wardrobe().read()
            val copy = if (found.garments.isEmpty()) safety?.read() ?: SafetyCopy.Content.None else SafetyCopy.Content.None
            var recovered = 0
            if (copy is SafetyCopy.Content.Wardrobe && copy.snapshot.garments.isNotEmpty()) {
                // Android replaces a damaged database with an empty one. The photos are still here, so put the rows back.
                val (valid, _) = RestorePlanner.validate(copy.snapshot, images.recover(copy.snapshot.imageRefs), found)
                db.wardrobe().update { RestorePlanner.merge(it, valid, RestorePolicy.USE_BACKUP) }
                recovered = valid.garments.size
            }
            db.wardrobe().update { s ->
                val known = s.categories.mapTo(HashSet()) { it.id }
                s.copy(categories = s.categories + Categories.builtIn.filter { it.id !in known })
            }
            photos.clearOldStaging(now())
            File(cacheDir, RESTORE_DIR).deleteRecursively()
            // An unreadable copy may mean lost rows, so leave every photo where it is.
            val sweep = if (copy is SafetyCopy.Content.Damaged) null else sweepLocked()
            if (found.garments.isNotEmpty()) safety?.write(db.wardrobe().read())
            Prepared(sweep, recovered)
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
            safety?.write(after)
        }
        return before != after
    }

    /** Reverses the latest change and returns its label. */
    suspend fun undo(): String? = withContext(io) {
        lock.withLock {
            val step = undoSteps.lastOrNull() ?: return@withLock null
            db.wardrobe().update { step.before }
            safety?.write(step.before)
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
                val cropped = photos.crop(upright, draft.crop, draft.hideBackground, seeds = draft.seeds)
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
        val what = when (draft.categoryId) {
            Categories.ACCESSORIES -> "accessory"
            Categories.DRESSES -> "dress"
            else -> Categories.builtIn.firstOrNull { it.id == draft.categoryId }?.name?.removeSuffix("s")?.lowercase() ?: "item"
        }
        return "$colour $what"
    }

    /** Moves unreferenced photos to a holding folder and deletes ones held for a week. */
    suspend fun sweep(): ImageStore.SweepReport = withContext(io) { lock.withLock { sweepLocked() } }

    private suspend fun sweepLocked(): ImageStore.SweepReport {
        val referenced = db.wardrobe().read().imageRefs + undoSteps.flatMap { it.before.imageRefs }
        return images.sweep(referenced)
    }

    class Exported(val manifest: BackupManifest, val leftOut: List<String>)

    /** One lost photo must not block a backup of everything else, so items without their files are left out and named. */
    suspend fun export(out: OutputStream, silhouette: Silhouette, appVersion: String): Exported = withContext(io) {
        lock.withLock {
            val all = db.wardrobe().read()
            val broken = all.garments.filterNot { g ->
                images.exists(ImageRef(ImageKind.ORIGINAL, g.originalFile)) && images.exists(ImageRef(ImageKind.CROP, g.cropFile))
            }
            val whole = broken.fold(all) { s, g -> Edits.deleteGarment(s, g.id) }
            Exported(BackupArchive.write(out, whole, silhouette, images, now(), appVersion), broken.map { it.name })
        }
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
        lock.withLock { restoreLocked(pending, policy, "Restored a backup") }
        pending.staged.discard()
    }

    /** Puts in the sample clothes that are not here yet. Returns false if they all are. Never changes the owner's items. */
    suspend fun addSamples(input: InputStream): Boolean = withContext(io) {
        lock.withLock {
            val pending = previewRestore(input)
            try { restoreLocked(pending, RestorePolicy.KEEP_MINE, "Added sample clothes") } finally { pending.staged.discard() }
        }
    }

    private suspend fun restoreLocked(pending: PendingRestore, policy: RestorePolicy, label: String): Boolean {
        for (ref in pending.valid.imageRefs) {
            val stored = pending.staged.file(ref).inputStream().use { images.put(ref.kind, ref.name.substringAfterLast('.'), it) }
            check(stored == ref.name) { "Photo changed while restoring" }
        }
        return editLocked(label) { RestorePlanner.merge(it, pending.valid, policy) }
    }

    companion object {
        private const val MAX_UNDO = 20
        private const val RESTORE_DIR = "restore"
    }
}
