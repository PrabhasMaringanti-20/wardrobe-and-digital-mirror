package com.offlinewardrobe.core

import java.text.Normalizer
import kotlin.math.abs

/** What one word, or a pair such as "sky blue", means to a wardrobe. */
sealed interface Meaning {
    data class Colour(val any: Set<NamedColour>) : Meaning
    data class Shade(val dark: Boolean) : Meaning
    data class Kind(val categoryId: String) : Meaning
    data class Place(val slot: Slot) : Meaning
    data class Occasion(val tag: String) : Meaning
    data class Laundry(val dirty: Boolean) : Meaning
    data object Favourite : Meaning
}

/** One searched word. [avoid] is set by words such as "not" and "without". */
data class Term(val word: String, val meaning: Meaning?, val avoid: Boolean = false)

/**
 * Turns everyday phrases into filters with a fixed word list, on the phone.
 * It knows wardrobe words only: English, plus common Telugu and Hindi ones. It is not a chat model.
 */
object Wording {
    private val latinMarks = Regex("[\\u0300-\\u036f]+")
    // Vowel signs in Indian scripts are marks (M), so they must not split a word.
    private val split = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val clauseBreak = Regex("[,;.&+\\n]|\\b(?:and|with|but|plus)\\b")
    private val tShirt = Regex("\\bt[- ]shirt")

    fun words(text: String): List<String> = plain(text).split(split).filter { it.isNotEmpty() }

    private fun plain(text: String): String =
        Normalizer.normalize(Normalizer.normalize(text, Normalizer.Form.NFD).replace(latinMarks, ""), Normalizer.Form.NFC)
            .lowercase().replace("n't", "nt").replace(tShirt, "tshirt")

    private val fillers = words(
        "a an the my me i im we want wants need needs show find give get for to of in on at is are be it that this some something anything " +
            "any all please wear wearing go going look looking today tomorrow tonight day colour color coloured colored clothes clothing item items or and with but plus",
    ).toSet()
    private val negators = setOf("not", "no", "without", "except", "avoid", "never", "non", "dont", "nothing")

    private val meanings: Map<String, Meaning> = buildMap {
        fun put(words: String, meaning: Meaning) { for (word in words(words)) this[word] = meaning }
        fun colour(words: String, vararg any: NamedColour) = put(words, Meaning.Colour(any.toSet()))
        put("shirt shirts tshirt tshirts tee tees blouse blouses చొక్కా షర్ట్ कमीज कमीज़ शर्ट", Meaning.Kind(Categories.SHIRTS))
        put("trouser trousers pant pants jeans chinos shorts skirt skirts leggings ప్యాంటు ప్యాంట్ पैंट", Meaning.Kind(Categories.TROUSERS))
        put("shoe shoes footwear sandal sandals sneaker sneakers boot boots heels slippers chappal chappals బూట్లు చెప్పులు जूते चप्पल", Meaning.Kind(Categories.FOOTWEAR))
        put("ethnic traditional kurta kurtas kurti kurtis saree sarees sari sherwani lehenga salwar dhoti lungi pancha చీర కుర్తా ధోతి साड़ी कुर्ता", Meaning.Kind(Categories.ETHNIC))
        put("layer layers jacket jackets coat coats blazer blazers sweater sweaters hoodie hoodies cardigan", Meaning.Kind(Categories.LAYERS))
        put("accessory accessories watch belt belts scarf scarves dupatta tie ties bag bags cap hat hats", Meaning.Kind(Categories.ACCESSORIES))
        put("dress dresses gown gowns frock frocks jumpsuit", Meaning.Kind(Categories.DRESSES))
        put("top tops upper upperwear topwear", Meaning.Place(Slot.TOP))
        put("bottom bottoms lower lowerwear bottomwear", Meaning.Place(Slot.BOTTOM))
        with(NamedColour.entries.associateBy { it.name }) {
            colour("black నలుపు काला", getValue("BLACK"))
            colour("white తెలుపు सफेद", getValue("WHITE"), getValue("CREAM"))
            colour("grey gray", getValue("GREY"), getValue("LIGHT_GREY"), getValue("CHARCOAL"))
            colour("blue నీలం नीला", getValue("BLUE"), getValue("SKY"), getValue("NAVY"), getValue("DENIM"))
            colour("red ఎరుపు लाल", getValue("RED"), getValue("MAROON"))
            colour("green ఆకుపచ్చ हरा", getValue("GREEN"), getValue("OLIVE"), getValue("MINT"))
            colour("yellow పసుపు पीला", getValue("YELLOW"), getValue("MUSTARD"))
            colour("pink గులాబీ गुलाबी", getValue("PINK"), getValue("MAGENTA"))
            colour("orange నారింజ नारंगी", getValue("ORANGE"), getValue("CORAL"))
            colour("brown గోధుమ भूरा", getValue("BROWN"), getValue("TAN"))
            colour("purple violet", getValue("PURPLE"), getValue("LAVENDER"))
            colour("beige khaki", getValue("BEIGE"), getValue("TAN"), getValue("CREAM"))
            colour("burgundy wine", getValue("MAROON"))
            colour("turquoise", getValue("TEAL"))
            for (one in listOf("CHARCOAL", "CREAM", "TAN", "NAVY", "MAROON", "CORAL", "MAGENTA", "MUSTARD", "OLIVE", "MINT", "TEAL", "SKY", "DENIM", "LAVENDER")) colour(one, getValue(one))
        }
        put("dark", Meaning.Shade(true))
        put("light pale bright", Meaning.Shade(false))
        put("work office meeting interview formal business", Meaning.Occasion("work"))
        put("casual everyday weekend relaxed college outing", Meaning.Occasion("casual"))
        put("festive festival party wedding pooja puja diwali deepavali ugadi sankranti pongal eid christmas ceremony పెళ్లి పండుగ शादी त्योहार", Meaning.Occasion("festive"))
        put("sport sports gym running workout exercise yoga cricket", Meaning.Occasion("sport"))
        put("clean washed ready", Meaning.Laundry(false))
        put("dirty laundry unwashed", Meaning.Laundry(true))
        put("favourite favourites favorite favorites loved", Meaning.Favourite)
    }

    private val pairs: Map<Pair<String, String>, Meaning> = mapOf(
        ("sky" to "blue") to setOf(NamedColour.SKY), ("light" to "blue") to setOf(NamedColour.SKY),
        ("navy" to "blue") to setOf(NamedColour.NAVY), ("dark" to "blue") to setOf(NamedColour.NAVY, NamedColour.DENIM),
        ("denim" to "blue") to setOf(NamedColour.DENIM), ("light" to "grey") to setOf(NamedColour.LIGHT_GREY),
        ("light" to "gray") to setOf(NamedColour.LIGHT_GREY), ("dark" to "grey") to setOf(NamedColour.CHARCOAL),
        ("dark" to "gray") to setOf(NamedColour.CHARCOAL), ("light" to "green") to setOf(NamedColour.MINT),
        ("dark" to "green") to setOf(NamedColour.GREEN, NamedColour.OLIVE), ("dark" to "red") to setOf(NamedColour.MAROON),
        ("light" to "pink") to setOf(NamedColour.PINK), ("off" to "white") to setOf(NamedColour.CREAM),
    ).mapValues { Meaning.Colour(it.value) }

    /** One list of terms per part of the phrase: "blue shirt, not black shoes" has two parts. */
    fun clauses(text: String): List<List<Term>> = plain(text).split(clauseBreak).flatMap { part ->
        val out = arrayListOf(ArrayList<Term>())
        val tokens = words(part)
        var avoid = false
        var i = 0
        while (i < tokens.size) {
            val word = tokens[i]
            val pair = tokens.getOrNull(i + 1)?.let { pairs[word to it] }
            when {
                word in negators -> { avoid = true; out += ArrayList<Term>() }
                pair != null -> { out.last() += Term("$word ${tokens[i + 1]}", pair, avoid); i++ }
                word !in fillers -> out.last() += Term(word, meanings[word], avoid)
            }
            i++
        }
        out
    }.filter { it.isNotEmpty() }

    /** The meaning of a probable typing slip, e.g. "trousrs". Short words are left alone. */
    fun closest(word: String): Meaning? {
        if (word.length < 4) return null
        val reach = if (word.length >= 8) 2 else 1
        return meanings.entries.filter { it.key.length >= 4 && it.key[0] == word[0] && abs(it.key.length - word.length) <= reach }
            .map { it to edits(word, it.key) }.filter { it.second <= reach }.minByOrNull { it.second }?.first?.value
    }

    /** Single-letter changes needed, counting two swapped neighbours as one. */
    private fun edits(a: String, b: String): Int {
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
        for (i in 1..a.length) for (j in 1..b.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }

    /** Laundry needs [dirty]; everything else is on the garment itself. */
    fun Meaning.fits(g: Garment, dirty: Boolean): Boolean = when (this) {
        is Meaning.Colour -> NamedColour.of(g.colourKey) in any
        is Meaning.Shade -> Colours.lightness(Colours.rgb(g.colourHex)).let { if (dark) it < 42 else it > 68 }
        is Meaning.Kind -> g.categoryId == categoryId
        is Meaning.Place -> g.slot == slot
        is Meaning.Occasion -> tag in g.tags
        is Meaning.Laundry -> this.dirty == dirty
        Meaning.Favourite -> g.favourite
    }
}

/** What an outfit request such as "office, blue shirt, not black" asks for. */
data class OutfitWish(
    val occasion: String? = null,
    /** Each entry must be met by one piece. */
    val wants: List<List<Meaning>> = emptyList(),
    /** No piece may meet any entry. */
    val avoids: List<List<Meaning>> = emptyList(),
    /** Words the app does not know, shown to the owner instead of being dropped silently. */
    val unknown: List<String> = emptyList(),
) {
    val fullOutfits: Boolean
        get() = wants.flatten().any { it is Meaning.Kind && (it.categoryId == Categories.ETHNIC || it.categoryId == Categories.DRESSES) }

    fun allows(c: Combination): Boolean {
        fun met(all: List<Meaning>) = c.garments.any { g -> all.all { with(Wording) { it.fits(g, dirty = false) } } }
        return wants.all(::met) && avoids.none(::met)
    }

    companion object {
        fun from(text: String): OutfitWish {
            var occasion: String? = null
            val wants = ArrayList<List<Meaning>>()
            val avoids = ArrayList<List<Meaning>>()
            val unknown = ArrayList<String>()
            for (clause in Wording.clauses(text)) {
                val known = clause.mapNotNull { term ->
                    (term.meaning ?: Wording.closest(term.word)).also { if (it == null) unknown += term.word }
                }
                val avoid = clause.first().avoid
                if (!avoid) known.filterIsInstance<Meaning.Occasion>().firstOrNull()?.let { if (occasion == null) occasion = it.tag }
                // Laundry has its own switch, and an occasion ranks rather than filters.
                val rest = known.filter { it !is Meaning.Laundry && (avoid || it !is Meaning.Occasion) }
                // Layers and accessories are never part of these combinations, so asking for one cannot be met here.
                val optional = rest.any { it is Meaning.Kind && (it.categoryId == Categories.LAYERS || it.categoryId == Categories.ACCESSORIES) }
                when {
                    rest.isEmpty() -> Unit
                    optional && !avoid -> unknown += clause.filter { it.meaning is Meaning.Kind }.map { it.word }
                    avoid -> avoids += rest
                    else -> wants += rest
                }
            }
            return OutfitWish(occasion, wants, avoids, unknown.distinct())
        }
    }
}
