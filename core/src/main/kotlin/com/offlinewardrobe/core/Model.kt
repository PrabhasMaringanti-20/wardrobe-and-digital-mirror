package com.offlinewardrobe.core

import kotlinx.serialization.Serializable

/** Where a garment sits on the body outline. */
@Serializable
enum class Slot(val label: String) {
    TOP("Shirt"),
    BOTTOM("Trousers"),
    FOOTWEAR("Footwear"),
    FULL_BODY("Full outfit"),
    LAYER("Layer"),
    ACCESSORY("Accessory"),
    ;

    /** Optional slots may be left empty in the mirror. */
    val optional: Boolean get() = this == LAYER || this == ACCESSORY
}

@Serializable
enum class LaundryState { CLEAN, DIRTY }

@Serializable
enum class WearKind { PLANNED, WORN }

/** Crop edges as fractions (0..1) of the upright original photo. */
@Serializable
data class CropRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    val isValid: Boolean
        get() = listOf(left, top, right, bottom).all { it.isFinite() && it in 0f..1f } &&
            width >= MIN_SIZE - EPSILON && height >= MIN_SIZE - EPSILON

    /** Slides the whole rectangle, stopping at the photo's edges. */
    fun movedBy(dx: Float, dy: Float): CropRect {
        val x = dx.coerceIn(-left, 1f - right)
        val y = dy.coerceIn(-top, 1f - bottom)
        return CropRect(left + x, top + y, right + x, bottom + y)
    }

    /** Drags one edge or corner, keeping the rectangle inside the photo and at least [MIN_SIZE] wide. */
    fun resizedBy(handle: Handle, dx: Float, dy: Float): CropRect = CropRect(
        left = if (handle.left) (left + dx).coerceIn(0f, right - MIN_SIZE) else left,
        top = if (handle.top) (top + dy).coerceIn(0f, bottom - MIN_SIZE) else top,
        right = if (handle.right) (right + dx).coerceIn(left + MIN_SIZE, 1f) else right,
        bottom = if (handle.bottom) (bottom + dy).coerceIn(top + MIN_SIZE, 1f) else bottom,
    )

    enum class Handle(val left: Boolean, val top: Boolean, val right: Boolean, val bottom: Boolean) {
        TOP_LEFT(true, true, false, false),
        TOP_RIGHT(false, true, true, false),
        BOTTOM_LEFT(true, false, false, true),
        BOTTOM_RIGHT(false, false, true, true),
    }

    companion object {
        const val MIN_SIZE = 0.05f
        private const val EPSILON = 0.0005f
        val FULL = CropRect(0f, 0f, 1f, 1f)
        val DEFAULT = CropRect(0.1f, 0.1f, 0.9f, 0.9f)
    }
}

@Serializable
data class Category(val id: String, val name: String, val defaultSlot: Slot, val sortOrder: Int)

@Serializable
data class Garment(
    val id: String,
    val name: String,
    val categoryId: String,
    val slot: Slot,
    /** Content-addressed file name. Several garments may point at the same original photo. */
    val originalFile: String,
    val cropFile: String,
    val crop: CropRect,
    val hideBackground: Boolean,
    val colourKey: String,
    val colourHex: String,
    /** False while the colour is only the app's estimate from the photo. */
    val colourConfirmed: Boolean,
    val tags: List<String>,
    val favourite: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class Outfit(
    val id: String,
    val name: String,
    val favourite: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class OutfitItem(val outfitId: String, val garmentId: String, val slot: Slot, val position: Int)

/** PLANNED rows name an outfit for a day; WORN rows name each garment that was worn. */
@Serializable
data class WearEvent(
    val id: String,
    val epochDay: Long,
    val kind: WearKind,
    val outfitId: String? = null,
    val garmentId: String? = null,
)

@Serializable
data class CleanState(val garmentId: String, val state: LaundryState, val changedAt: Long)

/** Every row of every table. Used by undo, backup and restore. */
@Serializable
data class WardrobeSnapshot(
    val categories: List<Category> = emptyList(),
    val garments: List<Garment> = emptyList(),
    val outfits: List<Outfit> = emptyList(),
    val outfitItems: List<OutfitItem> = emptyList(),
    val wearEvents: List<WearEvent> = emptyList(),
    val cleanStates: List<CleanState> = emptyList(),
) {
    val dirtyIds: Set<String>
        get() = cleanStates.filter { it.state == LaundryState.DIRTY }.mapTo(HashSet()) { it.garmentId }

    fun itemsOf(outfitId: String): List<OutfitItem> =
        outfitItems.filter { it.outfitId == outfitId }.sortedBy { it.position }

    /** Every image this snapshot needs on disk. */
    val imageRefs: Set<ImageRef>
        get() = garments.flatMapTo(HashSet()) {
            listOf(ImageRef(ImageKind.ORIGINAL, it.originalFile), ImageRef(ImageKind.CROP, it.cropFile))
        }
}

enum class ImageKind(val dir: String) { ORIGINAL("originals"), CROP("crops") }

data class ImageRef(val kind: ImageKind, val name: String)

object Categories {
    const val SHIRTS = "shirts"
    const val TROUSERS = "trousers"
    const val FOOTWEAR = "footwear"
    const val ETHNIC = "ethnic"
    const val LAYERS = "layers"
    const val ACCESSORIES = "accessories"
    const val DRESSES = "dresses"

    val builtIn = listOf(
        Category(SHIRTS, "Shirts", Slot.TOP, 0),
        Category(TROUSERS, "Trousers", Slot.BOTTOM, 1),
        Category(FOOTWEAR, "Footwear", Slot.FOOTWEAR, 2),
        Category(ETHNIC, "Ethnic wear", Slot.FULL_BODY, 3),
        Category(LAYERS, "Layers", Slot.LAYER, 4),
        Category(ACCESSORIES, "Accessories", Slot.ACCESSORY, 5),
        Category(DRESSES, "Dresses", Slot.FULL_BODY, 6),
    )

    /** Ethnic wear can be a full look (saree, sherwani set) or just a top (kurta over jeans). */
    fun slotChoices(categoryId: String): List<Slot> = when (categoryId) {
        ETHNIC -> listOf(Slot.FULL_BODY, Slot.TOP, Slot.BOTTOM)
        else -> builtIn.firstOrNull { it.id == categoryId }?.let { listOf(it.defaultSlot) } ?: Slot.entries
    }
}

object Text {
    const val MAX_NAME = 60
    const val MAX_TAG = 24
    const val MAX_TAGS = 12
    val occasions = listOf("work", "casual", "festive", "sport")

    /** Owner text and imported text go through here: plain, single-line, bounded. */
    fun cleanName(raw: String, fallback: String): String =
        raw.map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }
            .joinToString("").trim().replace(Regex("\\s+"), " ").take(MAX_NAME).trim().ifEmpty { fallback }

    fun cleanTags(raw: List<String>): List<String> =
        raw.map { cleanName(it.replace(',', ' '), "").lowercase().take(MAX_TAG).trim() }
            .filter { it.isNotEmpty() }.distinct().take(MAX_TAGS)
}
