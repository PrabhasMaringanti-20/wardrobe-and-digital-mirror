package com.offlinewardrobe.core

import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** ARGB pixels with a size. */
class Picture(val pixels: IntArray, val width: Int, val height: Int) {
    init { require(width > 0 && height > 0 && pixels.size == width * height) { "Bad picture size" } }

    /** Averages when shrinking, blends when growing. Ignores transparency. */
    fun scaled(w: Int, h: Int): Picture {
        if (w == width && h == height) return this
        val out = IntArray(w * h)
        val sx = width / w.toFloat()
        val sy = height / h.toFloat()
        for (y in 0 until h) for (x in 0 until w) {
            // Each output pixel covers at least one source pixel's width, centred on where it came from.
            val cx = (x + 0.5f) * sx
            val cy = (y + 0.5f) * sy
            val rx = max(0.5f, sx / 2)
            val ry = max(0.5f, sy / 2)
            var r = 0f; var g = 0f; var b = 0f; var total = 0f
            for (j in max(0, (cy - ry).toInt())..min(height - 1, ceil(cy + ry).toInt() - 1)) {
                val wy = min(cy + ry, j + 1f) - max(cy - ry, j.toFloat())
                if (wy <= 0) continue
                for (i in max(0, (cx - rx).toInt())..min(width - 1, ceil(cx + rx).toInt() - 1)) {
                    val weight = wy * (min(cx + rx, i + 1f) - max(cx - rx, i.toFloat()))
                    if (weight <= 0) continue
                    val p = pixels[j * width + i]
                    r += weight * (p shr 16 and 255); g += weight * (p shr 8 and 255); b += weight * (p and 255)
                    total += weight
                }
            }
            out[y * w + x] = (0xFF shl 24) or ((r / total + 0.5f).toInt() shl 16) or ((g / total + 0.5f).toInt() shl 8) or (b / total + 0.5f).toInt()
        }
        return Picture(out, w, h)
    }

    fun cropped(rect: CropRect): Picture {
        val x = (rect.left * width).toInt().coerceIn(0, width - 1)
        val y = (rect.top * height).toInt().coerceIn(0, height - 1)
        val w = (rect.width * width).toInt().coerceIn(1, width - x)
        val h = (rect.height * height).toInt().coerceIn(1, height - y)
        return Picture(IntArray(w * h) { pixels[(y + it / w) * width + x + it % w] }, w, h)
    }
}

/** A point that is certainly on the item, as fractions of the photo. */
@Serializable
data class Seed(val x: Float, val y: Float)

/** What the clothing model can tell apart. The order matches the model's outputs. */
enum class ClothingKind(val categoryId: String?) {
    TOP(Categories.SHIRTS),
    LAYER(Categories.LAYERS),
    BOTTOM(Categories.TROUSERS),
    FULL(Categories.DRESSES),
    FOOTWEAR(Categories.FOOTWEAR),
    ACCESSORY(Categories.ACCESSORIES),
    NOT_CLOTHING(null),
}

/** The app's guess, always open to correction. [sure] is false when the owner should look twice. */
@Serializable
data class Guess(val categoryId: String, val sure: Boolean)

/** The two neural networks. Everything around them is plain code, so tests can use a stand-in. */
interface VisionModels : AutoCloseable {
    /** How likely each cell of a [SIDE] x [SIDE] photo belongs to the item under [seeds]. [rgb] is 0..1, three values a cell. */
    fun segment(rgb: FloatArray, seeds: List<Seed>): FloatArray

    /** One probability per [ClothingKind] for a photo of a single item. */
    fun classify(item: Picture): FloatArray

    companion object {
        const val SIDE = 512
        const val CLASS_SIDE = 224
    }
}

data class FoundItem(val crop: CropRect, val seeds: List<Seed>, val guess: Guess?)

/** Finds separate pieces of clothing in one photo, and cuts a single piece out of its background. */
class ItemFinder(private val models: VisionModels) {
    private class Piece(var mask: BooleanArray, var quality: Float)
    private class Named(val masks: List<BooleanArray>, val kind: ClothingKind, val chance: Float, val colour: DoubleArray)

    /**
     * Taps wherever something stands out from the backdrop, and keeps answers that look like a separate thing.
     * [keepGoing] is asked before each model run, so leaving the screen stops the work.
     */
    fun find(photo: Picture, keepGoing: () -> Boolean = { true }): List<FoundItem> {
        val small = photo.scaled(SIDE, SIDE)
        val rgb = floats(small)
        val scene = Scene(small.scaled(GRID, GRID))
        val pieces = separate(rgb, scene, keepGoing)
        if (pieces.isEmpty()) return emptyList()
        val named = pieces.map { piece ->
            if (!keepGoing()) return emptyList()
            val chances = classify(photo, box(piece.mask))
            val best = chances.indices.maxBy { chances[it] }
            Named(listOf(piece.mask), ClothingKind.entries[best], chances[best], scene.colourOf(piece.mask))
        }
        val clothes = named.filter { it.kind != ClothingKind.NOT_CLOTHING || it.chance < SURELY_NOT }
        return pairShoes(clothes.ifEmpty { named.take(1) }).map(::found).sortedWith(compareBy({ (it.crop.top * 4).toInt() }, { it.crop.left }))
    }

    /** The item under one tap, or null when nothing clear is there. */
    fun findAt(photo: Picture, at: Seed): FoundItem? {
        val small = photo.scaled(SIDE, SIDE)
        val mask = clean(models.segment(floats(small), listOf(at)), listOf(at)) ?: return null
        val share = mask.count { it } / mask.size.toFloat()
        // What reaches most of the photo's edge is the backdrop, not an item.
        if (share !in MIN_AREA / 2..MAX_AREA || borderShare(mask) > MAX_BORDER) return null
        val chances = classify(photo, box(mask))
        val best = chances.indices.maxBy { chances[it] }
        return found(Named(listOf(mask), ClothingKind.entries[best], chances[best], DoubleArray(3)))
    }

    fun guess(photo: Picture, crop: CropRect): Guess? {
        val chances = classify(photo, crop)
        val best = chances.indices.maxBy { chances[it] }
        return guessOf(ClothingKind.entries[best], chances[best])
    }

    private fun classify(photo: Picture, box: CropRect): FloatArray = models.classify(photo.cropped(box.grownBy(CLASS_MARGIN)))

    private fun found(item: Named): FoundItem {
        val boxes = item.masks.map(::box)
        val whole = CropRect(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
        val seeds = item.masks.flatMap { mask ->
            peaks(shrink(mask), if (item.masks.size > 1) 1 else 3).map { Seed((it.x + 0.5f) / GRID, (it.y + 0.5f) / GRID) }
        }
        return FoundItem(whole.grownBy(0.02f).atLeastMinimum(), seeds, guessOf(item.kind, item.chance))
    }

    private fun guessOf(kind: ClothingKind, chance: Float): Guess? = kind.categoryId?.takeIf { chance >= WORTH_SHOWING }?.let { Guess(it, chance >= SURE) }

    private fun separate(rgb: FloatArray, scene: Scene, keepGoing: () -> Boolean): List<Piece> {
        val pieces = ArrayList<Piece>()
        val known = BooleanArray(GRID * GRID)
        var runs = 0
        for (peak in scene.seeds) {
            if (runs >= MAX_RUNS) break
            if (known[peak.y * GRID + peak.x]) continue
            if (!keepGoing()) return emptyList()
            runs++
            val chance = models.segment(rgb, listOf(Seed((peak.x + 0.5f) / GRID, (peak.y + 0.5f) / GRID)))
            val mask = component(chance, peak.x * CELL + CELL / 2, peak.y * CELL + CELL / 2)
            val firm = firmness(chance)
            val cells = mask?.let(::shrink)
            val contrast = cells?.let(scene::contrast) ?: 0f
            val share = (mask?.count { it } ?: 0) / (SIDE * SIDE).toFloat()
            val good = mask != null && cells != null && cells.any { it } && borderShare(mask) <= MAX_BORDER && share in MIN_AREA..MAX_AREA &&
                firm >= MIN_FIRM && contrast >= MIN_CONTRAST && (!scene.hasBackdrop || scene.standsOut(cells) >= 0.45f)
            if (!good) {
                forCells(peak.x, peak.y, 3) { known[it] = true }
                continue
            }
            for (i in cells!!.indices) if (cells[i]) known[i] = true
            val quality = firm * min(1f, contrast / 20)
            val same = pieces.filter { overlap(it.mask, mask!!) > 0.6f * min(it.mask.count { on -> on }, mask.count { on -> on }) }
            when {
                same.isEmpty() -> pieces += Piece(mask!!, quality)
                // The same thing found twice: keep the larger outline, unless it swallowed several items.
                same.size == 1 && mask!!.count { it } > same[0].mask.count { it } -> { same[0].mask = mask; same[0].quality = quality }
            }
        }
        if (pieces.isEmpty()) for (seeds in listOf(listOf(Seed(0.5f, 0.5f)), FIVE_POINTS)) {
            // One item filling the photo leaves no backdrop to compare with, so just try the middle.
            if (!keepGoing()) return emptyList()
            val chance = models.segment(rgb, seeds)
            val mask = clean(chance, seeds) ?: continue
            if (mask.count { it } / mask.size.toFloat() in 0.03f..0.9f) { pieces += Piece(mask, 0f); break }
        }
        return pieces
    }

    /** Left and right shoes lie apart but are one item. */
    private fun pairShoes(items: List<Named>): List<Named> {
        val left = items.toMutableList()
        val out = ArrayList<Named>()
        while (left.isNotEmpty()) {
            val a = left.removeAt(0)
            val b = if (a.kind != ClothingKind.FOOTWEAR) null else left.filter { it.kind == ClothingKind.FOOTWEAR && isPair(a, it) }
                .minByOrNull { gap(box(a.masks[0]), box(it.masks[0])) }
            out += if (b == null) a else { left.remove(b); Named(a.masks + b.masks, a.kind, max(a.chance, b.chance), a.colour) }
        }
        return out
    }

    private fun isPair(a: Named, b: Named): Boolean {
        val sizes = a.masks[0].count { it } / b.masks[0].count { it }.toFloat()
        val boxA = box(a.masks[0])
        val boxB = box(b.masks[0])
        return Colours.distance(a.colour, b.colour) < 9 && sizes in 0.7f..1.45f &&
            gap(boxA, boxB) < 0.3f * min(max(boxA.width, boxA.height), max(boxB.width, boxB.height))
    }

    /**
     * How solid each pixel of the crop is, 0 (background) to 1 (item), or null when no clear item was found.
     * [region] is the photo around the crop, and [crop] says where the crop sits inside it.
     */
    fun cutout(region: Picture, crop: CropRect, seeds: List<Seed>, width: Int, height: Int): FloatArray? {
        val inside = seeds.filter { it.x in crop.left..crop.right && it.y in crop.top..crop.bottom }
        val small = region.scaled(SIDE, SIDE)
        val rgb = floats(small)
        var best: FloatArray? = null
        var bestFit = 0f
        for (points in if (inside.isEmpty()) guesses(small, crop) else listOf(inside) + guesses(small, crop)) {
            val chance = models.segment(rgb, points)
            val mask = clean(chance, points) ?: continue
            // Soft edges, but only next to the item itself.
            val near = grow(mask, 3)
            val alpha = FloatArray(width * height)
            var solid = 0
            for (y in 0 until height) for (x in 0 until width) {
                val px = (crop.left + (x + 0.5f) / width * crop.width) * SIDE - 0.5f
                val py = (crop.top + (y + 0.5f) / height * crop.height) * SIDE - 0.5f
                val t = ((sample(chance, near, px, py) - 0.35f) / 0.3f).coerceIn(0f, 1f)
                val a = t * t * (3 - 2 * t)
                alpha[y * width + x] = a
                if (a > 0.5f) solid++
            }
            if (solid / alpha.size.toFloat() !in 0.04f..0.985f) continue
            if (points === inside) return alpha // Known points on the item beat any guess, and leave neighbours out.
            // The box was drawn around the item, so an outline that leaves much of it empty has probably missed a part.
            val fit = filled(alpha, width, height)
            if (fit > bestFit) { best = alpha; bestFit = fit }
            if (fit >= GOOD_FIT) break
        }
        return best
    }

    /** Share of the crop's width times height that the item reaches across. */
    private fun filled(alpha: FloatArray, width: Int, height: Int): Float {
        val on = alpha.indices.filter { alpha[it] > 0.5f }
        if (on.isEmpty()) return 0f
        val across = on.maxOf { it % width } - on.minOf { it % width } + 1
        val down = on.last() / width - on.first() / width + 1
        return across.toFloat() * down / (width * height)
    }

    /** Where to point inside a box drawn by hand, best first. A point on the backdrop would keep a patch of it. */
    private fun guesses(small: Picture, crop: CropRect): List<List<Seed>> {
        val scene = Scene(small.scaled(GRID, GRID))
        val spread = FIVE_POINTS.map { Seed(crop.left + it.x * crop.width, crop.top + it.y * crop.height) }
        if (!scene.hasBackdrop) return listOf(spread, spread.take(1))
        val widest = scene.seeds.map { Seed((it.x + 0.5f) / GRID, (it.y + 0.5f) / GRID) }
            .filter { it.x in crop.left..crop.right && it.y in crop.top..crop.bottom }
        return listOf(spread.filter(scene::standsOut), widest.take(1), spread.take(1), spread).filter { it.isNotEmpty() }
    }

    private fun sample(chance: FloatArray, near: BooleanArray, x: Float, y: Float): Float {
        fun at(i: Int, j: Int): Float { val k = j.coerceIn(0, SIDE - 1) * SIDE + i.coerceIn(0, SIDE - 1); return if (near[k]) chance[k] else 0f }
        val x0 = kotlin.math.floor(x).toInt()
        val y0 = kotlin.math.floor(y).toInt()
        val fx = x - x0
        val fy = y - y0
        return (at(x0, y0) * (1 - fx) + at(x0 + 1, y0) * fx) * (1 - fy) + (at(x0, y0 + 1) * (1 - fx) + at(x0 + 1, y0 + 1) * fx) * fy
    }

    /** The item's outline without specks, or null when the model was unsure. */
    private fun clean(chance: FloatArray, seeds: List<Seed>): BooleanArray? {
        if (firmness(chance) < MIN_FIRM) return null
        val (labels, sizes) = label(chance)
        if (sizes.size < 2) return null
        val wanted = seeds.mapTo(HashSet()) { s -> labels[(s.y * SIDE).toInt().coerceIn(0, SIDE - 1) * SIDE + (s.x * SIDE).toInt().coerceIn(0, SIDE - 1)] } - 0
        val largest = (1 until sizes.size).maxBy { sizes[it] }
        val base = wanted.maxOfOrNull { sizes[it] } ?: sizes[largest]
        val keep = BooleanArray(sizes.size) { it != 0 && (it in wanted || sizes[it] > 0.15f * base) }
        return BooleanArray(labels.size) { keep[labels[it]] }
    }

    companion object {
        private const val SIDE = VisionModels.SIDE
        internal const val GRID = 128
        private const val CELL = SIDE / GRID
        private const val MAX_RUNS = 16
        private const val MIN_AREA = 0.012f
        private const val MAX_AREA = 0.85f
        private const val MAX_BORDER = 0.45f
        private const val MIN_FIRM = 0.55f
        private const val MIN_CONTRAST = 8f
        private const val CLASS_MARGIN = 0.04f
        private const val SURELY_NOT = 0.99f
        private const val WORTH_SHOWING = 0.4f
        private const val SURE = 0.75f
        private const val GOOD_FIT = 0.75f
        private val FIVE_POINTS = listOf(Seed(0.5f, 0.5f), Seed(0.35f, 0.35f), Seed(0.65f, 0.35f), Seed(0.35f, 0.65f), Seed(0.65f, 0.65f))

        internal class Peak(val x: Int, val y: Int, val r: Float)

        private fun floats(p: Picture) = FloatArray(p.pixels.size * 3) { (p.pixels[it / 3] shr (16 - 8 * (it % 3)) and 255) / 255f }

        /** Close to 1 when the model is decided, lower when much of the photo is a "maybe". */
        private fun firmness(chance: FloatArray): Float = chance.count { it > 0.75f } / max(1, chance.count { it > 0.25f }).toFloat()

        private fun overlap(a: BooleanArray, b: BooleanArray): Int = a.indices.count { a[it] && b[it] }

        private fun borderShare(m: BooleanArray): Float {
            var n = 0
            for (i in 0 until SIDE) {
                if (m[i]) n++
                if (m[(SIDE - 1) * SIDE + i]) n++
                if (m[i * SIDE]) n++
                if (m[i * SIDE + SIDE - 1]) n++
            }
            return n / (4f * SIDE)
        }

        /** Numbers each connected patch from 1. Returns the numbers and the size of each patch. */
        private fun label(chance: FloatArray): Pair<IntArray, IntArray> {
            val labels = IntArray(chance.size)
            val queue = IntArray(chance.size)
            val sizes = arrayListOf(0)
            for (start in chance.indices) {
                if (chance[start] <= 0.5f || labels[start] != 0) continue
                val id = sizes.size
                var head = 0
                var tail = 0
                fun visit(i: Int) { if (chance[i] > 0.5f && labels[i] == 0) { labels[i] = id; queue[tail++] = i } }
                visit(start)
                while (head < tail) {
                    val i = queue[head++]
                    val x = i % SIDE
                    if (x > 0) visit(i - 1)
                    if (x < SIDE - 1) visit(i + 1)
                    if (i >= SIDE) visit(i - SIDE)
                    if (i < chance.size - SIDE) visit(i + SIDE)
                }
                sizes += tail
            }
            return labels to sizes.toIntArray()
        }

        /** The patch under the point, or the largest one. */
        private fun component(chance: FloatArray, x: Int, y: Int): BooleanArray? {
            val (labels, sizes) = label(chance)
            if (sizes.size < 2) return null
            val id = labels[y * SIDE + x].takeIf { it != 0 } ?: (1 until sizes.size).maxBy { sizes[it] }
            return BooleanArray(labels.size) { labels[it] == id }
        }

        private fun shrink(m: BooleanArray) = BooleanArray(GRID * GRID) { c ->
            var n = 0
            for (j in 0 until CELL) for (i in 0 until CELL) if (m[(c / GRID * CELL + j) * SIDE + c % GRID * CELL + i]) n++
            n * 2 > CELL * CELL
        }

        private fun grow(m: BooleanArray, by: Int): BooleanArray {
            var from = m
            repeat(by) {
                val now = from
                from = BooleanArray(m.size) { i ->
                    val x = i % SIDE
                    now[i] || (x > 0 && now[i - 1]) || (x < SIDE - 1 && now[i + 1]) || (i >= SIDE && now[i - SIDE]) || (i < m.size - SIDE && now[i + SIDE])
                }
            }
            return from
        }

        private fun box(m: BooleanArray): CropRect {
            var l = SIDE; var t = SIDE; var r = 0; var b = 0
            for (i in m.indices) if (m[i]) { val x = i % SIDE; val y = i / SIDE; l = min(l, x); r = max(r, x); t = min(t, y); b = max(b, y) }
            return CropRect(l / SIDE.toFloat(), t / SIDE.toFloat(), (r + 1) / SIDE.toFloat(), (b + 1) / SIDE.toFloat())
        }

        private fun gap(a: CropRect, b: CropRect): Float =
            hypot(max(0f, max(a.left, b.left) - min(a.right, b.right)), max(0f, max(a.top, b.top) - min(a.bottom, b.bottom)))

        internal fun forCells(x: Int, y: Int, reach: Int, use: (Int) -> Unit) {
            for (j in max(0, y - reach)..min(GRID - 1, y + reach)) for (i in max(0, x - reach)..min(GRID - 1, x + reach)) use(j * GRID + i)
        }

        /** Middles of the widest parts, widest first. */
        internal fun peaks(on: BooleanArray, limit: Int): List<Peak> {
            // Distance to the nearest "off" cell, in thirds of a cell. The photo's edge counts as off.
            val d = IntArray(on.size) { if (on[it]) Int.MAX_VALUE / 2 else 0 }
            fun at(x: Int, y: Int) = if (x < 0 || y < 0 || x >= GRID || y >= GRID) 0 else d[y * GRID + x]
            for (y in 0 until GRID) for (x in 0 until GRID) {
                val i = y * GRID + x
                if (d[i] > 0) d[i] = minOf(d[i], minOf(at(x - 1, y) + 3, at(x, y - 1) + 3), minOf(at(x - 1, y - 1) + 4, at(x + 1, y - 1) + 4))
            }
            for (y in GRID - 1 downTo 0) for (x in GRID - 1 downTo 0) {
                val i = y * GRID + x
                if (d[i] > 0) d[i] = minOf(d[i], minOf(at(x + 1, y) + 3, at(x, y + 1) + 3), minOf(at(x + 1, y + 1) + 4, at(x - 1, y + 1) + 4))
            }
            val out = ArrayList<Peak>()
            while (out.size < limit) {
                val i = d.indices.maxBy { d[it] }
                val r = d[i] / 3f
                if (r < if (out.isEmpty()) 1f else 3f) break
                val peak = Peak(i % GRID, i / GRID, r)
                out += peak
                val reach = max(6f, r)
                for (c in d.indices) if (hypot((c % GRID - peak.x).toFloat(), (c / GRID - peak.y).toFloat()) <= reach) d[c] = 0
            }
            return out
        }
    }

    /** A small copy of the photo, and which parts differ from the colours along its edge. */
    private class Scene(small: Picture) {
        private val lab = Array(small.pixels.size) { Colours.lab(small.pixels[it] and 0xFFFFFF) }
        private val foreground: BooleanArray
        val hasBackdrop: Boolean
        val seeds: List<Peak>

        init {
            val marked = differs()
            // Majority of a 5 x 5 block, to drop specks.
            val smooth = BooleanArray(marked.size) { c ->
                var on = 0
                var all = 0
                forCells(c % GRID, c / GRID, 2) { all++; if (marked[it]) on++ }
                on * 2 > all
            }
            foreground = smooth
            hasBackdrop = smooth.count { it } / smooth.size.toFloat() in 0.03f..0.9f
            seeds = peaks(if (hasBackdrop) smooth else BooleanArray(smooth.size) { true }, 40).sortedByDescending { min(it.r, GRID / 8f) }
        }

        /** Groups the edge colours into three and marks cells that match none of them. */
        private fun differs(): BooleanArray {
            val rim = 4
            val ring = lab.indices.filter { val x = it % GRID; val y = it / GRID; x < rim || y < rim || x >= GRID - rim || y >= GRID - rim }
            fun side(i: Int): Int { val x = i % GRID; val y = i / GRID; return if (y < rim) 0 else if (y >= GRID - rim) 1 else if (x < rim) 2 else 3 }
            val byLight = ring.sortedBy { lab[it][0] }
            val centres = Array(3) { lab[byLight[(2 * it + 1) * ring.size / 6]].copyOf() }
            val group = IntArray(ring.size)
            repeat(8) {
                for ((n, i) in ring.withIndex()) group[n] = (0..2).minBy { Colours.distance(lab[i], centres[it]) }
                for (g in 0..2) {
                    val mine = ring.indices.filter { group[it] == g }
                    if (mine.isNotEmpty()) for (k in 0..2) centres[g][k] = mine.sumOf { lab[ring[it]][k] } / mine.size
                }
            }
            val far = DoubleArray(lab.size) { 1e9 }
            val perSide = IntArray(4).also { all -> ring.forEach { all[side(it)]++ } }
            for (g in 0..2) {
                val mine = ring.indices.filter { group[it] == g }
                val sides = IntArray(4).also { all -> mine.forEach { all[side(ring[it])]++ } }
                // A backdrop shows on most sides. Clothes that run off the photo usually show on one or two.
                if (mine.size < 0.12 * ring.size || (0..3).count { sides[it] > 0.12 * perSide[it] } < 3) continue
                val spread = sqrt(mine.sumOf { val d = Colours.distance(lab[ring[it]], centres[g]); d * d } / mine.size)
                for (i in lab.indices) far[i] = min(far[i], Colours.distance(lab[i], centres[g]) / max(9.0, 2.2 * spread))
            }
            return BooleanArray(lab.size) { far[it] > 1 }
        }

        fun standsOut(at: Seed): Boolean =
            foreground[(at.y * GRID).toInt().coerceIn(0, GRID - 1) * GRID + (at.x * GRID).toInt().coerceIn(0, GRID - 1)]

        fun standsOut(cells: BooleanArray): Float = cells.indices.count { cells[it] && foreground[it] } / max(1, cells.count { it }).toFloat()

        fun colourOf(mask: BooleanArray): DoubleArray {
            val cells = shrink(mask).let { m -> m.indices.filter { m[it] } }
            return DoubleArray(3) { k -> if (cells.isEmpty()) 0.0 else cells.sumOf { lab[it][k] } / cells.size }
        }

        /** How different the piece's rim is from what lies just outside it. Low means there is no real edge. */
        fun contrast(cells: BooleanArray): Float {
            fun step(m: BooleanArray, outward: Boolean) = BooleanArray(m.size) { i ->
                val x = i % GRID
                val around = booleanArrayOf(
                    if (x > 0) m[i - 1] else false, if (x < GRID - 1) m[i + 1] else false,
                    if (i >= GRID) m[i - GRID] else false, if (i < m.size - GRID) m[i + GRID] else false,
                )
                if (outward) m[i] || around.any { it } else m[i] && around.all { it }
            }
            var inner = cells
            repeat(3) { inner = step(inner, false) }
            val one = step(cells, true)
            var four = one
            repeat(3) { four = step(four, true) }
            val gaps = ArrayList<Double>()
            for (i in cells.indices) {
                if (!cells[i] || inner[i]) continue
                val mean = DoubleArray(3)
                var n = 0
                forCells(i % GRID, i / GRID, 4) { if (four[it] && !one[it]) { n++; for (k in 0..2) mean[k] += lab[it][k] } }
                if (n < 2) continue
                for (k in 0..2) mean[k] /= n.toDouble()
                gaps += Colours.distance(lab[i], mean)
            }
            return if (gaps.isEmpty()) 0f else gaps.sorted()[gaps.size / 2].toFloat()
        }
    }
}

/** Grows every side by a share of the rectangle's own size, stopping at the photo's edges. */
fun CropRect.grownBy(share: Float) = CropRect(
    (left - share * width).coerceAtLeast(0f), (top - share * height).coerceAtLeast(0f),
    (right + share * width).coerceAtMost(1f), (bottom + share * height).coerceAtMost(1f),
)

private fun CropRect.atLeastMinimum(): CropRect {
    fun stretch(a: Float, b: Float): Pair<Float, Float> {
        val missing = CropRect.MIN_SIZE - (b - a)
        if (missing <= 0) return a to b
        val from = (a - missing / 2).coerceIn(0f, 1f - CropRect.MIN_SIZE)
        return from to from + CropRect.MIN_SIZE
    }
    val (l, r) = stretch(left, right)
    val (t, b) = stretch(top, bottom)
    return CropRect(l, t, r, b)
}
