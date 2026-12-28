package com.offlinewardrobe.core

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt

/** The small set of colour words the app uses. Cameras and lighting shift colour, so these are approximate. */
enum class NamedColour(val key: String, val label: String, val rgb: Int, val neutral: Boolean = false) {
    BLACK("black", "Black", 0x17181A, true),
    CHARCOAL("charcoal", "Charcoal", 0x44474C, true),
    GREY("grey", "Grey", 0x8C9096, true),
    LIGHT_GREY("light_grey", "Light grey", 0xC6C9CD, true),
    WHITE("white", "White", 0xF6F6F4, true),
    CREAM("cream", "Cream", 0xEFE3C8, true),
    BEIGE("beige", "Beige", 0xCDB591, true),
    TAN("tan", "Tan", 0xB07C46, true),
    BROWN("brown", "Brown", 0x65432B, true),
    NAVY("navy", "Navy", 0x1F2B4D, true),
    MAROON("maroon", "Maroon", 0x6B1B2B),
    RED("red", "Red", 0xC62B2F),
    CORAL("coral", "Coral", 0xEE7B62),
    PINK("pink", "Pink", 0xE9A6BC),
    MAGENTA("magenta", "Magenta", 0xB82A78),
    ORANGE("orange", "Orange", 0xE8782A),
    MUSTARD("mustard", "Mustard", 0xCC9A23),
    YELLOW("yellow", "Yellow", 0xF3D648),
    OLIVE("olive", "Olive", 0x6C6B35),
    GREEN("green", "Green", 0x2F7D46),
    MINT("mint", "Mint", 0xA9D8BE),
    TEAL("teal", "Teal", 0x1C7C80),
    SKY("sky", "Sky blue", 0x94C1E8),
    BLUE("blue", "Blue", 0x2C62B8),
    DENIM("denim", "Denim blue", 0x4C6684, true),
    PURPLE("purple", "Purple", 0x643B8E),
    LAVENDER("lavender", "Lavender", 0xB9A7DA),
    ;

    val hex: String get() = Colours.hex(rgb)

    companion object {
        fun of(key: String): NamedColour? = entries.firstOrNull { it.key == key }
    }
}

object Colours {
    private val hexPattern = Regex("#[0-9A-Fa-f]{6}")

    fun hex(rgb: Int): String = "#%06X".format(java.util.Locale.ROOT, rgb and 0xFFFFFF)

    fun isHex(value: String): Boolean = hexPattern.matches(value)

    fun rgb(hex: String): Int = hex.removePrefix("#").toInt(16)

    fun nearest(rgb: Int): NamedColour {
        val lab = lab(rgb)
        return NamedColour.entries.minBy { distance(lab, palette.getValue(it)) }
    }

    /** What the owner sees: estimates always say so. */
    fun label(key: String, confirmed: Boolean): String {
        val name = NamedColour.of(key)?.label ?: "Unknown colour"
        return if (confirmed) name else "Approx. ${name.lowercase()}"
    }

    /** Perceived lightness, 0 (black) to 100 (white). */
    fun lightness(rgb: Int): Double = lab(rgb)[0]

    /** Hue in degrees, or null for greys that have no meaningful hue. */
    fun hue(rgb: Int): Double? {
        val r = (rgb shr 16 and 255) / 255.0
        val g = (rgb shr 8 and 255) / 255.0
        val b = (rgb and 255) / 255.0
        val max = maxOf(r, g, b)
        val delta = max - minOf(r, g, b)
        if (delta < 0.06) return null
        val h = when (max) {
            r -> ((g - b) / delta) % 6
            g -> (b - r) / delta + 2
            else -> (r - g) / delta + 4
        } * 60
        return (h + 360) % 360
    }

    fun hueGap(a: Double, b: Double): Double = abs(a - b).let { minOf(it, 360 - it) }

    /**
     * Estimates a garment's main colour from ARGB pixels. Looks at the middle of the crop,
     * skips transparent pixels, groups by colour word and averages the largest group.
     */
    fun estimate(pixels: IntArray, width: Int, height: Int): Pair<NamedColour, Int> {
        require(width > 0 && height > 0 && pixels.size >= width * height) { "Bad image size" }
        class Tally(var n: Int = 0, var r: Long = 0, var g: Long = 0, var b: Long = 0)

        val names = HashMap<Int, NamedColour>()
        val tallies = HashMap<NamedColour, Tally>()
        val stepX = maxOf(1, width / 96)
        val stepY = maxOf(1, height / 96)
        for (y in height / 6 until maxOf(height / 6 + 1, height - height / 6) step stepY) {
            for (x in width / 6 until maxOf(width / 6 + 1, width - width / 6) step stepX) {
                val p = pixels[y * width + x]
                if (p ushr 24 < 128) continue
                val bin = p and 0xF0F0F0
                val name = names.getOrPut(bin) { nearest(bin or 0x080808) }
                tallies.getOrPut(name) { Tally() }.run {
                    n++; r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255
                }
            }
        }
        val (name, t) = tallies.maxByOrNull { it.value.n } ?: return NamedColour.GREY to NamedColour.GREY.rgb
        val rgb = ((t.r / t.n).toInt() shl 16) or ((t.g / t.n).toInt() shl 8) or (t.b / t.n).toInt()
        return name to rgb
    }

    internal fun distance(a: DoubleArray, b: DoubleArray): Double =
        sqrt((a[0] - b[0]).pow(2) + (a[1] - b[1]).pow(2) + (a[2] - b[2]).pow(2))

    /** sRGB to CIE L*a*b* (D65). */
    internal fun lab(rgb: Int): DoubleArray {
        fun linear(c: Int): Double {
            val v = c / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116
        val r = linear(rgb shr 16 and 255)
        val g = linear(rgb shr 8 and 255)
        val b = linear(rgb and 255)
        val x = f((0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047)
        val y = f(0.2126 * r + 0.7152 * g + 0.0722 * b)
        val z = f((0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883)
        return doubleArrayOf(116 * y - 16, 500 * (x - y), 200 * (y - z))
    }

    private val palette by lazy { NamedColour.entries.associateWith { lab(it.rgb) } }
}

/** Hides a plain backdrop so the garment sits on the body outline. Works on the crop, never on the original. */
object Cutout {
    private const val SEED_TOLERANCE = 16.0
    private const val MIN_REMOVED = 0.03
    private const val MAX_REMOVED = 0.95

    /**
     * Clears backdrop pixels connected to the border. Returns null, leaving the crop as it was,
     * when the border is too busy or the result would remove almost nothing or almost everything.
     */
    fun hidePlainBackground(pixels: IntArray, width: Int, height: Int): IntArray? {
        if (width < 8 || height < 8) return null
        val border = ArrayList<Int>(2 * (width + height))
        for (x in 0 until width) { border += x; border += (height - 1) * width + x }
        for (y in 1 until height - 1) { border += y * width; border += y * width + width - 1 }

        fun channelMedian(shift: Int) = border.map { pixels[it] shr shift and 255 }.sorted()[border.size / 2]
        val backdrop = Colours.lab((channelMedian(16) shl 16) or (channelMedian(8) shl 8) or channelMedian(0))
        val cache = HashMap<Int, Boolean>()
        fun isBackdrop(i: Int) = cache.getOrPut(pixels[i] and 0xFCFCFC) {
            Colours.distance(Colours.lab(pixels[i] and 0xFFFFFF), backdrop) <= SEED_TOLERANCE
        }
        if (border.count(::isBackdrop) < border.size * 0.6) return null

        val cleared = BooleanArray(width * height)
        val queue = IntArray(width * height)
        var head = 0
        var tail = 0
        fun visit(i: Int) {
            if (!cleared[i] && isBackdrop(i)) { cleared[i] = true; queue[tail++] = i }
        }
        border.forEach(::visit)
        while (head < tail) {
            val i = queue[head++]
            val x = i % width
            if (x > 0) visit(i - 1)
            if (x < width - 1) visit(i + 1)
            if (i >= width) visit(i - width)
            if (i < width * (height - 1)) visit(i + width)
        }
        if (tail.toDouble() / cleared.size !in MIN_REMOVED..MAX_REMOVED) return null
        return IntArray(width * height) { if (cleared[it]) 0 else pixels[it] or (0xFF shl 24) }
    }
}
