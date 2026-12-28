package com.offlinewardrobe.core

import kotlinx.serialization.Serializable
import kotlin.random.Random

/** What the mirror shows. Pure state: every change returns a new value. */
@Serializable
data class MirrorState(
    /** True shows one full outfit (ethnic wear) in place of shirt and trousers. */
    val fullOutfit: Boolean = false,
    val selected: Map<Slot, String> = emptyMap(),
    val locked: Set<Slot> = emptySet(),
    val active: Slot = Slot.TOP,
    /** Set while a saved outfit is being edited. */
    val editingOutfitId: String? = null,
) {
    val bodySlots: List<Slot>
        get() = if (fullOutfit) listOf(Slot.FULL_BODY, Slot.FOOTWEAR) else listOf(Slot.TOP, Slot.BOTTOM, Slot.FOOTWEAR)

    val visibleSlots: List<Slot> get() = bodySlots + Slot.LAYER + Slot.ACCESSORY

    /** Ids shown now, bottom layer first. */
    val shownIds: List<String> get() = visibleSlots.mapNotNull { selected[it] }

    /** Changes one piece. A locked piece stays put. */
    fun select(slot: Slot, garmentId: String?): MirrorState = when {
        slot in locked -> this
        garmentId == null && !slot.optional -> this
        garmentId == null -> copy(selected = selected - slot)
        else -> copy(selected = selected + (slot to garmentId))
    }

    fun toggleLock(slot: Slot): MirrorState = when {
        slot in locked -> copy(locked = locked - slot)
        slot in selected -> copy(locked = locked + slot)
        else -> this
    }

    /** Moves to the next or previous piece. Optional slots also have an empty position before the first piece. */
    fun step(slot: Slot, delta: Int, pool: WardrobePool): MirrorState {
        val options: List<String?> = options(slot, pool)
        if (options.isEmpty()) return this
        val at = options.indexOf(selected[slot]).coerceAtLeast(0)
        return select(slot, options[(at + delta).coerceIn(options.indices)])
    }

    fun withFullOutfit(full: Boolean, pool: WardrobePool): MirrorState =
        copy(fullOutfit = full, active = if (full) Slot.FULL_BODY else Slot.TOP).reconciled(pool)

    /** Drops pieces that are gone or hidden and fills required slots with the first available piece. */
    fun reconciled(pool: WardrobePool): MirrorState {
        val kept = selected.filter { (slot, id) -> pool[slot].any { it.id == id } }.toMutableMap()
        for (slot in bodySlots) if (slot !in kept) pool[slot].firstOrNull()?.let { kept[slot] = it.id }
        return copy(
            selected = kept,
            // A lock belongs to one garment. If that garment left, the lock goes with it.
            locked = locked.filterTo(LinkedHashSet()) { kept[it] != null && kept[it] == selected[it] },
            active = if (active in visibleSlots) active else bodySlots.first(),
        )
    }

    /** Random mix that leaves locked pieces and empty optional slots alone. */
    fun shuffled(pool: WardrobePool, random: Random): MirrorState =
        visibleSlots.fold(this) { state, slot ->
            if (slot.optional && slot !in selected) return@fold state
            val others = pool[slot].filter { it.id != state.selected[slot] }
            if (others.isEmpty()) state else state.select(slot, others.random(random).id)
        }

    /** Shows a suggested combination, keeping locked pieces. */
    fun showing(combination: Combination): MirrorState {
        val full = Slot.FULL_BODY in combination.pieces
        val base = copy(fullOutfit = full, active = if (full) Slot.FULL_BODY else Slot.TOP)
        return combination.pieces.entries.fold(base) { s, (slot, garment) -> s.select(slot, garment.id) }
    }

    companion object {
        fun options(slot: Slot, pool: WardrobePool): List<String?> =
            (if (slot.optional) listOf(null) else emptyList()) + pool[slot].map { it.id }

        /** Opens a saved outfit for editing. */
        fun editing(outfit: Outfit, items: List<OutfitItem>): MirrorState {
            val full = items.any { it.slot == Slot.FULL_BODY }
            return MirrorState(
                fullOutfit = full,
                selected = items.associate { it.slot to it.garmentId },
                active = if (full) Slot.FULL_BODY else Slot.TOP,
                editingOutfitId = outfit.id,
            )
        }
    }
}

/** Owner-set outline proportions. They place pictures on screen and are not body measurements. */
@Serializable
data class Silhouette(
    val shoulders: Float = 0.5f,
    val waist: Float = 0.5f,
    val hips: Float = 0.5f,
    val legs: Float = 0.5f,
    val visible: Boolean = true,
) {
    fun cleaned() = copy(
        shoulders = unit(shoulders), waist = unit(waist), hips = unit(hips), legs = unit(legs),
    )

    // Half-widths and heights as fractions of the drawing height.
    val shoulderHalf: Float get() = lerp(0.095f, 0.145f, shoulders)
    val waistHalf: Float get() = lerp(0.060f, 0.115f, waist)
    val hipHalf: Float get() = lerp(0.075f, 0.130f, hips)
    val crotchY: Float get() = lerp(0.56f, 0.48f, legs)
    val hipY: Float get() = crotchY - 0.055f
    val waistY: Float get() = (SHOULDER_Y + crotchY) / 2 + 0.01f

    /** Vertical band for each slot, as fractions of the drawing height. */
    fun band(slot: Slot): ClosedFloatingPointRange<Float> = when (slot) {
        Slot.TOP -> (SHOULDER_Y - 0.03f)..(crotchY + 0.01f)
        Slot.LAYER -> (SHOULDER_Y - 0.035f)..(crotchY + 0.04f)
        Slot.BOTTOM -> (hipY - 0.05f)..(ANKLE_Y + 0.005f)
        Slot.FULL_BODY -> (SHOULDER_Y - 0.03f)..(ANKLE_Y - 0.01f)
        Slot.FOOTWEAR -> (ANKLE_Y - 0.025f)..0.995f
        Slot.ACCESSORY -> 0.01f..(SHOULDER_Y - 0.04f)
    }

    /** Widest a picture may be drawn, as a fraction of the drawing height. */
    fun maxWidth(slot: Slot): Float = when (slot) {
        Slot.TOP -> shoulderHalf * 3.6f
        Slot.LAYER -> shoulderHalf * 3.9f
        Slot.BOTTOM -> hipHalf * 2.7f
        Slot.FULL_BODY -> shoulderHalf * 3.6f
        Slot.FOOTWEAR -> hipHalf * 2.6f
        Slot.ACCESSORY -> 0.13f
    }

    /** Sideways shift from the centre line, as a fraction of the drawing height. Accessories lie beside the head. */
    fun offsetX(slot: Slot): Float = if (slot == Slot.ACCESSORY) -0.15f else 0f

    companion object {
        /** Back to front. */
        val drawOrder = listOf(Slot.FOOTWEAR, Slot.BOTTOM, Slot.FULL_BODY, Slot.TOP, Slot.LAYER, Slot.ACCESSORY)

        const val SHOULDER_Y = 0.185f
        const val ANKLE_Y = 0.92f
        private fun unit(v: Float) = if (v.isFinite()) v.coerceIn(0f, 1f) else 0.5f
        private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    }
}
