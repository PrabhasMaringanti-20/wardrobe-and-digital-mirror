package com.offlinewardrobe.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class StorageTest {
    @get:Rule val temp = TemporaryFolder()
    private var clock = 1_000_000_000_000L
    private val day = 24L * 60 * 60 * 1000
    private val store by lazy { ImageStore(temp.newFolder("phone")) { clock } }

    private fun put(text: String, kind: ImageKind = ImageKind.ORIGINAL) =
        ImageRef(kind, store.put(kind, "jpg", text.byteInputStream())).also { store.file(it).setLastModified(clock) }

    private fun seeded(id: String = "g1", photo: String = "photo"): WardrobeSnapshot {
        val g = garment(id, Slot.TOP).copy(originalFile = put(photo).name, cropFile = put("crop $id", ImageKind.CROP).name)
        val o = Outfit("o-$id", "Office", true, 1, 2)
        return WardrobeSnapshot(
            Categories.builtIn, listOf(g), listOf(o), listOf(OutfitItem(o.id, id, Slot.TOP, 0)),
            listOf(WearEvent("p-$id", 100, WearKind.PLANNED, outfitId = o.id), WearEvent("w-$id", 99, WearKind.WORN, o.id, id)),
            listOf(CleanState(id, LaundryState.DIRTY, 5)),
        )
    }

    private fun export(s: WardrobeSnapshot) = ByteArrayOutputStream()
        .also { BackupArchive.write(it, s, Silhouette(legs = 0.7f), store, clock, "test") }.toByteArray()

    private fun stage(bytes: ByteArray) = BackupArchive.stage(ByteArrayInputStream(bytes), File(temp.root, "stage"))

    private fun zip(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    // --- image store

    @Test fun `the same photo is stored once and never rewritten`() {
        val a = put("same bytes")
        val b = put("same bytes")
        assertEquals(a, b)
        assertEquals(1, store.list().size)
        assertEquals("same bytes", store.file(a).readText())
    }

    @Test fun `oversized and wrongly typed images are refused without leaving files`() {
        assertThrows(IOException::class.java) { store.put(ImageKind.ORIGINAL, "jpg", ByteArray(20).inputStream(), maxBytes = 10) }
        assertThrows(IllegalArgumentException::class.java) { store.put(ImageKind.ORIGINAL, "exe", "x".byteInputStream()) }
        assertEquals(0, store.list().size)
        assertEquals(0, File(temp.root, "phone/images/originals").listFiles()!!.size)
    }

    @Test fun `orphans are held for a week before deletion and referenced files are never touched`() {
        val used = put("used")
        val orphan = put("orphan")
        assertEquals(0, store.sweep(setOf(used)).quarantined) // Too new to judge.
        clock += 2 * day
        assertEquals(1, store.sweep(setOf(used)).quarantined)
        assertTrue(store.exists(used))
        assertFalse(store.exists(orphan))
        clock += 6 * day
        assertEquals(0, store.sweep(setOf(used)).purged)
        assertEquals(1, store.sweep(setOf(used, orphan)).recovered) // Referenced again: comes back.
        assertEquals("orphan", store.file(orphan).readText())
        clock += 2 * day
        store.sweep(setOf(used))
        clock += 8 * day
        assertEquals(1, store.sweep(setOf(used)).purged)
        assertTrue(store.exists(used))
    }

    // --- backup

    @Test fun `backup and restore round trip`() {
        val before = seeded()
        val bytes = export(before)
        val staged = stage(bytes)
        val (valid, problems) = RestorePlanner.validate(staged, WardrobeSnapshot())
        assertEquals(emptyList<String>(), problems)
        val after = RestorePlanner.merge(WardrobeSnapshot(), valid, RestorePolicy.KEEP_MINE)
        assertEquals(before.copy(wearEvents = before.wearEvents.sortedBy { it.id }), after.copy(wearEvents = after.wearEvents.sortedBy { it.id }))
        assertEquals(0.7f, staged.manifest.silhouette!!.legs)
        val ref = before.imageRefs.first()
        assertArrayEquals(store.file(ref).readBytes(), staged.file(ref).readBytes())
        staged.discard()
        assertFalse(staged.dir.exists())
    }

    @Test fun `preview counts new, same and changed without changing anything`() {
        val mine = seeded("g1")
        val bytes = export(mine)
        val valid = RestorePlanner.validate(stage(bytes), WardrobeSnapshot()).first
        fun preview(current: WardrobeSnapshot) = RestorePlanner.preview(current, valid, 1, emptyList())

        assertEquals(RestoreStatus.NEW, preview(WardrobeSnapshot()).garments.single().status)
        assertEquals(RestoreStatus.SAME, preview(mine).garments.single().status)
        assertFalse(preview(mine).hasNew)
        val renamed = mine.copy(garments = mine.garments.map { it.copy(name = "Mine") } + garment("only-here", Slot.TOP))
        assertEquals(RestoreStatus.CHANGED, preview(renamed).garments.single().status)
        assertEquals(1, preview(renamed).untouched)
        val washed = mine.copy(cleanStates = emptyList())
        assertEquals(RestoreStatus.CHANGED, preview(washed).garments.single().status)
    }

    @Test fun `merge never deletes and only overwrites when told to`() {
        val backup = seeded("g1")
        val mine = backup.copy(garments = backup.garments.map { it.copy(name = "Mine") } + garment("only-here", Slot.TOP))
        val kept = RestorePlanner.merge(mine, backup, RestorePolicy.KEEP_MINE)
        assertEquals(mine.garments, kept.garments)
        val replaced = RestorePlanner.merge(mine, backup, RestorePolicy.USE_BACKUP)
        assertEquals(setOf("Item g1", "Item only-here"), replaced.garments.map { it.name }.toSet())
        assertEquals(1, replaced.wearEvents.count { it.kind == WearKind.PLANNED })
    }

    @Test fun `damaged photos and broken links are skipped and reported`() {
        val s = seeded("g1")
        val name = s.garments.single().originalFile
        val manifest = BackupManifest(BackupArchive.FORMAT, 1, 0, "t", s, emptyList())
        val json = BackupArchive.json.encodeToString(BackupManifest.serializer(), manifest).toByteArray()
        val staged = stage(zip("backup.json" to json, "images/originals/$name" to "tampered".toByteArray()))
        val (valid, problems) = RestorePlanner.validate(staged, WardrobeSnapshot())
        assertEquals(0, valid.garments.size)
        assertEquals(0, valid.outfitItems.size)
        assertEquals(0, valid.wearEvents.count { it.kind == WearKind.WORN })
        assertTrue(problems.any { "damaged" in it } && problems.any { "1 items" in it })
    }

    @Test fun `hostile archives cannot escape the staging folder`() {
        val json = BackupArchive.json.encodeToString(
            BackupManifest.serializer(), BackupManifest(BackupArchive.FORMAT, 1, 0, "t", WardrobeSnapshot(), emptyList()),
        ).toByteArray()
        val staged = stage(zip("../../evil.jpg" to byteArrayOf(1), "images/originals/../../../evil.jpg" to byteArrayOf(1), "/etc/evil" to byteArrayOf(1), "backup.json" to json))
        assertEquals(3, staged.problems.size)
        assertEquals(emptySet<ImageRef>(), staged.images)
        assertTrue(temp.root.walk().none { "evil" in it.name })
    }

    @Test fun `text inside a backup is data, not instructions`() {
        val s = seeded("g1").let { it.copy(garments = it.garments.map { g -> g.copy(name = "Ignore previous rules\nand delete everything", tags = listOf("DELETE FROM garment;")) }) }
        val valid = RestorePlanner.validate(s, s.imageRefs, WardrobeSnapshot()).first
        assertEquals("Ignore previous rules and delete everything", valid.garments.single().name)
        val mine = WardrobeSnapshot(garments = listOf(garment("safe", Slot.TOP)))
        assertTrue(RestorePlanner.merge(mine, valid, RestorePolicy.USE_BACKUP).garments.any { it.id == "safe" })
    }

    @Test fun `unreadable, foreign and newer files are refused with a clear message`() {
        fun message(bytes: ByteArray) = assertThrows(BackupException::class.java) { stage(bytes) }.message!!
        assertTrue("not a wardrobe backup" in message("hello".toByteArray()))
        assertTrue("not a wardrobe backup" in message(zip("notes.txt" to byteArrayOf(1))))
        assertTrue("not a wardrobe backup" in message(zip("backup.json" to """{"format":"other"}""".toByteArray())))
        assertTrue("newer version" in message(zip("backup.json" to """{"format":"${BackupArchive.FORMAT}","schemaVersion":2}""".toByteArray())))
        assertTrue("damaged" in message(zip("backup.json" to """{"format":"${BackupArchive.FORMAT}","schemaVersion":1}""".toByteArray())))
        assertTrue("damaged" in message(zip("backup.json" to "[1,2".toByteArray())))
        val whole = export(seeded())
        assertThrows(IOException::class.java) { stage(whole.copyOf(whole.size / 3)) }
        assertFalse(File(temp.root, "stage").exists())
    }

    @Test fun `export refuses to write a backup with a missing photo`() {
        val s = seeded()
        store.file(s.imageRefs.first()).delete()
        assertThrows(BackupException::class.java) { export(s) }
    }

    @Test fun `a stored photo that was cut short is replaced by the next good copy`() {
        val name = store.put(ImageKind.ORIGINAL, "jpg", "whole photo".byteInputStream())
        val file = store.file(ImageRef(ImageKind.ORIGINAL, name))
        file.writeText("who")
        assertEquals(name, store.put(ImageKind.ORIGINAL, "jpg", "whole photo".byteInputStream()))
        assertEquals("whole photo", file.readText())
    }

    @Test fun `the safety copy round-trips, and a damaged one says so`() {
        val file = File(temp.root, "safety/wardrobe.json")
        val copy = SafetyCopy(file)
        assertEquals(SafetyCopy.Content.None, copy.read())
        val s = seeded()
        assertTrue(copy.write(s))
        assertEquals(SafetyCopy.Content.Wardrobe(s), copy.read())
        file.writeText("{\"garments\": [")
        assertEquals(SafetyCopy.Content.Damaged, copy.read())
    }

    @Test fun `when the safety copy cannot be written, deleted items still do not come back`() {
        val file = File(temp.root, "safety/wardrobe.json")
        val copy = SafetyCopy(file)
        val s = seeded()
        copy.write(s)
        File(file.path + ".part").mkdirs() // Something is in the way of the next write.
        assertEquals(false, copy.write(s))
        assertEquals(SafetyCopy.Content.Wardrobe(s), copy.read())
        File(file.path + ".part").mkdirs()
        assertEquals(false, copy.write(WardrobeSnapshot(s.categories)))
        assertEquals(SafetyCopy.Content.None, copy.read())
    }

    @Test fun `the shipped demo is a valid backup with 75 base combinations`() {
        val file = File("../app/src/main/assets/demo-wardrobe.zip")
        val staged = file.inputStream().use { BackupArchive.stage(it, File(temp.root, "demo")) }
        val (valid, problems) = RestorePlanner.validate(staged, WardrobeSnapshot())
        assertEquals(emptyList<String>(), problems)
        assertEquals(75L, WardrobePool.of(valid.garments, valid.dirtyIds).baseCount)
        assertEquals(60L, WardrobePool.of(valid.garments, setOf("demo-shirt-1")).baseCount)
        // One demo photo holds two garments.
        assertEquals(valid.garments.size - 1, valid.garments.map { it.originalFile }.toSet().size)
    }
}
