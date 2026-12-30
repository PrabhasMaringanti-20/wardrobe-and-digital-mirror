package com.offlinewardrobe.demo

import com.offlinewardrobe.core.NamedColour
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.geom.Area
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.util.Random
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * One made-up photo of a striped tee, jeans and a pair of boots laid apart, for trying the automatic photo tools without
 * photographing anything. Folds, soft edges and shadows make it look enough like cloth for the networks to name it.
 */
object SamplePhoto {
    const val WIDTH = 1700
    const val HEIGHT = 1100

    fun draw(): BufferedImage {
        val random = Random(3)
        val photo = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB)
        backdrop(photo, random)
        lay(photo, random, folds = 0.01f) { g -> Draw.garment(g, Art.STRIPED_TEE, Color(NamedColour.GREEN.rgb), 10, 180, 660, 760) }
        lay(photo, random, grain = 0.06f, stitches = { g -> at(g, 600, 200) { lines(g, JEANS_LINES) } }) { g ->
            at(g, 600, 200) { g.color = Color(62, 88, 132); g.fill(rounded(JEANS)) }
        }
        for ((x, y) in listOf(1190 to 260, 1210 to 555)) {
            lay(photo, random, stitches = { g -> at(g, x, y) { lines(g, BOOT_LINES) } }) { g ->
                at(g, x, y) {
                    g.color = Color(120, 72, 44); g.fill(smooth(BOOT))
                    g.color = Color(236, 232, 222); g.fill(RoundRectangle2D.Double(44.0, 272.0, 392.0, 34.0, 6.0, 6.0))
                }
            }
        }
        return photo
    }

    private fun backdrop(photo: BufferedImage, random: Random) {
        val broad = noise(random, 36, 240)
        val fine = noise(random, 4, 73)
        for (y in 0 until HEIGHT) for (x in 0 until WIDTH) {
            val v = 5 * broad[y * WIDTH + x] + 3 * fine[y * WIDTH + x]
            photo.setRGB(x, y, rgb(172 + v, 148 + v, 120 + v))
        }
    }

    /** Draws a flat piece, then adds folds, darker edges, stitched seams and a shadow on the surface below. */
    private fun lay(
        photo: BufferedImage, random: Random, folds: Float = 0.055f, grain: Float = 0f, stitches: (Graphics2D) -> Unit = {}, piece: (Graphics2D) -> Unit,
    ) {
        val flat = layer(piece)
        val alpha = opacity(flat)
        val seams = opacity(layer(stitches))
        val inward = edgeDistance(alpha)
        val shadow = blur(alpha, 10, 10)
        val long = noise(random, 11, 46)
        val creases = noise(random, 36, 15)
        for (y in 0 until HEIGHT) for (x in 0 until WIDTH) {
            val i = y * WIDTH + x
            val speck = grain * random.nextGaussian().toFloat()
            val under = if (y >= 9 && x >= 7) shadow[(y - 9) * WIDTH + x - 7] else 0f
            if (alpha[i] == 0f && under < 0.01f) continue
            val shine = if (y >= 2 && x >= 1) seams[(y - 2) * WIDTH + x - 1] else 0f
            val light = ((1 - 0.38f * exp(-inward[i] / 7)) * (1 + folds * (long[i] + 0.55f * creases[i])) + speck) *
                (1 - 0.55f * seams[i]) * (1 + 0.18f * shine)
            val below = photo.getRGB(x, y)
            val above = flat.getRGB(x, y)
            fun mix(shift: Int): Float {
                val surface = (below shr shift and 255) * (1 - 0.42f * under)
                return surface * (1 - alpha[i]) + (above shr shift and 255) * light * alpha[i]
            }
            photo.setRGB(x, y, rgb(mix(16), mix(8), mix(0)))
        }
    }

    private fun layer(draw: (Graphics2D) -> Unit) = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB).apply {
        createGraphics().apply { Draw.quality(this); draw(this); dispose() }
    }

    private fun opacity(image: BufferedImage) = FloatArray(WIDTH * HEIGHT) { (image.getRGB(it % WIDTH, it / WIDTH) ushr 24) / 255f }

    /** About how many pixels each point is from the outside of the piece. */
    private fun edgeDistance(alpha: FloatArray): FloatArray {
        val d = FloatArray(alpha.size) { if (alpha[it] > 0.5f) 1e6f else 0f }
        fun relax(i: Int, x: Int, y: Int, dir: Int) {
            for ((dx, dy, cost) in listOf(Triple(-1, 0, 1f), Triple(0, -1, 1f), Triple(-1, -1, 1.414f), Triple(1, -1, 1.414f))) {
                val nx = x + dx * dir
                val ny = y + dy * dir
                if (nx in 0 until WIDTH && ny in 0 until HEIGHT) d[i] = minOf(d[i], d[ny * WIDTH + nx] + cost)
            }
        }
        for (i in d.indices) if (d[i] > 0) relax(i, i % WIDTH, i / WIDTH, 1)
        for (i in d.indices.reversed()) if (d[i] > 0) relax(i, i % WIDTH, i / WIDTH, -1)
        return d
    }

    /** Smooth random waves, about [rx] by [ry] pixels, with an even spread around 0. */
    private fun noise(random: Random, rx: Int, ry: Int): FloatArray {
        val out = blur(FloatArray(WIDTH * HEIGHT) { random.nextGaussian().toFloat() }, rx, ry)
        val spread = sqrt(out.sumOf { (it * it).toDouble() } / out.size).toFloat()
        return FloatArray(out.size) { out[it] / spread }
    }

    /** Averages over a box twice, wrapping at the edges. Running sums make every size equally quick. */
    private fun blur(source: FloatArray, rx: Int, ry: Int): FloatArray {
        var from = source
        repeat(2) {
            val across = FloatArray(source.size)
            for (y in 0 until HEIGHT) line(from, across, y * WIDTH, 1, WIDTH, rx)
            from = FloatArray(source.size)
            for (x in 0 until WIDTH) line(across, from, x, WIDTH, HEIGHT, ry)
        }
        return from
    }

    private fun line(from: FloatArray, to: FloatArray, start: Int, step: Int, count: Int, r: Int) {
        var sum = 0.0
        for (k in -r..r) sum += from[start + Math.floorMod(k, count) * step]
        for (i in 0 until count) {
            to[start + i * step] = (sum / (2 * r + 1)).toFloat()
            sum += from[start + (i + r + 1) % count * step] - from[start + Math.floorMod(i - r, count) * step]
        }
    }

    private fun rgb(r: Float, g: Float, b: Float): Int =
        (r.toInt().coerceIn(0, 255) shl 16) or (g.toInt().coerceIn(0, 255) shl 8) or b.toInt().coerceIn(0, 255)

    /** Straight edges with softened corners. */
    private fun rounded(xy: IntArray) = Area(polygon(xy)).apply {
        add(Area(BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND).createStrokedShape(polygon(xy))))
    }

    private fun polygon(xy: IntArray) = Path2D.Double().apply {
        moveTo(xy[0].toDouble(), xy[1].toDouble())
        for (i in 2 until xy.size step 2) lineTo(xy[i].toDouble(), xy[i + 1].toDouble())
        closePath()
    }

    /** A closed curve through every point. */
    private fun smooth(xy: IntArray) = Path2D.Double().apply {
        val n = xy.size / 2
        fun x(i: Int) = xy[Math.floorMod(i, n) * 2].toDouble()
        fun y(i: Int) = xy[Math.floorMod(i, n) * 2 + 1].toDouble()
        moveTo(x(0), y(0))
        for (i in 0 until n) curveTo(
            x(i) + (x(i + 1) - x(i - 1)) / 6, y(i) + (y(i + 1) - y(i - 1)) / 6,
            x(i + 1) - (x(i + 2) - x(i)) / 6, y(i + 1) - (y(i + 2) - y(i)) / 6, x(i + 1), y(i + 1),
        )
        closePath()
    }

    private fun lines(g: Graphics2D, paths: List<IntArray>) {
        g.color = Color.BLACK
        g.stroke = BasicStroke(1.35f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        for (p in paths) for (i in 0 until p.size - 2 step 2) g.drawLine(p[i], p[i + 1], p[i + 2], p[i + 3])
    }

    private fun at(g: Graphics2D, x: Int, y: Int, draw: () -> Unit) {
        val saved = g.transform
        g.translate(x, y)
        draw()
        g.transform = saved
    }

    private val JEANS = intArrayOf(
        170, 30, 430, 30, 442, 130, 455, 330, 462, 672, 335, 676, 312, 350, 300, 215, 288, 350, 262, 676, 138, 672, 146, 330, 158, 130,
    )
    private val JEANS_LINES = listOf(
        intArrayOf(166, 62, 434, 62), intArrayOf(300, 62, 300, 205), intArrayOf(318, 62, 318, 160, 302, 195),
        intArrayOf(185, 62, 178, 110, 160, 135), intArrayOf(415, 62, 422, 110, 440, 135),
        intArrayOf(140, 650, 262, 654), intArrayOf(336, 654, 460, 650),
        intArrayOf(205, 32, 205, 62), intArrayOf(395, 32, 395, 62), intArrayOf(250, 32, 250, 62), intArrayOf(350, 32, 350, 62),
    )
    private val BOOT = intArrayOf(60, 70, 120, 60, 165, 95, 215, 150, 300, 185, 385, 205, 430, 245, 420, 285, 240, 290, 60, 285, 48, 180)
    private val BOOT_LINES = listOf(
        intArrayOf(165, 95, 150, 120, 190, 170, 235, 195), intArrayOf(300, 185, 280, 225, 300, 272), intArrayOf(60, 130, 110, 150, 140, 272),
        intArrayOf(172, 128, 188, 119), intArrayOf(192, 148, 208, 139), intArrayOf(214, 166, 230, 158), intArrayOf(236, 182, 252, 174),
    )
}
