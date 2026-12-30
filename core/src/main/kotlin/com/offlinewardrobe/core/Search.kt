package com.offlinewardrobe.core

import com.offlinewardrobe.core.Wording.fits

/**
 * On-device search over names, categories, colours, tags and laundry status.
 * Understands phrases such as "clean blue office shirts, not navy" through [Wording].
 */
object Search {
    // Owner words that differ from the category names.
    private val synonyms = mapOf(
        Categories.SHIRTS to "tshirt tee blouse top",
        Categories.TROUSERS to "pants jeans chinos bottoms",
        Categories.FOOTWEAR to "shoes sandals sneakers boots",
        Categories.ETHNIC to "kurta saree sari sherwani lehenga traditional",
        Categories.LAYERS to "jacket coat sweater blazer",
        Categories.ACCESSORIES to "watch belt scarf dupatta",
        Categories.DRESSES to "dress gown frock jumpsuit",
    )

    fun garments(
        query: String,
        garments: List<Garment>,
        categories: List<Category>,
        dirtyIds: Set<String>,
    ): List<Garment> {
        val names = categories.associate { it.id to it.name }
        val texts = garments.map { g ->
            Wording.words(
                listOf(
                    g.name, names[g.categoryId].orEmpty(), synonyms[g.categoryId].orEmpty(), g.slot.label,
                    NamedColour.of(g.colourKey)?.label.orEmpty(), g.tags.joinToString(" "),
                    if (g.id in dirtyIds) "dirty laundry" else "clean",
                    if (g.favourite) "favourite favorite" else "",
                ).joinToString(" "),
            )
        }
        val (avoided, wanted) = terms(query, texts).partition { it.avoid }
        if (avoided.isEmpty() && wanted.isEmpty()) return garments
        fun hit(term: Term, i: Int) = starts(term.word, texts[i]) || term.meaning?.fits(garments[i], garments[i].id in dirtyIds) == true
        // A piece has one colour and one category, so "blue black shirts" can only mean either colour.
        val groups = wanted.groupBy { t -> if (t.meaning is Meaning.Colour || t.meaning is Meaning.Kind) t.meaning::class else t }.values
        return garments.filterIndexed { i, _ -> groups.all { g -> g.any { hit(it, i) } } && avoided.none { hit(it, i) } }
    }

    /** Only the word right after "not" is avoided, so "not black shirts" still means shirts. */
    private fun terms(query: String, texts: List<List<String>>): List<Term> = Wording.clauses(query).flatMap { clause ->
        clause.mapIndexed { i, t ->
            val seen = t.meaning != null || texts.any { starts(t.word, it) }
            t.copy(avoid = t.avoid && i == 0, meaning = if (seen) t.meaning else Wording.closest(t.word))
        }
    }

    private fun starts(phrase: String, text: List<String>) = phrase.split(' ').all { w -> text.any { it.startsWith(w) } }

    fun outfits(query: String, snapshot: WardrobeSnapshot): List<Outfit> {
        val words = Wording.words(query)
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
        val haystack = Wording.words(text)
        return words.all { w -> haystack.any { it.startsWith(w) } }
    }
}
