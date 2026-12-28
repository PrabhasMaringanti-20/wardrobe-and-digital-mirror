package com.offlinewardrobe.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CombinationTest {
    private val wardrobe = acceptanceWardrobe()

    private fun distinct(pool: WardrobePool) = CombinationEngine.base(pool).map { it.key }.toSet().size

    @Test fun `5 shirts, 5 trousers and 3 shoes give 75 distinct combinations`() {
        val pool = WardrobePool.of(wardrobe, emptySet())
        assertEquals(75L, pool.baseCount)
        assertEquals(75, distinct(pool))
        assertEquals(75, RulesEngine.rank(CombinationEngine.base(pool), RankContext()).map { it.combination.key }.toSet().size)
    }

    @Test fun `one dirty shirt leaves 60`() {
        val pool = WardrobePool.of(wardrobe, setOf("shirt-2"))
        assertEquals(60L, pool.baseCount)
        assertEquals(60, distinct(pool))
        assertEquals(1, pool.hiddenDirty)
        assertTrue(CombinationEngine.base(pool).none { it.pieces.getValue(Slot.TOP).id == "shirt-2" })
    }

    @Test fun `dirty pieces return only when asked for or pinned by an outfit being edited`() {
        assertEquals(75L, WardrobePool.of(wardrobe, setOf("shirt-2"), includeDirty = true).baseCount)
        assertEquals(75L, WardrobePool.of(wardrobe, setOf("shirt-2"), alwaysInclude = setOf("shirt-2")).baseCount)
    }

    @Test fun `ethnic wear, layers and accessories do not change the base count`() {
        val extra = listOf(garment("kurta", Slot.FULL_BODY), garment("blazer", Slot.LAYER), garment("scarf", Slot.ACCESSORY))
        val pool = WardrobePool.of(wardrobe + extra, emptySet())
        assertEquals(75L, pool.baseCount)
        assertEquals(3L, pool.fullOutfitCount)
    }

    @Test fun `an empty slot gives no combinations`() {
        val pool = WardrobePool.of(wardrobe.filter { it.slot != Slot.FOOTWEAR }, emptySet())
        assertEquals(0L, pool.baseCount)
        assertEquals(0, distinct(pool))
    }

    @Test fun `ranking is stable, respects locks and honours the limit`() {
        val pool = WardrobePool.of(wardrobe, emptySet())
        val shuffledPool = WardrobePool.of(wardrobe.shuffled(Random(4)), emptySet())
        fun keys(p: WardrobePool, limit: Int = 500) = RulesEngine.rank(CombinationEngine.base(p), RankContext(), limit).map { it.combination.key }
        assertEquals(keys(pool), keys(shuffledPool))
        assertEquals(keys(pool).take(10), keys(pool, 10))
        val locked = RulesEngine.rank(CombinationEngine.base(pool), RankContext(locked = mapOf(Slot.TOP to "shirt-3")))
        assertEquals(15, locked.size)
        assertTrue(locked.all { it.combination.pieces.getValue(Slot.TOP).id == "shirt-3" })
    }

    @Test fun `rules favour harmony, occasion and rested clothes`() {
        val shoes = garment("s", Slot.FOOTWEAR, NamedColour.BLACK, listOf("work"))
        fun score(top: Garment, bottom: Garment, c: RankContext = RankContext(today = 100)) =
            RulesEngine.score(Combination(mapOf(Slot.TOP to top, Slot.BOTTOM to bottom, Slot.FOOTWEAR to shoes)), c)

        val white = garment("w", Slot.TOP, NamedColour.WHITE, listOf("work"))
        val navy = garment("n", Slot.BOTTOM, NamedColour.NAVY, listOf("work"))
        val green = garment("g", Slot.BOTTOM, NamedColour.GREEN)
        val orange = garment("o", Slot.TOP, NamedColour.ORANGE)
        assertTrue(score(white, navy).score > score(orange, green).score)
        assertTrue(Reason.COLOURS_COMPETE in score(orange, green).reasons)
        val work = RankContext(occasion = "work", today = 100)
        assertTrue(score(white, navy, work).score > score(orange, navy, work).score)
        assertTrue(Reason.OCCASION in score(white, navy, work).reasons)
        val worn = RankContext(today = 100, lastWorn = mapOf("w" to 99L))
        assertTrue(score(white, navy, worn).score < score(white, navy).score)
        assertTrue(Reason.WORN_RECENTLY in score(white, navy, worn).reasons)
    }

    @Test fun `no reason claims anything about fit`() {
        val banned = Regex("\\b(fit|fits|fitting|size|sizes|flatter\\w*|slim\\w*|tailored|comfort\\w*)\\b", RegexOption.IGNORE_CASE)
        assertTrue(Reason.entries.none { banned.containsMatchIn(it.text) })
    }

    @Test fun `planner fills five days without repeating a shirt`() {
        val pool = WardrobePool.of(wardrobe, emptySet())
        val ranked = RulesEngine.rank(CombinationEngine.base(pool), RankContext())
        val plan = FiveDayPlanner.fill((0L..4L).toList(), emptyMap(), ranked)
        assertEquals(5, plan.size)
        assertEquals(5, plan.values.map { it.pieces.getValue(Slot.TOP).id }.toSet().size)
        plan.values.zipWithNext { a, b -> assertNotEquals(a.pieces[Slot.BOTTOM], b.pieces[Slot.BOTTOM]) }
    }

    @Test fun `planner keeps existing plans and stops when clean shirts run out`() {
        val pool = WardrobePool.of(wardrobe, setOf("shirt-1", "shirt-2", "shirt-3"))
        val ranked = RulesEngine.rank(CombinationEngine.base(pool), RankContext())
        val plan = FiveDayPlanner.fill(listOf(1, 2, 3, 4), mapOf(0L to setOf("shirt-4", "trousers-1", "shoes-1")), ranked)
        assertEquals(setOf(1L), plan.keys)
        assertEquals("shirt-5", plan.getValue(1).pieces.getValue(Slot.TOP).id)
        assertFalse(0L in plan)
    }
}
