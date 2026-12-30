package com.offlinewardrobe.core

/**
 * Every change the owner can make, as a pure function from one snapshot to the next.
 * The app writes the difference to Room in one transaction, and undo writes the earlier snapshot back.
 */
object Edits {
    fun putGarments(s: WardrobeSnapshot, garments: List<Garment>, now: Long): WardrobeSnapshot {
        val ids = garments.mapTo(HashSet()) { it.id }
        val known = s.cleanStates.mapTo(HashSet()) { it.garmentId }
        val bySlot = garments.associate { it.id to it.slot }
        return s.copy(
            garments = s.garments.filter { it.id !in ids } + garments,
            cleanStates = s.cleanStates + garments.filter { it.id !in known }.map { CleanState(it.id, LaundryState.CLEAN, now) },
            // A piece whose place on the body changed no longer matches the outfits that used it there.
            outfitItems = s.outfitItems.filter { bySlot[it.garmentId].let { slot -> slot == null || slot == it.slot } },
        ).withoutEmptyOutfits()
    }

    /** Removes the garment from outfits and history too. Photo files are cleaned up later, not here. */
    fun deleteGarment(s: WardrobeSnapshot, id: String): WardrobeSnapshot = s.copy(
        garments = s.garments.filter { it.id != id },
        outfitItems = s.outfitItems.filter { it.garmentId != id },
        wearEvents = s.wearEvents.filter { it.garmentId != id },
        cleanStates = s.cleanStates.filter { it.garmentId != id },
    ).withoutEmptyOutfits()

    /** The clothes that come with the app, so the owner can try it and clear them out later. */
    fun isSample(g: Garment, samplePhoto: String): Boolean = g.id.startsWith(SAMPLE_PREFIX) || g.originalFile == samplePhoto

    fun removeSamples(s: WardrobeSnapshot, samplePhoto: String): WardrobeSnapshot =
        s.garments.filter { isSample(it, samplePhoto) }.fold(s) { left, g -> deleteGarment(left, g.id) }

    private const val SAMPLE_PREFIX = "demo-"

    fun setLaundry(s: WardrobeSnapshot, ids: Set<String>, state: LaundryState, now: Long): WardrobeSnapshot {
        val existing = s.garments.mapTo(HashSet()) { it.id }
        val changed = ids.filter { it in existing }.map { CleanState(it, state, now) }
        return s.copy(cleanStates = s.cleanStates.filter { it.garmentId !in ids } + changed)
    }

    fun toggleGarmentFavourite(s: WardrobeSnapshot, id: String): WardrobeSnapshot =
        s.copy(garments = s.garments.map { if (it.id == id) it.copy(favourite = !it.favourite) else it })

    fun toggleOutfitFavourite(s: WardrobeSnapshot, id: String): WardrobeSnapshot =
        s.copy(outfits = s.outfits.map { if (it.id == id) it.copy(favourite = !it.favourite) else it })

    /** Creates the outfit, or replaces its name and pieces if the id already exists. */
    fun saveOutfit(s: WardrobeSnapshot, id: String, name: String, garmentIds: List<String>, now: Long): WardrobeSnapshot {
        val byId = s.garments.associateBy { it.id }
        val pieces = garmentIds.mapNotNull { byId[it] }.distinctBy { it.slot }
        require(pieces.isNotEmpty()) { "An outfit needs at least one item" }
        val before = s.outfits.firstOrNull { it.id == id }
        val outfit = Outfit(id, Text.cleanName(name, "Outfit"), before?.favourite ?: false, before?.createdAt ?: now, now)
        return s.copy(
            outfits = s.outfits.filter { it.id != id } + outfit,
            outfitItems = s.outfitItems.filter { it.outfitId != id } +
                pieces.mapIndexed { i, g -> OutfitItem(id, g.id, g.slot, i) },
        )
    }

    fun renameOutfit(s: WardrobeSnapshot, id: String, name: String, now: Long): WardrobeSnapshot = s.copy(
        outfits = s.outfits.map { if (it.id == id) it.copy(name = Text.cleanName(name, it.name), updatedAt = now) else it },
    )

    /** Plans go with the outfit. Wear history stays, because the clothes were still worn. */
    fun deleteOutfit(s: WardrobeSnapshot, id: String): WardrobeSnapshot = deleteOutfits(s, setOf(id))

    private fun deleteOutfits(s: WardrobeSnapshot, ids: Set<String>): WardrobeSnapshot = s.copy(
        outfits = s.outfits.filter { it.id !in ids },
        outfitItems = s.outfitItems.filter { it.outfitId !in ids },
        wearEvents = s.wearEvents.filter { it.kind == WearKind.WORN || it.outfitId !in ids }
            .map { if (it.outfitId in ids) it.copy(outfitId = null) else it },
    )

    private fun WardrobeSnapshot.withoutEmptyOutfits(): WardrobeSnapshot {
        val used = outfitItems.mapTo(HashSet()) { it.outfitId }
        val empty = outfits.filter { it.id !in used }.mapTo(HashSet()) { it.id }
        return if (empty.isEmpty()) this else deleteOutfits(this, empty)
    }

    /** One plan per day. A null outfit clears the day. */
    fun plan(s: WardrobeSnapshot, epochDay: Long, outfitId: String?, newId: () -> String): WardrobeSnapshot {
        val others = s.wearEvents.filter { it.kind != WearKind.PLANNED || it.epochDay != epochDay }
        val added = outfitId?.takeIf { id -> s.outfits.any { it.id == id } }
            ?.let { listOf(WearEvent(newId(), epochDay, WearKind.PLANNED, outfitId = it)) }.orEmpty()
        return s.copy(wearEvents = others + added)
    }

    /** Fills empty days, reusing a saved outfit when one already has exactly those pieces. */
    fun fillPlan(
        s: WardrobeSnapshot,
        days: List<Long>,
        ranked: List<RankedCombination>,
        now: Long,
        outfitName: (Long) -> String,
        newId: () -> String,
    ): WardrobeSnapshot {
        val planned = days.mapNotNull { day -> s.plannedOutfit(day)?.let { o -> day to s.itemsOf(o.id).mapTo(HashSet()) { it.garmentId } } }.toMap()
        val picks = FiveDayPlanner.fill(days - planned.keys, planned, ranked)
        return picks.entries.fold(s) { state, (day, combination) ->
            val ids = combination.garments.map { it.id }
            val same = state.outfits.firstOrNull { o -> state.itemsOf(o.id).mapTo(HashSet()) { it.garmentId } == ids.toSet() }
            val id = same?.id ?: newId()
            val saved = if (same != null) state else saveOutfit(state, id, outfitName(day), ids, now)
            plan(saved, day, id, newId)
        }
    }

    /** Records each piece as worn. Shoes and accessories stay clean when clothes go to the laundry. */
    fun wear(
        s: WardrobeSnapshot,
        epochDay: Long,
        outfitId: String,
        moveToLaundry: Boolean,
        now: Long,
        newId: () -> String,
    ): WardrobeSnapshot {
        val items = s.itemsOf(outfitId)
        val already = s.wearEvents.filter { it.kind == WearKind.WORN && it.epochDay == epochDay }.mapTo(HashSet()) { it.garmentId }
        val worn = s.copy(
            wearEvents = s.wearEvents + items.filter { it.garmentId !in already }
                .map { WearEvent(newId(), epochDay, WearKind.WORN, outfitId, it.garmentId) },
        )
        val clothes = items.filter { it.slot != Slot.FOOTWEAR && it.slot != Slot.ACCESSORY }.mapTo(HashSet()) { it.garmentId }
        return if (moveToLaundry) setLaundry(worn, clothes, LaundryState.DIRTY, now) else worn
    }
}

fun WardrobeSnapshot.plannedOutfit(epochDay: Long): Outfit? =
    wearEvents.firstOrNull { it.kind == WearKind.PLANNED && it.epochDay == epochDay }
        ?.let { e -> outfits.firstOrNull { it.id == e.outfitId } }

fun WardrobeSnapshot.wasWorn(epochDay: Long, outfitId: String): Boolean =
    wearEvents.any { it.kind == WearKind.WORN && it.epochDay == epochDay && it.outfitId == outfitId }

/** Garment id to the last day it was worn, ignoring anything after [today]. */
fun WardrobeSnapshot.lastWorn(today: Long): Map<String, Long> =
    wearEvents.filter { it.kind == WearKind.WORN && it.garmentId != null && it.epochDay <= today }
        .groupBy { it.garmentId!! }.mapValues { (_, events) -> events.maxOf { it.epochDay } }
