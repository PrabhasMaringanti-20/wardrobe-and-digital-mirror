package com.offlinewardrobe.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.Polygon
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/** Stands in for the networks: an item is whatever has the tapped colour, and its colour says what it is. */
private class ColourModels(private val kinds: Map<Int, ClothingKind>, private val certainty: Float = 0.994f) : VisionModels {
    var runs = 0
    override fun segment(rgb: FloatArray, seeds: List<Seed>): FloatArray {
        runs++
        fun at(i: Int) = Triple(rgb[i * 3], rgb[i * 3 + 1], rgb[i * 3 + 2])
        val side = VisionModels.SIDE
        val wanted = seeds.map { at((it.y * side).toInt().coerceIn(0, side - 1) * side + (it.x * side).toInt().coerceIn(0, side - 1)) }
        return FloatArray(side * side) { i ->
            val c = at(i)
            if (wanted.any { abs(it.first - c.first) + abs(it.second - c.second) + abs(it.third - c.third) < 0.1f }) 0.98f else 0.02f
        }
    }

    override fun classify(item: Picture): FloatArray {
        val middle = item.pixels[item.height / 2 * item.width + item.width / 2] and 0xFFFFFF
        val kind = kinds.minBy { Colours.distance(Colours.lab(it.key), Colours.lab(middle)) }.value
        return FloatArray(ClothingKind.entries.size) { if (it == kind.ordinal) certainty else (1 - certainty) / (ClothingKind.entries.size - 1) }
    }

    override fun close() = Unit
}

class VisionTest {
    private val maroon = NamedColour.MAROON.rgb
    private val navy = NamedColour.NAVY.rgb
    private val brown = NamedColour.BROWN.rgb
    private val teal = NamedColour.TEAL.rgb
    private val kinds = mapOf(maroon to ClothingKind.TOP, navy to ClothingKind.BOTTOM, brown to ClothingKind.FOOTWEAR, teal to ClothingKind.NOT_CLOTHING)

    private fun photo(vararg blocks: Pair<CropRect, Int>, backdrop: Int = 0xE9E7E1, w: Int = 640, h: Int = 800) = Picture(
        IntArray(w * h) { i ->
            val x = (i % w + 0.5f) / w
            val y = (i / w + 0.5f) / h
            (0xFF shl 24) or (blocks.lastOrNull { (r, _) -> x in r.left..r.right && y in r.top..r.bottom }?.second ?: backdrop)
        }, w, h,
    )

    private val shirt = CropRect(0.08f, 0.08f, 0.45f, 0.5f)
    private val trousers = CropRect(0.55f, 0.08f, 0.9f, 0.6f)
    private val leftShoe = CropRect(0.1f, 0.7f, 0.24f, 0.92f)
    private val rightShoe = CropRect(0.28f, 0.7f, 0.42f, 0.92f)

    private fun assertClose(a: CropRect, b: CropRect) =
        assertTrue("$a vs $b", listOf(a.left - b.left, a.top - b.top, a.right - b.right, a.bottom - b.bottom).all { abs(it) < 0.03f })

    @Test fun `a group photo becomes one named item each, with a pair of shoes kept together`() {
        val models = ColourModels(kinds)
        val found = ItemFinder(models).find(photo(shirt to maroon, trousers to navy, leftShoe to brown, rightShoe to brown))
        assertEquals(listOf(Categories.SHIRTS, Categories.TROUSERS, Categories.FOOTWEAR), found.map { it.guess?.categoryId })
        assertClose(shirt, found[0].crop)
        assertClose(trousers, found[1].crop)
        assertClose(CropRect(0.1f, 0.7f, 0.42f, 0.92f), found[2].crop)
        assertTrue(found.all { it.guess!!.sure && it.seeds.isNotEmpty() && it.crop.isValid })
        assertTrue("${models.runs} runs", models.runs <= 16)
    }

    @Test fun `things that are not clothes are left out`() {
        val found = ItemFinder(ColourModels(kinds)).find(photo(shirt to maroon, trousers to teal))
        assertEquals(listOf(Categories.SHIRTS), found.map { it.guess?.categoryId })
        // When it is less certain, the item stays without a name and the owner decides.
        val doubtful = ItemFinder(ColourModels(kinds, 0.9f)).find(photo(shirt to maroon, trousers to teal))
        assertEquals(listOf(Categories.SHIRTS, null), doubtful.map { it.guess?.categoryId })
    }

    @Test fun `an empty photo gives nothing and leaving stops the work`() {
        assertEquals(emptyList<FoundItem>(), ItemFinder(ColourModels(kinds)).find(photo()))
        val models = ColourModels(kinds)
        assertEquals(emptyList<FoundItem>(), ItemFinder(models).find(photo(shirt to maroon, trousers to navy)) { false })
        assertEquals(0, models.runs)
    }

    @Test fun `a tap finds the item under it`() {
        val p = photo(shirt to maroon, trousers to navy)
        val found = ItemFinder(ColourModels(kinds)).findAt(p, Seed(0.7f, 0.3f))!!
        assertEquals(Categories.TROUSERS, found.guess?.categoryId)
        assertClose(trousers, found.crop)
        assertNull(ItemFinder(ColourModels(kinds)).findAt(p, Seed(0.5f, 0.97f))) // The backdrop is not an item.
    }

    @Test fun `a cutout keeps the item and drops its neighbour and the backdrop`() {
        val p = photo(CropRect(0.1f, 0.1f, 0.5f, 0.9f) to maroon, CropRect(0.6f, 0.1f, 0.9f, 0.9f) to navy)
        val alpha = ItemFinder(ColourModels(kinds)).cutout(p, CropRect(0.05f, 0.05f, 0.75f, 0.95f), listOf(Seed(0.3f, 0.5f)), 140, 180)!!
        fun at(x: Float, y: Float) = alpha[(y * 180).toInt() * 140 + (x * 140).toInt()]
        assertEquals(1f, at(0.35f, 0.5f), 0.01f)
        assertEquals(0f, at(0.9f, 0.5f), 0.01f) // The navy neighbour.
        assertEquals(0f, at(0.02f, 0.02f), 0.01f)
        // A box holding nothing but one colour has no background to remove.
        assertNull(ItemFinder(ColourModels(kinds)).cutout(photo(CropRect.FULL to maroon), CropRect.FULL, emptyList(), 100, 100))
    }

    @Test fun `a hand-drawn box never points at the backdrop`() {
        // An L shape, like a boot: the box's upper right quarter is backdrop.
        val boot = photo(CropRect(0.2f, 0.2f, 0.45f, 0.8f) to brown, CropRect(0.2f, 0.55f, 0.8f, 0.8f) to brown)
        val alpha = ItemFinder(ColourModels(kinds)).cutout(boot, CropRect(0.18f, 0.18f, 0.82f, 0.82f), emptyList(), 100, 100)!!
        assertEquals(0f, alpha[30 * 100 + 70], 0.01f)
        assertEquals(1f, alpha[70 * 100 + 70], 0.01f)
        assertEquals(1f, alpha[30 * 100 + 20], 0.01f)
    }

    // --- the real networks, on drawn clothes

    private val folder = File("../app/src/main/assets/models")
    private fun real() = OnnxModels(File(folder, "segmenter.onnx").readBytes(), File(folder, "clothing.onnx").readBytes(), 2)

    private fun drawn(): Picture {
        val image = BufferedImage(900, 900, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0xE4DFD3); g.fillRect(0, 0, 900, 900)
        fun shape(colour: Int, vararg xy: Int) { g.color = Color(colour); g.fillPolygon(Polygon(xy.filterIndexed { i, _ -> i % 2 == 0 }.toIntArray(), xy.filterIndexed { i, _ -> i % 2 == 1 }.toIntArray(), xy.size / 2)) }
        shape(0x8C2233, 150, 80, 200, 105, 250, 80, 310, 105, 390, 220, 330, 260, 295, 215, 295, 430, 105, 430, 105, 215, 70, 260, 10, 220, 90, 105)
        shape(0x27375F, 560, 80, 780, 80, 810, 480, 700, 480, 672, 190, 640, 480, 530, 480)
        g.dispose()
        return Picture(image.getRGB(0, 0, 900, 900, null, 0, 900), 900, 900)
    }

    // Flat drawings are not photos, so the clothing network may rightly call them "not clothing". Outlines still work.
    @Test fun `the shipped networks outline a drawn shirt and trousers`() = real().use { models ->
        val finder = ItemFinder(models)
        assertClose(CropRect(0.01f, 0.09f, 0.43f, 0.48f), finder.findAt(drawn(), Seed(0.22f, 0.35f))!!.crop)
        val legs = finder.findAt(drawn(), Seed(0.75f, 0.15f))!!
        assertClose(CropRect(0.59f, 0.09f, 0.9f, 0.53f), legs.crop)
        assertEquals(1f, models.classify(drawn()).sum(), 0.01f)
        val alpha = finder.cutout(drawn(), legs.crop, legs.seeds, 200, 300)
        assertNotNull(alpha)
        assertTrue("backdrop between the legs", alpha!![240 * 200 + 100] < 0.2f)
        assertTrue("fabric", alpha[60 * 200 + 100] > 0.8f)
    }

    /** The photo behind "Try a sample photo". If this fails, the first thing a new owner tries would go wrong. */
    @Test fun `the shipped networks name every item in the sample photo`() = real().use { models ->
        val image = ImageIO.read(File("../app/src/main/assets/sample-photo.jpg"))
        val photo = Picture(image.getRGB(0, 0, image.width, image.height, null, 0, image.width), image.width, image.height)
        val found = ItemFinder(models).find(photo)
        assertEquals(listOf(Categories.SHIRTS, Categories.TROUSERS, Categories.FOOTWEAR), found.sortedBy { it.crop.left }.map { it.guess?.categoryId })
    }


    /**
     * Scores the shipped networks on labelled photos. Off unless WARDROBE_EVAL points at a folder made by tools/vision.
     * Prints numbers for docs/verification.md.
     */
    @Test fun `evaluation on labelled photos`() {
        val root = System.getenv("WARDROBE_EVAL")?.let(::File)
        assumeTrue(root?.isDirectory == true)
        real().use { models ->
            val read = { f: File -> ImageIO.read(f).let { Picture(it.getRGB(0, 0, it.width, it.height, null, 0, it.width), it.width, it.height) } }
            val names = listOf("top", "layer", "bottom", "full", "foot", "acc", "other")
            var right = 0; var all = 0; var placeRight = 0; var placeAll = 0; var sure = 0; var sureRight = 0
            fun place(i: Int) = when (i) { 0, 1 -> "upper"; 2 -> "bottom"; 3 -> "full"; 4 -> "feet"; else -> "$i" }
            for (f in File(root, "items").listFiles().orEmpty().sortedBy { it.name }) {
                val truth = names.indexOf(f.name.substringBefore('_'))
                val p = models.classify(read(f))
                val best = p.indices.maxBy { p[it] }
                all++; if (best == truth) right++
                if (p[best] >= 0.75f) { sure++; if (best == truth) sureRight++ }
                if (truth <= 2) { placeAll++; if (place(best) == place(truth)) placeRight++ }
            }
            println("EVAL items=$all exact=${right * 100 / maxOf(1, all)}% upper-or-bottom=$placeAll right=${placeRight * 100 / maxOf(1, placeAll)}% sure=$sure sureRight=${sureRight * 100 / maxOf(1, sure)}%")
            val overlaps = File(root, "outlined").listFiles { x -> x.extension == "jpg" }.orEmpty().sortedBy { it.name }.map { f ->
                outlineOverlap(ItemFinder(models), read(f), read(File(f.path.removeSuffix("jpg") + "png")))
            }.sorted()
            if (overlaps.isNotEmpty()) println(
                "EVAL outlined photos=${overlaps.size} typical=${overlaps[overlaps.size / 2]} average=${overlaps.average()} " +
                    "good=${overlaps.count { it > 0.8f } * 100 / overlaps.size}% poor=${overlaps.count { it < 0.5f } * 100 / overlaps.size}%",
            )
            for (set in listOf("apart", "overlapping")) {
                var truthCount = 0; var foundCount = 0; var hits = 0; var photos = 0; var millis = 0L
                for (f in File(root, set).listFiles { x -> x.extension == "jpg" }.orEmpty().sortedBy { it.name }) {
                    val boxes = File(f.path.removeSuffix("jpg") + "txt").readLines().filter { it.isNotBlank() }.map { l -> l.split(' ').map { it.toFloat() }.let { CropRect(it[0], it[1], it[2], it[3]) } }
                    val picture = read(f)
                    val start = System.nanoTime()
                    val found = ItemFinder(models).find(picture).toMutableList()
                    millis += (System.nanoTime() - start) / 1_000_000
                    photos++; truthCount += boxes.size; foundCount += found.size
                    for (b in boxes) found.maxByOrNull { iou(it.crop, b) }?.takeIf { iou(it.crop, b) > 0.7f }?.let { hits++; found.remove(it) }
                }
                println("EVAL $set photos=$photos items=$truthCount found=${hits * 100 / maxOf(1, truthCount)}% correct=${hits * 100 / maxOf(1, foundCount)}% ms=${millis / maxOf(1, photos)}")
            }
        }
    }

    /** Cuts an item out of a hand-drawn-style box, and compares it with the true outline. 1 is a perfect match. */
    private fun outlineOverlap(finder: ItemFinder, photo: Picture, truth: Picture): Float {
        val w = photo.width
        val on = truth.pixels.indices.filter { truth.pixels[it] and 0xFF > 127 }
        val crop = CropRect(
            on.minOf { it % w } / w.toFloat(), on.minOf { it / w } / photo.height.toFloat(),
            (on.maxOf { it % w } + 1) / w.toFloat(), (on.maxOf { it / w } + 1) / photo.height.toFloat(),
        ).grownBy(0.03f)
        val region = crop.grownBy(0.1f)
        val inside = CropRect(
            (crop.left - region.left) / region.width, (crop.top - region.top) / region.height,
            (crop.right - region.left) / region.width, (crop.bottom - region.top) / region.height,
        )
        val side = 200
        val alpha = finder.cutout(photo.cropped(region), inside, emptyList(), side, side) ?: return 0f
        var both = 0
        var either = 0
        for (i in alpha.indices) {
            val x = ((crop.left + (i % side + 0.5f) / side * crop.width) * w).toInt().coerceIn(0, w - 1)
            val y = ((crop.top + (i / side + 0.5f) / side * crop.height) * photo.height).toInt().coerceIn(0, photo.height - 1)
            val real = truth.pixels[y * w + x] and 0xFF > 127
            if (real && alpha[i] > 0.5f) both++
            if (real || alpha[i] > 0.5f) either++
        }
        return both / maxOf(1, either).toFloat()
    }

    private fun iou(a: CropRect, b: CropRect): Float {
        val w = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0f)
        val h = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0f)
        return w * h / (a.width * a.height + b.width * b.height - w * h)
    }
}
