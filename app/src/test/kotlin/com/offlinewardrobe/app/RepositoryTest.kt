package com.offlinewardrobe.app

import android.content.Context
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.offlinewardrobe.app.data.PhotoException
import com.offlinewardrobe.app.data.PhotoSource
import com.offlinewardrobe.app.data.Photos
import com.offlinewardrobe.app.data.StagedPhoto
import com.offlinewardrobe.app.data.WardrobeDatabase
import com.offlinewardrobe.app.data.WardrobeRepository
import com.offlinewardrobe.core.Categories
import com.offlinewardrobe.core.CombinationEngine
import com.offlinewardrobe.core.CropRect
import com.offlinewardrobe.core.Edits
import com.offlinewardrobe.core.ImageKind
import com.offlinewardrobe.core.ImageRef
import com.offlinewardrobe.core.ImageStore
import com.offlinewardrobe.core.LaundryState
import com.offlinewardrobe.core.NamedColour
import com.offlinewardrobe.core.RestorePolicy
import com.offlinewardrobe.core.SafetyCopy
import com.offlinewardrobe.core.Silhouette
import com.offlinewardrobe.core.Slot
import com.offlinewardrobe.core.WardrobePool
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.File

/** Real SQLite and real image files, on the JVM. Every "phone" is its own temporary folder. */
@RunWith(RobolectricTestRunner::class)
class RepositoryTest {
    @get:Rule val temp = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val phones = ArrayList<Phone>()
    private var clock = 1_800_000_000_000L

    private inner class Phone(val name: String) {
        private val root = File(temp.root, name)
        val db = Room.databaseBuilder(context, WardrobeDatabase::class.java, File(root, "wardrobe.db").apply { parentFile!!.mkdirs() }.path).build()
        val images = ImageStore(File(root, "files")) { clock }
        val repo = WardrobeRepository(db, images, Photos(File(root, "cache")), File(root, "cache"), now = { clock }, safety = SafetyCopy(File(root, "files/safety/wardrobe.json"))).also { phones += this }

        fun restart(): Phone { db.close(); return Phone(name).also { runBlocking { it.repo.prepare() } } }
        /** Breaks the database file the way a failing disk would, then starts again. */
        fun corrupt(): Phone {
            db.close()
            listOf("-wal", "-shm").forEach { File(root, "wardrobe.db$it").delete() }
            File(root, "wardrobe.db").writeBytes(ByteArray(8192) { (it % 251).toByte() })
            return Phone(name)
        }
        fun safetyFile() = File(root, "files/safety/wardrobe.json")
        fun originals() = File(root, "files/images/originals").listFiles().orEmpty().map { it.name }.sorted()
    }

    private fun phone(name: String = "phone") = Phone(name).also { runBlocking { it.repo.prepare() } }

    @After fun close() = phones.forEach { it.db.close() }

    private suspend fun Phone.pool() = repo.current().let { WardrobePool.of(it.garments, it.dirtyIds) }

    @Test fun `acceptance - 75 combinations from saved photos, 60 with one dirty shirt`() = runBlocking {
        val p = phone()
        val ids = TestPhotos.acceptanceWardrobe(p.repo)
        assertEquals(75L, p.pool().baseCount)
        assertEquals(75, CombinationEngine.base(p.pool()).map { it.key }.toSet().size)
        val shirt = ids.getValue(Slot.TOP).first()
        p.repo.edit("laundry") { Edits.setLaundry(it, setOf(shirt), LaundryState.DIRTY, 1) }
        assertEquals(60, CombinationEngine.base(p.pool()).map { it.key }.toSet().size)
        assertEquals(60L, p.restart().pool().baseCount) // The laundry mark is on disk.
    }

    @Test fun `acceptance - save, restart, back up, restore on an empty phone and edit an outfit`() = runBlocking {
        val before = phone("old")
        val ids = TestPhotos.acceptanceWardrobe(before.repo)
        val pick = listOf(ids.getValue(Slot.TOP)[0], ids.getValue(Slot.BOTTOM)[0], ids.getValue(Slot.FOOTWEAR)[0])
        before.repo.edit("outfit") { Edits.saveOutfit(it, "office", "Office", pick, 5) }
        before.repo.edit("plan") { Edits.plan(it, 20_000, "office") { "plan-1" } }
        val saved = before.repo.current()

        val restarted = before.restart()
        assertEquals(saved, restarted.repo.current())
        val zip = ByteArrayOutputStream()
        restarted.repo.export(zip, Silhouette(), "test")

        val after = phone("new")
        val pending = after.repo.previewRestore(zip.toByteArray().inputStream())
        assertEquals(13, pending.preview.garments.size)
        assertEquals(0, after.repo.current().garments.size) // A preview changes nothing.
        after.repo.restore(pending, RestorePolicy.KEEP_MINE)
        val restored = after.repo.current()
        assertEquals(saved, restored)
        for (ref in saved.imageRefs) assertArrayEquals(restarted.images.file(ref).readBytes(), after.images.file(ref).readBytes())

        after.repo.edit("edit") { Edits.saveOutfit(it, "office", "Office", listOf(ids.getValue(Slot.TOP)[1]) + pick.drop(1), 9) }
        assertEquals(ids.getValue(Slot.TOP)[1], after.restart().repo.current().itemsOf("office").first().garmentId)
    }

    @Test fun `two crops from one photo share one untouched original`() = runBlocking {
        val p = phone()
        val left = CropRect(0.05f, 0.1f, 0.45f, 0.9f)
        val right = CropRect(0.55f, 0.1f, 0.95f, 0.9f)
        val photo = TestPhotos.draw(p.repo.photos.newStagingFile(), left to NamedColour.MAROON, right to NamedColour.NAVY)
        val bytes = photo.readBytes()
        p.repo.savePhoto(
            PhotoSource.New(StagedPhoto(photo, "jpg")),
            listOf(TestPhotos.draft(Categories.SHIRTS, Slot.TOP, crop = left), TestPhotos.draft(Categories.TROUSERS, Slot.BOTTOM, crop = right)),
        )
        val s = p.repo.current()
        assertEquals(1, p.originals().size)
        assertArrayEquals(bytes, p.images.file(ImageRef(ImageKind.ORIGINAL, s.garments[0].originalFile)).readBytes())
        assertEquals(listOf("maroon", "navy"), s.garments.map { it.colourKey })
        assertEquals(listOf("Maroon shirt", "Navy trouser"), s.garments.map { it.name })
        assertTrue(s.garments.none { it.colourConfirmed })
        assertFalse(photo.exists())

        // Marking a third item later reuses the stored original.
        p.repo.savePhoto(PhotoSource.Existing(s.garments[0].originalFile), listOf(TestPhotos.draft(Categories.SHIRTS, Slot.TOP, "Third")))
        assertEquals(1, p.originals().size)
        assertEquals(3, p.repo.current().garments.size)
    }

    @Test fun `undo reverses deletes, crops and restores, newest first`() = runBlocking {
        val p = phone()
        val id = TestPhotos.save(p.repo, NamedColour.TEAL, TestPhotos.draft(Categories.SHIRTS, Slot.TOP, "Teal"))
        p.repo.edit("outfit") { Edits.saveOutfit(it, "o", "O", listOf(id), 1) }
        val full = p.repo.current()
        p.repo.savePhoto(PhotoSource.Existing(full.garments[0].originalFile), listOf(TestPhotos.draft(Categories.SHIRTS, Slot.TOP, "Teal", CropRect(0.3f, 0.3f, 0.6f, 0.6f)).copy(id = id)))
        p.repo.edit("Deleted Teal") { Edits.deleteGarment(it, id) }
        assertEquals(0, p.repo.current().outfits.size)

        // Cleaning up right now must not take photos an undo would need.
        clock += 3 * ImageStore.GRACE_MILLIS
        assertEquals(0, p.repo.sweep().quarantined)
        assertEquals("Deleted Teal", p.repo.undo())
        assertEquals(1, p.repo.current().outfits.size)
        p.repo.undo()
        assertEquals(full, p.repo.current())
        assertTrue(full.imageRefs.all(p.images::exists))
        p.repo.undo(); p.repo.undo()
        assertNull(p.repo.undo())
        assertNull(p.repo.undoLabel.first())
    }

    @Test fun `orphan clean-up after a restart holds files before deleting them`() = runBlocking {
        val p = phone()
        val keep = TestPhotos.save(p.repo, NamedColour.TEAL, TestPhotos.draft(Categories.SHIRTS, Slot.TOP))
        val drop = TestPhotos.save(p.repo, NamedColour.RED, TestPhotos.draft(Categories.SHIRTS, Slot.TOP))
        p.repo.edit("delete") { Edits.deleteGarment(it, drop) }
        clock = System.currentTimeMillis() + 2 * ImageStore.GRACE_MILLIS
        val again = p.restart() // Start-up sweeps, and there is nothing left to undo.
        assertEquals(1, again.originals().size)
        assertTrue(again.repo.current().garments.single { it.id == keep }.let { again.images.exists(ImageRef(ImageKind.CROP, it.cropFile)) })
    }

    @Test fun `a failed save leaves rows and existing photos alone`() = runBlocking {
        val p = phone()
        TestPhotos.acceptanceWardrobe(p.repo)
        val before = p.repo.current()
        val broken = p.repo.photos.newStagingFile().apply { writeText("not a photo") }
        assertThrows(PhotoException::class.java) { p.repo.photos.check(broken) }
        assertThrows(PhotoException::class.java) {
            runBlocking { p.repo.savePhoto(PhotoSource.New(StagedPhoto(broken, "jpg")), listOf(TestPhotos.draft(Categories.SHIRTS, Slot.TOP))) }
        }
        val denied = Uri.parse("content://denied/photo")
        shadowOf(context.contentResolver).registerInputStreamSupplier(denied) { throw SecurityException("no access") }
        val refusal = assertThrows(PhotoException::class.java) { p.repo.photos.stage(context.contentResolver, denied) }
        assertTrue("have not changed" in refusal.message!!)
        assertThrows(Exception::class.java) {
            // An unknown category breaks a foreign key: the whole change rolls back.
            runBlocking { p.repo.edit("bad") { s -> s.copy(garments = s.garments.map { it.copy(name = "x", categoryId = "none") }) } }
        }
        assertEquals(before, p.repo.current())
        assertTrue(before.imageRefs.all(p.images::exists))
    }

    @Test fun `photos are cropped the right way up`() = runBlocking {
        val p = phone()
        // Maroon in the raw file's top-left; EXIF says turn 90 degrees clockwise, so upright it is top-right.
        val photo = TestPhotos.draw(p.repo.photos.newStagingFile(), CropRect(0f, 0f, 0.5f, 0.5f) to NamedColour.MAROON)
        ExifInterface(photo).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_ROTATE_90}"); saveAttributes() }
        val upright = p.repo.photos.decodeUpright(photo, 1000)
        assertEquals(500 to 400, upright.width to upright.height)
        val corner = p.repo.photos.crop(upright, CropRect(0.6f, 0.1f, 0.9f, 0.4f), false)
        assertEquals(NamedColour.MAROON, corner.colour)
    }

    @Test fun `the snapshot stream reports every change`() = runBlocking {
        val p = phone()
        TestPhotos.save(p.repo, NamedColour.TEAL, TestPhotos.draft(Categories.SHIRTS, Slot.TOP))
        assertEquals(1, p.repo.snapshots.first { it.garments.isNotEmpty() }.garments.size)
        assertFalse(p.repo.edit("nothing") { it })
        assertEquals("Saved Teal shirt", p.repo.undoLabel.first())
    }

    @Test fun `a damaged database is rebuilt from the safety copy`() = runBlocking {
        val p = phone()
        val ids = TestPhotos.acceptanceWardrobe(p.repo)
        p.repo.edit("outfit") { Edits.saveOutfit(it, "o", "Office", ids.values.map { it.first() }, 1) }
        val before = p.repo.current()
        val after = p.corrupt()
        assertEquals(13, after.repo.prepare().recovered)
        assertEquals(before, after.repo.current())
        assertEquals(0, after.restart().repo.prepare().recovered) // Only once.
    }

    @Test fun `deleting everything on purpose stays deleted`() = runBlocking {
        val p = phone()
        val id = TestPhotos.save(p.repo, NamedColour.TEAL, TestPhotos.draft(Categories.SHIRTS, Slot.TOP))
        p.repo.edit("Deleted") { Edits.deleteGarment(it, id) }
        assertEquals(0, p.restart().repo.current().garments.size)
    }

    @Test fun `with no readable rows at all, photos are never tidied away`() = runBlocking {
        val p = phone()
        TestPhotos.save(p.repo, NamedColour.TEAL, TestPhotos.draft(Categories.SHIRTS, Slot.TOP))
        p.safetyFile().writeText("{")
        clock += 30 * ImageStore.GRACE_MILLIS
        val after = p.corrupt()
        assertNull(after.repo.prepare().sweep)
        assertEquals(1, after.originals().size)
    }

    @Test fun `one lost photo does not block a backup of the rest`() = runBlocking {
        val p = phone()
        TestPhotos.acceptanceWardrobe(p.repo)
        val lost = p.repo.current().garments.first()
        p.images.file(ImageRef(ImageKind.CROP, lost.cropFile)).delete()
        val zip = ByteArrayOutputStream()
        val made = p.repo.export(zip, Silhouette(), "test")
        assertEquals(listOf(lost.name), made.leftOut)
        assertEquals(12, made.manifest.wardrobe.garments.size)
        assertEquals(13, p.repo.current().garments.size) // The item itself stays.
    }
}
