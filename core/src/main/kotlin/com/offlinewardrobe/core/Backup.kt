package com.offlinewardrobe.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackupImage(val path: String, val bytes: Long, val sha256: String)

/** `backup.json` inside the ZIP. Documented in docs/schema/backup.schema.json. */
@Serializable
data class BackupManifest(
    val format: String,
    val schemaVersion: Int,
    val createdAt: Long,
    val appVersion: String,
    val wardrobe: WardrobeSnapshot,
    val images: List<BackupImage>,
    val silhouette: Silhouette? = null,
)

class BackupException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** A backup unpacked to a private staging folder. Nothing in the wardrobe has changed yet. */
class StagedBackup(val manifest: BackupManifest, val dir: File, val images: Set<ImageRef>, val problems: List<String>) {
    fun file(ref: ImageRef): File = File(File(dir, ref.kind.dir), ref.name)
    fun discard() { dir.deleteRecursively() }
}

/** Reads and writes the ZIP. Imported archives are untrusted: names, sizes and hashes are all checked. */
object BackupArchive {
    const val FORMAT = "offline-wardrobe-backup"
    const val SCHEMA_VERSION = 1
    private const val MANIFEST = "backup.json"
    private const val MAX_MANIFEST_BYTES = 16L * 1024 * 1024
    private const val MAX_ENTRIES = 20_000
    private const val MAX_TOTAL_BYTES = 4L * 1024 * 1024 * 1024

    val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true }

    fun path(ref: ImageRef) = "images/${ref.kind.dir}/${ref.name}"

    fun write(
        out: OutputStream,
        snapshot: WardrobeSnapshot,
        silhouette: Silhouette?,
        store: ImageStore,
        createdAt: Long,
        appVersion: String,
    ): BackupManifest {
        val refs = snapshot.imageRefs.sortedBy(::path)
        refs.firstOrNull { !store.exists(it) }?.let { throw BackupException("A photo file is missing: ${path(it)}") }
        val manifest = BackupManifest(
            FORMAT, SCHEMA_VERSION, createdAt, appVersion, snapshot,
            refs.map { BackupImage(path(it), store.file(it).length(), ImageStore.shaOf(it.name)) }, silhouette,
        )
        ZipOutputStream(out.buffered()).use { zip ->
            fun entry(name: String, body: (OutputStream) -> Unit) {
                zip.putNextEntry(ZipEntry(name).apply { time = createdAt })
                body(zip)
                zip.closeEntry()
            }
            entry(MANIFEST) { it.write(json.encodeToString(BackupManifest.serializer(), manifest).toByteArray()) }
            for (ref in refs) entry(path(ref)) { o -> store.file(ref).inputStream().use { it.copyTo(o) } }
        }
        return manifest
    }

    /** Unpacks into [stagingDir], which must be private to the app. Deletes it again if the file is unusable. */
    fun stage(input: InputStream, stagingDir: File): StagedBackup {
        stagingDir.deleteRecursively()
        ImageKind.entries.forEach { File(stagingDir, it.dir).mkdirs() }
        var finished = false
        try {
            return unpack(input, stagingDir).also { finished = true }
        } catch (e: ZipException) {
            throw BackupException("This file is damaged or is not a wardrobe backup.", e)
        } catch (e: IOException) {
            throw e as? BackupException ?: BackupException("The backup could not be read.", e)
        } finally {
            if (!finished) stagingDir.deleteRecursively()
        }
    }

    private fun unpack(input: InputStream, dir: File): StagedBackup {
        val problems = ArrayList<String>()
        val images = HashSet<ImageRef>()
        var manifestText: String? = null
        var total = 0L
        var entries = 0
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entries > MAX_ENTRIES) throw BackupException("The backup has too many files.")
                if (entry.isDirectory) continue
                if (entry.name == MANIFEST) {
                    val bytes = ByteArrayOutputStream()
                    ImageStore.copyHashed(zip, bytes, MAX_MANIFEST_BYTES)
                    manifestText = bytes.toString(Charsets.UTF_8.name())
                    continue
                }
                // Only our own content-addressed names are accepted, so an entry cannot escape the folder.
                val ref = refOf(entry.name)
                if (ref == null) {
                    problems += "Ignored an unexpected file in the archive."
                    continue
                }
                val target = File(File(dir, ref.kind.dir), ref.name)
                val sha = target.outputStream().use { ImageStore.copyHashed(zip, it, ImageStore.MAX_IMAGE_BYTES) }
                total += target.length()
                if (total > MAX_TOTAL_BYTES) throw BackupException("The backup is too large.")
                if (sha == ImageStore.shaOf(ref.name)) images += ref else {
                    target.delete()
                    problems += "A photo in the backup is damaged and was skipped."
                }
            }
        }
        val manifest = decode(manifestText ?: throw BackupException("This file is not a wardrobe backup."))
        return StagedBackup(manifest, dir, images, problems)
    }

    fun decode(text: String): BackupManifest {
        try {
            // Check the version first: a newer format may not decode at all.
            val head = json.parseToJsonElement(text).jsonObject
            if (head["format"]?.jsonPrimitive?.content != FORMAT) throw BackupException("This file is not a wardrobe backup.")
            val version = head["schemaVersion"]?.jsonPrimitive?.int ?: 0
            if (version > SCHEMA_VERSION) {
                throw BackupException("This backup was made by a newer version of the app (format $version). Update the app first.")
            }
            if (version < 1) throw BackupException("This backup has no valid format version.")
            return json.decodeFromString(BackupManifest.serializer(), text)
        } catch (e: SerializationException) {
            throw BackupException("The backup's data file is damaged.", e)
        } catch (e: IllegalArgumentException) {
            throw BackupException("The backup's data file is damaged.", e)
        }
    }

    private fun refOf(path: String): ImageRef? {
        val kind = ImageKind.entries.firstOrNull { path.startsWith("images/${it.dir}/") } ?: return null
        val name = path.removePrefix("images/${kind.dir}/")
        return if (ImageStore.isSafeName(name)) ImageRef(kind, name) else null
    }
}

enum class RestorePolicy { KEEP_MINE, USE_BACKUP }

enum class RestoreStatus { NEW, SAME, CHANGED }

data class RestoreLine(val id: String, val name: String, val status: RestoreStatus, val cropFile: String?)

data class RestorePreview(
    val createdAt: Long,
    val garments: List<RestoreLine>,
    val outfits: List<RestoreLine>,
    val newWearEvents: Int,
    /** Items on the phone that the backup does not mention. They always stay. */
    val untouched: Int,
    val problems: List<String>,
) {
    fun count(lines: List<RestoreLine>, status: RestoreStatus) = lines.count { it.status == status }
    val hasChanges get() = garments.any { it.status == RestoreStatus.CHANGED } || outfits.any { it.status == RestoreStatus.CHANGED }
    val hasNew get() = newWearEvents > 0 || (garments + outfits).any { it.status == RestoreStatus.NEW }
}

/** Works out what a restore would do before anything is written. A restore never deletes. */
object RestorePlanner {
    private val safeId = Regex("[A-Za-z0-9_-]{1,64}")

    /** Keeps only rows that are well formed, linked and backed by an intact photo. */
    fun validate(staged: StagedBackup, current: WardrobeSnapshot): Pair<WardrobeSnapshot, List<String>> =
        validate(staged.manifest.wardrobe, staged.images, current, staged.problems)

    fun validate(
        backup: WardrobeSnapshot,
        images: Set<ImageRef>,
        current: WardrobeSnapshot,
        earlier: List<String> = emptyList(),
    ): Pair<WardrobeSnapshot, List<String>> {
        val problems = earlier.toMutableList()
        fun <T> keep(rows: List<T>, what: String, ok: (T) -> Boolean): List<T> {
            val (good, bad) = rows.partition(ok)
            if (bad.isNotEmpty()) problems += "Skipped ${bad.size} $what with missing or invalid data."
            return good
        }

        val categories = keep(backup.categories.distinctBy { it.id }, "categories") { safeId.matches(it.id) }
            .map { it.copy(name = Text.cleanName(it.name, "Category")) }
        val categoryIds = (categories + current.categories + Categories.builtIn).mapTo(HashSet()) { it.id }
        val garments = keep(backup.garments.distinctBy { it.id }, "items") {
            safeId.matches(it.id) && it.categoryId in categoryIds && it.crop.isValid && Colours.isHex(it.colourHex) &&
                ImageRef(ImageKind.ORIGINAL, it.originalFile) in images && ImageRef(ImageKind.CROP, it.cropFile) in images
        }.map {
            it.copy(
                name = Text.cleanName(it.name, "Item"),
                tags = Text.cleanTags(it.tags),
                colourKey = NamedColour.of(it.colourKey)?.key ?: Colours.nearest(Colours.rgb(it.colourHex)).key,
            )
        }
        val garmentIds = garments.mapTo(HashSet()) { it.id }
        val outfits = keep(backup.outfits.distinctBy { it.id }, "outfits") { safeId.matches(it.id) }
            .map { it.copy(name = Text.cleanName(it.name, "Outfit")) }
        val outfitIds = outfits.mapTo(HashSet()) { it.id }
        val items = keep(backup.outfitItems.distinctBy { it.outfitId to it.slot }, "outfit pieces") {
            it.outfitId in outfitIds && it.garmentId in garmentIds
        }
        val events = keep(backup.wearEvents.distinctBy { it.id }, "calendar entries") {
            safeId.matches(it.id) && when (it.kind) {
                WearKind.PLANNED -> it.outfitId in outfitIds && it.garmentId == null
                WearKind.WORN -> it.garmentId in garmentIds && (it.outfitId == null || it.outfitId in outfitIds)
            }
        }.let { all ->
            all.filter { it.kind == WearKind.WORN } +
                all.filter { it.kind == WearKind.PLANNED }.distinctBy { it.epochDay }
        }
        val states = keep(backup.cleanStates.distinctBy { it.garmentId }, "laundry entries") { it.garmentId in garmentIds }
        return WardrobeSnapshot(categories, garments, outfits, items, events, states) to problems
    }

    fun preview(current: WardrobeSnapshot, valid: WardrobeSnapshot, createdAt: Long, problems: List<String>): RestorePreview {
        fun status(mine: Any?, theirs: Any) = when (mine) {
            null -> RestoreStatus.NEW
            theirs -> RestoreStatus.SAME
            else -> RestoreStatus.CHANGED
        }
        val mine = current.garments.associateBy { it.id }
        val backupIds = valid.garments.mapTo(HashSet()) { it.id }
        val mineDirty = current.dirtyIds
        val theirsDirty = valid.dirtyIds
        val myOutfits = current.outfits.associateBy { it.id }
        val garments = valid.garments.map { g ->
            val before = mine[g.id]?.let { it to (it.id in mineDirty) }
            RestoreLine(g.id, g.name, status(before, g to (g.id in theirsDirty)), g.cropFile)
        }
        val outfits = valid.outfits.map { o ->
            val before = myOutfits[o.id]?.let { it to current.itemsOf(o.id) }
            RestoreLine(o.id, o.name, status(before, o to valid.itemsOf(o.id)), null)
        }
        val merged = merge(current, valid, RestorePolicy.KEEP_MINE)
        return RestorePreview(
            createdAt, garments, outfits,
            newWearEvents = merged.wearEvents.size - current.wearEvents.size,
            untouched = current.garments.count { g -> g.id !in backupIds },
            problems = problems,
        )
    }

    fun merge(current: WardrobeSnapshot, backup: WardrobeSnapshot, policy: RestorePolicy): WardrobeSnapshot {
        val replace = policy == RestorePolicy.USE_BACKUP
        fun <T, K> union(mine: List<T>, theirs: List<T>, key: (T) -> K): List<T> {
            val (first, second) = if (replace) theirs to mine else mine to theirs
            val seen = first.mapTo(HashSet(), key)
            return first + second.filter { key(it) !in seen }
        }

        val garments = union(current.garments, backup.garments) { it.id }
        val outfits = union(current.outfits, backup.outfits) { it.id }
        val myOutfitIds = current.outfits.mapTo(HashSet()) { it.id }
        val backupOutfitIds = backup.outfits.mapTo(HashSet()) { it.id }
        // An outfit's pieces travel together with the outfit row that won.
        val items = if (replace) {
            backup.outfitItems + current.outfitItems.filter { it.outfitId !in backupOutfitIds }
        } else {
            current.outfitItems + backup.outfitItems.filter { it.outfitId !in myOutfitIds }
        }
        val events = union(current.wearEvents, backup.wearEvents) { it.id }.let { all ->
            all.filter { it.kind == WearKind.WORN } +
                all.filter { it.kind == WearKind.PLANNED }.distinctBy { it.epochDay }
        }
        return WardrobeSnapshot(
            categories = union(current.categories, backup.categories) { it.id },
            garments = garments,
            outfits = outfits,
            outfitItems = items,
            wearEvents = events,
            cleanStates = union(current.cleanStates, backup.cleanStates) { it.garmentId },
        )
    }
}
