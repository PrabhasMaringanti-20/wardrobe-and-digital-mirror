package com.offlinewardrobe.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColourAndSearchTest {
    @Test fun `every named colour is nearest to itself`() {
        NamedColour.entries.forEach { assertEquals(it, Colours.nearest(it.rgb)) }
        assertEquals("#1F2B4D", NamedColour.NAVY.hex)
        assertEquals(NamedColour.NAVY.rgb, Colours.rgb(NamedColour.NAVY.hex))
    }

    @Test fun `estimated colours are labelled approximate until the owner confirms`() {
        assertEquals("Approx. navy", Colours.label("navy", confirmed = false))
        assertEquals("Navy", Colours.label("navy", confirmed = true))
        assertEquals("Unknown colour", Colours.label("nonsense", confirmed = true))
    }

    private fun shirtOn(backdrop: Int, shirt: Int, size: Int = 60) = IntArray(size * size) { i ->
        val inside = i % size in 15 until 45 && i / size in 10 until 50
        (0xFF shl 24) or if (inside) shirt else backdrop
    }

    @Test fun `estimate finds the garment and ignores cleared pixels`() {
        val pixels = shirtOn(0xE9E7E1, NamedColour.MAROON.rgb)
        assertEquals(NamedColour.MAROON, Colours.estimate(pixels, 60, 60).first)
        val cut = Cutout.hidePlainBackground(pixels, 60, 60)!!
        assertEquals(NamedColour.MAROON to NamedColour.MAROON.rgb, Colours.estimate(cut, 60, 60))
        assertEquals(NamedColour.GREY, Colours.estimate(IntArray(100), 10, 10).first)
        assertNotNull(Colours.estimate(intArrayOf(-1), 1, 1))
    }

    @Test fun `cut-out clears only the backdrop`() {
        val cut = Cutout.hidePlainBackground(shirtOn(0xE9E7E1, NamedColour.TEAL.rgb), 60, 60)!!
        assertEquals(0, cut[0])
        assertEquals(30 * 40, cut.count { it != 0 })
    }

    @Test fun `cut-out gives up on busy borders and on photos with no backdrop to find`() {
        val busy = IntArray(3600) { (0xFF shl 24) or (it * 7919 and 0xFFFFFF) }
        assertNull(Cutout.hidePlainBackground(busy, 60, 60))
        assertNull(Cutout.hidePlainBackground(IntArray(3600) { -1 }, 60, 60))
        assertNull(Cutout.hidePlainBackground(IntArray(16), 4, 4))
    }

    private val items = listOf(
        garment("a", Slot.TOP, NamedColour.NAVY, listOf("work")).copy(name = "Café shirt"),
        garment("b", Slot.BOTTOM, NamedColour.OLIVE, favourite = true).copy(name = "Cargos"),
        garment("c", Slot.FULL_BODY, NamedColour.TEAL, listOf("festive")).copy(name = "నీలి కుర్తా"),
    )

    private fun find(q: String) = Search.garments(q, items, Categories.builtIn, setOf("b")).map { it.id }

    @Test fun `search covers names, colours, categories, tags, laundry and favourites`() {
        assertEquals(listOf("a"), find("cafe"))
        assertEquals(listOf("a"), find("navy work"))
        assertEquals(listOf("b"), find("pants"))
        assertEquals(listOf("b"), find("dirty"))
        assertEquals(listOf("b"), find("favourite olive"))
        assertEquals(listOf("c"), find("kurta"))
        assertEquals(listOf("c"), find("నీలి"))
        assertEquals(emptyList<String>(), find("navy festive"))
        assertEquals(3, find("  ").size)
    }

    @Test fun `outfit search looks at the pieces too`() {
        val s = WardrobeSnapshot(
            garments = items, outfits = listOf(Outfit("o1", "Office", false, 0, 0), Outfit("o2", "Party", true, 0, 0)),
            outfitItems = listOf(OutfitItem("o1", "a", Slot.TOP, 0), OutfitItem("o2", "c", Slot.FULL_BODY, 0)),
        )
        assertEquals(listOf("o1"), Search.outfits("navy", s).map { it.id })
        assertEquals(listOf("o2"), Search.outfits("party teal", s).map { it.id })
    }

    @Test fun `owner and imported text is flattened and bounded`() {
        assertEquals("a b", Text.cleanName(" a\n\t b\u0000 ", "x"))
        assertEquals("x", Text.cleanName(" \n ", "x"))
        assertEquals(Text.MAX_NAME, Text.cleanName("y".repeat(500), "x").length)
        assertEquals(listOf("work", "a b"), Text.cleanTags(listOf(" Work ", "work", "a,b", "")))
        assertTrue(Text.cleanTags(List(50) { "t$it" }).size == Text.MAX_TAGS)
    }
}
