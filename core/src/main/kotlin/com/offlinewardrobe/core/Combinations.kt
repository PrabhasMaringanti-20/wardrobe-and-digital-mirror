package com.offlinewardrobe.core

import java.util.PriorityQueue

/** Garments that may be worn now, grouped by where they sit on the body. */
class WardrobePool private constructor(
    val bySlot: Map<Slot, List<Garment>>,
    /** Dirty pieces that were left out. */
    val hiddenDirty: Int,
) {
    operator fun get(slot: Slot): List<Garment> = bySlot[slot].orEmpty()

    fun find(id: String): Garment? = bySlot.values.firstNotNullOfOrNull { list -> list.firstOrNull { it.id == id } }

    /** Shirt x trousers x footwear. Every triple uses different garment ids, so all are distinct. */
    val baseCount: Long
        get() = this[Slot.TOP].size.toLong() * this[Slot.BOTTOM].size * this[Slot.FOOTWEAR].size

    /** Ethnic or other full outfits x footwear. Counted apart from the base combinations. */
    val fullOutfitCount: Long get() = this[Slot.FULL_BODY].size.toLong() * this[Slot.FOOTWEAR].size

    companion object {
        /**
         * Leaves dirty pieces out unless [includeDirty] is set.
         * [alwaysInclude] keeps the pieces of an outfit that is being edited.
         */
        fun of(
            garments: List<Garment>,
            dirtyIds: Set<String>,
            includeDirty: Boolean = false,
            alwaysInclude: Set<String> = emptySet(),
        ): WardrobePool {
            val (usable, hidden) = garments.partition { includeDirty || it.id !in dirtyIds || it.id in alwaysInclude }
            return WardrobePool(
                usable.sortedWith(compareBy({ it.createdAt }, { it.id })).groupBy { it.slot },
                hidden.size,
            )
        }
    }
}

data class Combination(val pieces: Map<Slot, Garment>) {
    val key: String = pieces.toSortedMap().values.joinToString("+") { it.id }
    val garments: List<Garment> get() = pieces.toSortedMap().values.toList()
}

object CombinationEngine {
    fun base(pool: WardrobePool): Sequence<Combination> = sequence {
        for (top in pool[Slot.TOP]) for (bottom in pool[Slot.BOTTOM]) for (shoe in pool[Slot.FOOTWEAR]) {
            yield(Combination(mapOf(Slot.TOP to top, Slot.BOTTOM to bottom, Slot.FOOTWEAR to shoe)))
        }
    }

    fun fullOutfits(pool: WardrobePool): Sequence<Combination> = sequence {
        for (full in pool[Slot.FULL_BODY]) for (shoe in pool[Slot.FOOTWEAR]) {
            yield(Combination(mapOf(Slot.FULL_BODY to full, Slot.FOOTWEAR to shoe)))
        }
    }
}

enum class Reason(val text: String) {
    NEUTRAL_BASE("Neutral with a colour"),
    TWO_NEUTRALS("Two neutrals"),
    SAME_FAMILY("Shades of one colour"),
    NEIGHBOURS("Neighbouring colours"),
    OPPOSITES("Opposite colours"),
    COLOURS_COMPETE("Colours may compete"),
    LIGHT_AND_DARK("Light and dark contrast"),
    LITTLE_CONTRAST("Little light-dark contrast"),
    OCCASION("Tagged for this occasion"),
    SHARED_TAG("Pieces share a tag"),
    RESTED("Not worn lately"),
    WORN_RECENTLY("Worn in the last two days"),
    FAVOURITE("Includes a favourite"),
}

/** [score] only orders results. It is not a percentage and is not shown to the owner. */
data class RankedCombination(val combination: Combination, val score: Int, val reasons: List<Reason>)

/** What the rules may look at besides the garments themselves. */
data class RankContext(
    val occasion: String? = null,
    val today: Long = 0,
    /** Garment id to the last day it was worn. */
    val lastWorn: Map<String, Long> = emptyMap(),
    /** Slots the owner locked, with the garment that must stay. */
    val locked: Map<Slot, String> = emptyMap(),
)

/**
 * Offline ranking from fixed rules on colour words, tags and wear history.
 * It knows nothing about size, cut or comfort and says nothing about them.
 */
object RulesEngine {
    fun score(combination: Combination, context: RankContext): RankedCombination {
        val pieces = combination.garments
        val reasons = ArrayList<Reason>()
        var score = 30
        fun add(points: Int, reason: Reason) { score += points; reasons += reason }

        val top = combination.pieces[Slot.TOP]
        val bottom = combination.pieces[Slot.BOTTOM]
        if (top != null && bottom != null) {
            harmony(top, bottom).let { (points, reason) -> add(points, reason) }
            val gap = kotlin.math.abs(Colours.lightness(rgb(top)) - Colours.lightness(rgb(bottom)))
            if (gap >= 30) add(12, Reason.LIGHT_AND_DARK)
            if (gap < 10) add(-8, Reason.LITTLE_CONTRAST)
        }
        combination.pieces[Slot.FOOTWEAR]?.let { shoe ->
            if (named(shoe).neutral) score += 5
            // Brown shoes read better away from black trousers.
            if (named(shoe) in browns && bottom != null && named(bottom) == NamedColour.BLACK) score -= 6
        }

        val occasion = context.occasion
        if (occasion != null) {
            val matches = pieces.count { occasion in it.tags }
            score += 14 * matches - 14 * (pieces.size - matches)
            if (matches == pieces.size) reasons += Reason.OCCASION
        } else if (pieces.map { it.tags.toSet() }.reduce { a, b -> a intersect b }.isNotEmpty()) {
            add(8, Reason.SHARED_TAG)
        }

        // Shoes are re-worn daily, so only clothes count towards rest.
        val days = pieces.filter { it.slot != Slot.FOOTWEAR }.map { g ->
            context.lastWorn[g.id]?.let { context.today - it } ?: Long.MAX_VALUE
        }
        if (days.any { it in 0..2 }) add(-15, Reason.WORN_RECENTLY)
        else if (days.isNotEmpty() && days.all { it >= 7 }) add(4, Reason.RESTED)

        val favourites = pieces.count { it.favourite }
        if (favourites > 0) add(4 * favourites, Reason.FAVOURITE)
        return RankedCombination(combination, score, reasons)
    }

    /**
     * Best first, ties broken by garment id so the same wardrobe always gives the same order.
     * Keeps only [limit] results in memory, so large wardrobes stay cheap.
     */
    fun rank(combinations: Sequence<Combination>, context: RankContext, limit: Int = MAX_LISTED): List<RankedCombination> {
        val best = compareByDescending<RankedCombination> { it.score }.thenBy { it.combination.key }
        val heap = PriorityQueue(best.reversed())
        for (c in combinations) {
            if (context.locked.any { (slot, id) -> c.pieces[slot]?.let { it.id != id } == true }) continue
            heap += score(c, context)
            if (heap.size > limit) heap.poll()
        }
        return heap.sortedWith(best)
    }

    private fun harmony(a: Garment, b: Garment): Pair<Int, Reason> {
        val na = named(a)
        val nb = named(b)
        if (na.neutral && nb.neutral) return 16 to Reason.TWO_NEUTRALS
        if (na.neutral || nb.neutral) return 20 to Reason.NEUTRAL_BASE
        val ha = Colours.hue(rgb(a))
        val hb = Colours.hue(rgb(b))
        if (ha == null || hb == null) return 12 to Reason.NEUTRAL_BASE
        val gap = Colours.hueGap(ha, hb)
        return when {
            gap <= 18 -> 10 to Reason.SAME_FAMILY
            gap <= 50 -> 8 to Reason.NEIGHBOURS
            gap >= 150 -> 6 to Reason.OPPOSITES
            else -> -12 to Reason.COLOURS_COMPETE
        }
    }

    private fun named(g: Garment) = NamedColour.of(g.colourKey) ?: Colours.nearest(Colours.rgb(g.colourHex))
    private fun rgb(g: Garment) = Colours.rgb(g.colourHex)
    private val browns = setOf(NamedColour.BROWN, NamedColour.TAN)

    const val MAX_LISTED = 500
}

/** Fills empty days from the ranked list without repeating a shirt or full outfit. */
object FiveDayPlanner {
    const val DAYS = 5

    fun fill(
        emptyDays: List<Long>,
        alreadyPlanned: Map<Long, Set<String>>,
        ranked: List<RankedCombination>,
    ): Map<Long, Combination> {
        val usedMain = alreadyPlanned.values.flatten().toHashSet()
        val byDay = HashMap(alreadyPlanned)
        val result = LinkedHashMap<Long, Combination>()
        for (day in emptyDays.sorted()) {
            val neighbours = byDay[day - 1].orEmpty() + byDay[day + 1].orEmpty()
            val fresh = ranked.filter { r -> mainPiece(r.combination).id !in usedMain }
            // Prefer different trousers from the day before and after; accept a repeat if nothing else is left.
            val pick = fresh.firstOrNull { it.combination.pieces[Slot.BOTTOM]?.id !in neighbours } ?: fresh.firstOrNull() ?: break
            result[day] = pick.combination
            usedMain += mainPiece(pick.combination).id
            byDay[day] = pick.combination.garments.mapTo(HashSet()) { it.id }
        }
        return result
    }

    private fun mainPiece(c: Combination) = c.pieces[Slot.TOP] ?: c.pieces.getValue(Slot.FULL_BODY)
}
