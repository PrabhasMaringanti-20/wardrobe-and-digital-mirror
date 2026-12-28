package com.offlinewardrobe.core

fun garment(
    id: String,
    slot: Slot,
    colour: NamedColour = NamedColour.NAVY,
    tags: List<String> = emptyList(),
    favourite: Boolean = false,
    file: String = fakeName(id),
    createdAt: Long = 0,
) = Garment(
    id = id, name = "Item $id", categoryId = Categories.builtIn.first { it.defaultSlot == slot }.id, slot = slot,
    originalFile = file, cropFile = fakeName("crop-$id"), crop = CropRect.DEFAULT, hideBackground = false,
    colourKey = colour.key, colourHex = colour.hex, colourConfirmed = false, tags = tags, favourite = favourite,
    createdAt = createdAt, updatedAt = createdAt,
)

/** A well-formed content-addressed name that stands for nothing on disk. */
fun fakeName(seed: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(seed.toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg"

/** The brief's wardrobe: 5 shirts, 5 trousers, 3 pairs of footwear. */
fun acceptanceWardrobe(): List<Garment> =
    (1..5).map { garment("shirt-$it", Slot.TOP, NamedColour.entries[it + 9]) } +
        (1..5).map { garment("trousers-$it", Slot.BOTTOM, NamedColour.entries[it]) } +
        (1..3).map { garment("shoes-$it", Slot.FOOTWEAR, NamedColour.BROWN) }
