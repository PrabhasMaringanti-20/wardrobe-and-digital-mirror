package com.offlinewardrobe.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MirrorTest {
    private val wardrobe = acceptanceWardrobe() + garment("kurta", Slot.FULL_BODY) + garment("blazer", Slot.LAYER)
    private val pool = WardrobePool.of(wardrobe, emptySet())
    private val start = MirrorState().reconciled(pool)

    @Test fun `required slots start filled and optional slots start empty`() {
        assertEquals(setOf(Slot.TOP, Slot.BOTTOM, Slot.FOOTWEAR), start.selected.keys)
        assertEquals(listOf(null, "blazer"), MirrorState.options(Slot.LAYER, pool))
    }

    @Test fun `a locked piece survives swipes, shuffles and suggestions`() {
        val locked = start.select(Slot.TOP, "shirt-3").toggleLock(Slot.TOP)
        assertEquals("shirt-3", locked.step(Slot.TOP, 1, pool).selected[Slot.TOP])
        repeat(30) { assertEquals("shirt-3", locked.shuffled(pool, Random(it)).selected[Slot.TOP]) }
        val other = CombinationEngine.base(pool).first { it.pieces.getValue(Slot.TOP).id == "shirt-1" && it.pieces.getValue(Slot.BOTTOM).id == "trousers-4" }
        val shown = locked.showing(other)
        assertEquals("shirt-3", shown.selected[Slot.TOP])
        assertEquals("trousers-4", shown.selected[Slot.BOTTOM])
        assertEquals("shirt-4", locked.toggleLock(Slot.TOP).step(Slot.TOP, 1, pool).selected[Slot.TOP])
    }

    @Test fun `shuffle changes unlocked pieces and leaves empty optional slots empty`() {
        val mixed = start.shuffled(pool, Random(1))
        assertFalse(mixed.selected[Slot.TOP] == start.selected[Slot.TOP])
        assertNull(mixed.selected[Slot.LAYER])
    }

    @Test fun `a piece that becomes dirty is replaced and its lock released`() {
        val locked = start.select(Slot.TOP, "shirt-2").toggleLock(Slot.TOP)
        val after = locked.reconciled(WardrobePool.of(wardrobe, setOf("shirt-2")))
        assertEquals("shirt-1", after.selected[Slot.TOP])
        assertFalse(Slot.TOP in after.locked)
    }

    @Test fun `stepping stops at both ends and an optional slot can be emptied`() {
        assertEquals("shirt-1", start.step(Slot.TOP, -1, pool).selected[Slot.TOP])
        val withLayer = start.step(Slot.LAYER, 1, pool)
        assertEquals("blazer", withLayer.selected[Slot.LAYER])
        assertNull(withLayer.step(Slot.LAYER, -1, pool).selected[Slot.LAYER])
        assertEquals(start, start.select(Slot.TOP, null))
    }

    @Test fun `full outfit mode swaps shirt and trousers for one piece and back`() {
        val full = start.withFullOutfit(true, pool)
        assertEquals(listOf("kurta", "shoes-1"), full.shownIds)
        assertEquals(start.shownIds, full.withFullOutfit(false, pool).shownIds)
    }

    @Test fun `opening a saved outfit restores its pieces`() {
        val outfit = Outfit("o", "Office", false, 0, 0)
        val state = MirrorState.editing(outfit, listOf(OutfitItem("o", "kurta", Slot.FULL_BODY, 0), OutfitItem("o", "shoes-2", Slot.FOOTWEAR, 1)))
        assertTrue(state.fullOutfit)
        assertEquals(listOf("kurta", "shoes-2"), state.reconciled(pool).shownIds)
        assertEquals("o", state.editingOutfitId)
    }

    @Test fun `outline bands stay on screen and in body order for any slider values`() {
        for (legs in listOf(0f, 0.5f, 1f)) {
            val s = Silhouette(legs = legs)
            for (slot in Slot.entries) assertTrue(s.band(slot).let { it.start >= 0f && it.endInclusive <= 1f && it.start < it.endInclusive })
            assertTrue(s.band(Slot.TOP).start < s.band(Slot.BOTTOM).start)
            assertTrue(s.band(Slot.BOTTOM).start < s.band(Slot.FOOTWEAR).start)
        }
        assertEquals(Silhouette(1f, 0f, 0.5f, 0.5f), Silhouette(9f, -3f, Float.NaN, 0.5f).cleaned())
    }

    @Test fun `crop edits stay inside the photo and above the minimum size`() {
        val c = CropRect(0.2f, 0.2f, 0.6f, 0.6f)
        assertEquals(CropRect(0.6f, 0f, 1f, 0.4f), c.movedBy(5f, -5f).let { CropRect(it.left, it.top, it.right, it.bottom) }.rounded())
        val tiny = c.resizedBy(CropRect.Handle.TOP_LEFT, 5f, 5f)
        assertTrue(tiny.isValid)
        assertEquals(CropRect.MIN_SIZE, tiny.width, 0.001f)
        assertTrue(c.resizedBy(CropRect.Handle.BOTTOM_RIGHT, 9f, 9f).right <= 1f)
        assertFalse(CropRect(0.5f, 0f, 0.4f, 1f).isValid)
        assertFalse(CropRect(Float.NaN, 0f, 0.4f, 1f).isValid)
    }

    private fun CropRect.rounded() = CropRect(r(left), r(top), r(right), r(bottom))
    private fun r(v: Float) = Math.round(v * 1000) / 1000f
}
