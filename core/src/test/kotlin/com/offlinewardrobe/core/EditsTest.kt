package com.offlinewardrobe.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditsTest {
    private var next = 0
    private val newId = { "id-${next++}" }
    private val base = Edits.putGarments(WardrobeSnapshot(Categories.builtIn), acceptanceWardrobe(), 1)
    private val office = Edits.saveOutfit(base, "office", "Office", listOf("shirt-1", "trousers-1", "shoes-1"), 2)

    @Test fun `new garments start clean`() {
        assertEquals(13, base.cleanStates.size)
        assertEquals(emptySet<String>(), base.dirtyIds)
    }

    @Test fun `deleting a garment removes it from outfits, and an emptied outfit goes too`() {
        val s = Edits.deleteGarment(office, "shirt-1")
        assertEquals(listOf("trousers-1", "shoes-1"), s.itemsOf("office").map { it.garmentId })
        val gone = listOf("trousers-1", "shoes-1").fold(Edits.plan(s, 10, "office", newId)) { a, id -> Edits.deleteGarment(a, id) }
        assertTrue(gone.outfits.isEmpty() && gone.wearEvents.isEmpty())
    }

    @Test fun `editing an outfit replaces its pieces and keeps its history`() {
        val fav = Edits.toggleOutfitFavourite(office, "office")
        val s = Edits.saveOutfit(fav, "office", "Office 2", listOf("shirt-2", "trousers-1", "shoes-1", "shirt-3"), 9)
        val o = s.outfits.single()
        assertEquals(Outfit("office", "Office 2", true, 2, 9), o)
        assertEquals(listOf("shirt-2", "trousers-1", "shoes-1"), s.itemsOf("office").map { it.garmentId })
    }

    @Test fun `wearing an outfit records pieces once and sends only clothes to the laundry`() {
        val s = Edits.wear(office, 50, "office", moveToLaundry = true, now = 3, newId = newId)
        assertEquals(setOf("shirt-1", "trousers-1"), s.dirtyIds)
        assertEquals(mapOf("shirt-1" to 50L, "trousers-1" to 50L, "shoes-1" to 50L), s.lastWorn(50))
        assertEquals(s.wearEvents.size, Edits.wear(s, 50, "office", false, 4, newId).wearEvents.size)
        assertTrue(s.wasWorn(50, "office"))
        assertEquals(emptyMap<String, Long>(), s.lastWorn(49))
        val deleted = Edits.deleteOutfit(s, "office")
        assertEquals(3, deleted.wearEvents.size)
        assertTrue(deleted.wearEvents.all { it.outfitId == null })
    }

    @Test fun `one plan per day, and clearing works`() {
        val other = Edits.saveOutfit(office, "party", "Party", listOf("shirt-2", "shoes-2"), 2)
        val s = Edits.plan(Edits.plan(other, 7, "office", newId), 7, "party", newId)
        assertEquals("party", s.plannedOutfit(7)?.id)
        assertEquals(1, s.wearEvents.size)
        assertNull(Edits.plan(s, 7, null, newId).plannedOutfit(7))
        assertNull(Edits.plan(s, 8, "missing", newId).plannedOutfit(8))
    }

    @Test fun `filling the plan keeps chosen days and reuses matching outfits`() {
        val ranked = RulesEngine.rank(CombinationEngine.base(WardrobePool.of(base.garments, emptySet())), RankContext())
        val s = Edits.fillPlan(Edits.plan(office, 2, "office", newId), (0L..4L).toList(), ranked, 5, { "Day $it" }, newId)
        assertEquals("office", s.plannedOutfit(2)?.id)
        assertEquals(5, (0L..4L).mapNotNull { s.plannedOutfit(it) }.distinct().size)
        assertEquals(s, Edits.fillPlan(s, (0L..4L).toList(), ranked, 6, { "x" }, newId))
    }

    @Test fun `moving a garment to another place on the body drops it from old outfits`() {
        val moved = base.garments.first { it.id == "shirt-1" }.copy(slot = Slot.LAYER)
        assertEquals(listOf("trousers-1", "shoes-1"), Edits.putGarments(office, listOf(moved), 3).itemsOf("office").map { it.garmentId })
    }
}
