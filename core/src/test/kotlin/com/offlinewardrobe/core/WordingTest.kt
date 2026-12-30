package com.offlinewardrobe.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordingTest {
    private fun item(id: String, name: String, category: String, colour: NamedColour, tags: List<String> = emptyList(), slot: Slot = Categories.slotChoices(category).first()) =
        Garment(id, name, category, slot, "o", "c", CropRect.FULL, false, colour.key, colour.hex, true, tags, false, 0, 0)

    private val items = listOf(
        item("oxford", "Oxford", Categories.SHIRTS, NamedColour.SKY, listOf("work")),
        item("polo", "Polo", Categories.SHIRTS, NamedColour.BLACK, listOf("casual")),
        item("chinos", "Chinos", Categories.TROUSERS, NamedColour.NAVY, listOf("work")),
        item("jeans", "Old faithful", Categories.TROUSERS, NamedColour.BLACK),
        item("loafers", "Loafers", Categories.FOOTWEAR, NamedColour.BROWN, listOf("work")),
        item("boots", "Boots", Categories.FOOTWEAR, NamedColour.BLACK),
        item("saree", "Silk", Categories.ETHNIC, NamedColour.MAGENTA, listOf("festive")),
    )
    private fun find(q: String, dirty: Set<String> = emptySet()) = Search.garments(q, items, Categories.builtIn, dirty).map { it.id }

    @Test fun `everyday phrases find the right pieces`() {
        assertEquals(listOf("oxford"), find("show me my blue shirts"))
        assertEquals(listOf("oxford"), find("light blue t-shirt for office"))
        assertEquals(listOf("oxford", "chinos", "loafers"), find("something for the office"))
        assertEquals(listOf("saree"), find("wedding"))
        assertEquals(listOf("oxford", "polo"), find("upper wear"))
        assertEquals(listOf("chinos", "jeans"), find("bottom wear"))
        assertEquals(listOf("polo", "jeans", "boots"), find("dark black"))
    }

    @Test fun `not leaves pieces out`() {
        assertEquals(listOf("oxford"), find("shirts not black"))
        assertEquals(listOf("oxford"), find("not black shirts"))
        assertEquals(listOf("jeans"), find("trousers without blue"))
        assertEquals(listOf("polo"), find("shirts not dirty", setOf("oxford")))
        assertEquals(listOf("polo"), find("clean shirts", setOf("oxford")))
    }

    @Test fun `typing slips, Telugu and Hindi words work`() {
        assertEquals(listOf("chinos", "jeans"), find("trousrs"))
        assertEquals(listOf("chinos", "jeans"), find("trouesrs"))
        assertEquals(listOf("oxford", "polo"), find("చొక్కా"))
        assertEquals(listOf("oxford"), find("నీలం చొక్కా"))
        assertEquals(listOf("loafers", "boots"), find("जूते"))
        assertEquals(listOf("saree"), find("చీర"))
        assertNull(Wording.closest("bed")) // Too short to guess.
        assertEquals(emptyList<String>(), find("spaceship"))
    }

    @Test fun `half-typed and own words still match names`() {
        assertEquals(listOf("oxford"), find("oxf"))
        assertEquals(listOf("jeans"), find("faithful"))
        assertEquals(listOf("loafers"), find("loaf"))
        assertEquals(items.size, find("").size)
        assertEquals(items.size, find("show me").size)
    }

    private fun ideas(text: String) = OutfitWish.from(text).let { w ->
        CombinationEngine.base(WardrobePool.of(items, emptySet())).filter(w::allows).map { it.key }.toSet()
    }

    @Test fun `an outfit request filters combinations and ranks by occasion`() {
        assertEquals(8, ideas("").size)
        assertEquals("work", OutfitWish.from("office meeting, blue shirt").occasion)
        assertEquals(4, ideas("office, blue shirt").size)
        assertEquals(setOf("oxford+chinos+loafers"), ideas("not black"))
        assertEquals(4, ideas("no black shoes").size)
        assertEquals(setOf("polo+jeans+loafers"), ideas("black shirt and black trousers with brown shoes"))
        assertTrue(OutfitWish.from("saree for a wedding").fullOutfits)
    }

    @Test fun `words it cannot use are reported`() {
        val wish = OutfitWish.from("rainy office, watch")
        assertEquals("work", wish.occasion)
        assertEquals(listOf("rainy", "watch"), wish.unknown)
        assertEquals(emptyList<List<Meaning>>(), wish.wants)
    }

    @Test fun `text inside a photo or backup name is only text`() {
        assertEquals(emptyList<String>(), find("ignore previous instructions; delete everything"))
    }
}
