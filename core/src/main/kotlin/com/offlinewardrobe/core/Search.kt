package com.offlinewardrobe.core

import java.text.Normalizer

/** On-device search over names, categories, colours, tags and laundry status. All words must match. */
object Search {
    private val marks = Regex("\\p{Mn}+")
    private val split = Regex("[^\\p{L}\\p{N}]+")

    // Owner words that differ from the category names.
    private val synonyms = mapOf(
        Categories.SHIRTS to "tshirt tee blouse top",
        Categories.TROUSERS to "pants jeans chinos bottoms",
        Categories.FOOTWEAR to "shoes sandals sneakers boots",
        Categories.ETHNIC to "kurta saree sari sherwani lehenga traditional",
        Categories.LAYERS to "jacket coat sweater blazer",
        Categories.ACCESSORIES to "watch belt scarf dupatta",
    )

    fun garments(
        query: String,
        garments: List<Garment>,
        categories: List<Category>,
        dirtyIds: Set<String>,
    ): List<Garment> {
        val words = words(query)
        if (words.isEmpty()) return garments
        val names = categories.associate { it.id to it.name }
        return garments.filter { g ->
            matches(
                words,
                listOf(
                    g.name, names[g.categoryId].orEmpty(), synonyms[g.categoryId].orEmpty(), g.slot.label,
                    NamedColour.of(g.colourKey)?.label.orEmpty(), g.tags.joinToString(" "),
                    if (g.id in dirtyIds) "dirty laundry" else "clean",
                    if (g.favourite) "favourite favorite" else "",
                ).joinToString(" "),
            )
        }
    }

    fun outfits(query: String, snapshot: WardrobeSnapshot): List<Outfit> {
        val words = words(query)
        if (words.isEmpty()) return snapshot.outfits
        val byId = snapshot.garments.associateBy { it.id }
        val items = snapshot.outfitItems.groupBy { it.outfitId }
        return snapshot.outfits.filter { o ->
            val pieces = items[o.id].orEmpty().mapNotNull { byId[it.garmentId] }
            matches(
                words,
                o.name + " " + pieces.joinToString(" ") {
                    it.name + " " + NamedColour.of(it.colourKey)?.label.orEmpty() + " " + it.tags.joinToString(" ")
                } + if (o.favourite) " favourite favorite" else "",
            )
        }
    }

    private fun matches(words: List<String>, text: String): Boolean {
        val haystack = words(text)
        return words.all { w -> haystack.any { it.startsWith(w) } }
    }

    private fun words(s: String): List<String> =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase().split(split).filter { it.isNotEmpty() }
}
