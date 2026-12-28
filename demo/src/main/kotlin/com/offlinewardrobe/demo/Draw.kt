package com.offlinewardrobe.demo

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.geom.AffineTransform
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D

/** Flat, synthetic garment shapes on a 100-unit-high grid. No real clothing photos or brands. */
enum class Art(val width: Double) {
    SHIRT(96.0), POLO(92.0), STRIPED_TEE(92.0), TROUSERS(46.0), JEANS(46.0),
    SHOES(210.0), SNEAKERS(210.0), SANDALS(210.0),
    KURTA_SET(60.0), SAREE(60.0), BLAZER(98.0), SUNGLASSES(230.0), SCARF(70.0),
}

object Draw {
    fun quality(g: Graphics2D) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
    }

    /** Draws [art] centred in the cell and returns the box it covers. */
    fun garment(g: Graphics2D, art: Art, colour: Color, x: Int, y: Int, w: Int, h: Int): Rectangle {
        val scale = minOf(w * 0.86 / art.width, h * 0.86 / 100.0)
        val left = x + (w - art.width * scale) / 2
        val top = y + (h - 100 * scale) / 2
        val saved = g.transform
        g.transform(AffineTransform(scale, 0.0, 0.0, scale, left, top))
        Pen(g, colour).draw(art)
        g.transform = saved
        return Rectangle(left.toInt(), top.toInt(), (art.width * scale).toInt() + 1, (100 * scale).toInt() + 1)
    }
}

private class Pen(private val g: Graphics2D, private val base: Color) {
    private val shade = mix(base, Color(0x10, 0x14, 0x22), 0.28)
    private val deep = mix(base, Color(0x10, 0x14, 0x22), 0.55)
    private val light = mix(base, Color.WHITE, 0.22)

    fun draw(art: Art) = when (art) {
        Art.SHIRT -> shirt(longSleeves = true, stripes = false, collar = true)
        Art.POLO -> shirt(longSleeves = false, stripes = false, collar = true)
        Art.STRIPED_TEE -> shirt(longSleeves = false, stripes = true, collar = false)
        Art.TROUSERS -> trousers(false)
        Art.JEANS -> trousers(true)
        Art.SHOES -> shoes(sole = deep, laces = true, open = false)
        Art.SNEAKERS -> shoes(sole = Color(0x9A, 0xA0, 0xAA), laces = true, open = false)
        Art.SANDALS -> shoes(sole = Color(0x6B, 0x52, 0x3C), laces = false, open = true)
        Art.KURTA_SET -> kurtaSet()
        Art.SAREE -> saree()
        Art.BLAZER -> blazer()
        Art.SUNGLASSES -> sunglasses()
        Art.SCARF -> scarf()
    }

    private fun shirt(longSleeves: Boolean, stripes: Boolean, collar: Boolean) {
        val c = if (longSleeves) 48.0 else 46.0
        val cuff = if (longSleeves) 90.0 else 42.0
        val reach = if (longSleeves) 47.0 else 42.0
        val inner = if (longSleeves) 34.0 else 24.0
        val sleeves = both { s -> path(c + s * 17, 4.0, c + s * 27, 9.0, c + s * reach, cuff - 2, c + s * (inner + 1), cuff + 3, c + s * 22, 34.0) }
        val body = curve {
            moveTo(c - 9, 1.0); quadTo(c, 7.0, c + 9, 1.0)
            lineTo(c + 24, 7.0); lineTo(c + 23, 40.0); lineTo(c + 24, 97.0)
            quadTo(c, 101.0, c - 24, 97.0); lineTo(c - 23, 40.0); lineTo(c - 24, 7.0); closePath()
        }
        fill(sleeves, shade); fill(body, base)
        if (stripes) clip(body) { for (i in 0..5) fill(Rectangle2D.Double(0.0, 22.0 + i * 13, 100.0, 5.0), light) }
        // Side folds.
        clip(body) { both { s -> path(c + s * 24, 40.0, c + s * 14, 98.0, c + s * 25, 98.0) }.let { fill(it, mix(base, shade, 0.5)) } }
        line(both { s -> path(c + s * 23, 9.0, c + s * 22.5, 38.0, c + s * 23, 9.0) }, deep, 0.5)
        if (collar) {
            fill(both { s -> path(c, 7.5, c + s * 9, 0.5, c + s * 13, 6.0, c + s * 5, 14.0) }, light)
            line(both { s -> path(c, 7.5, c + s * 9, 0.5, c + s * 13, 6.0, c + s * 5, 14.0) }, deep, 0.45)
            val end = if (longSleeves) 97.0 else 30.0
            line(path(c, 8.0, c, end), shade, 0.7)
            var y = 18.0
            while (y < end - 4) { fill(Ellipse2D.Double(c - 0.9, y, 1.8, 1.8), deep); y += if (longSleeves) 13.0 else 7.0 }
        } else {
            line(curve { moveTo(c - 9, 1.0); quadTo(c, 9.0, c + 9, 1.0) }, deep, 1.4)
        }
        if (longSleeves) line(both { s -> path(c + s * reach, cuff - 7, c + s * (inner + 0.5), cuff - 2, c + s * reach, cuff - 7) }, deep, 0.5)
    }

    private fun trousers(jeans: Boolean) {
        val c = 23.0
        val body = curve {
            moveTo(c - 17, 1.0); lineTo(c + 17, 1.0); quadTo(c + 22, 22.0, c + 21, 40.0); lineTo(c + 17, 99.0)
            lineTo(c + 4, 99.0); lineTo(c + 1.2, 34.0); lineTo(c - 1.2, 34.0); lineTo(c - 4, 99.0)
            lineTo(c - 17, 99.0); lineTo(c - 21, 40.0); quadTo(c - 22, 22.0, c - 17, 1.0); closePath()
        }
        fill(body, base)
        clip(body) {
            fill(both { s -> path(c + s * 1, 30.0, c + s * 8, 34.0, c + s * 7, 100.0, c + s * 3, 100.0) }, mix(base, shade, 0.6))
            fill(Rectangle2D.Double(0.0, 0.0, 46.0, 5.0), shade)
        }
        line(path(c, 5.0, c, 32.0), deep, 0.5)
        line(both { s -> path(c + s * 9, 5.0, c + s * 18.5, 17.0, c + s * 9, 5.0) }, if (jeans) light else deep, 0.6)
        if (jeans) line(both { s -> path(c + s * 17, 94.5, c + s * 4, 94.5, c + s * 17, 94.5) }, light, 0.6)
        else line(both { s -> path(c + s * 11, 12.0, c + s * 10.5, 98.0, c + s * 11, 12.0) }, mix(base, shade, 0.7), 0.4)
        fill(Ellipse2D.Double(c - 1, 1.6, 2.0, 2.0), light)
    }

    private fun shoes(sole: Color, laces: Boolean, open: Boolean) {
        for (s in listOf(-1.0, 1.0)) {
            val c = 105.0 + s * 52
            fill(Ellipse2D.Double(c - 43, 4.0, 86.0, 95.0), sole)
            fill(Ellipse2D.Double(c - 38, 2.0, 76.0, 88.0), if (open) mix(sole, Color.WHITE, 0.15) else base)
            if (open) {
                clip(Ellipse2D.Double(c - 43, 4.0, 86.0, 95.0)) {
                    fill(path(c - 45, 42.0, c + 45, 30.0, c + 45, 50.0, c - 45, 64.0), base)
                    fill(path(c - 45, 30.0, c + 45, 42.0, c + 45, 64.0, c - 45, 50.0), base)
                    fill(Rectangle2D.Double(c - 45, 8.0, 90.0, 12.0), base)
                }
            } else {
                fill(Ellipse2D.Double(c - 23, 2.0, 46.0, 34.0), deep)
                fill(Ellipse2D.Double(c - 17, 2.0, 34.0, 22.0), mix(deep, Color.BLACK, 0.35))
                line(curve { moveTo(c - 34, 66.0); quadTo(c, 50.0, c + 34, 66.0) }, shade, 2.4)
            }
            if (laces) for (i in 0..2) line(path(c - 12, 40.0 + i * 7, c + 12, 40.0 + i * 7), light.takeIf { base.red < 200 } ?: shade, 2.4)
        }
    }

    private fun kurtaSet() {
        val c = 30.0
        val cream = Color(0xE4, 0xD6, 0xB4)
        fill(both { s -> path(c + s * 1.0, 62.0, c + s * 13, 62.0, c + s * 9.5, 99.0, c + s * 3, 99.0) }, cream)
        line(both { s -> path(c + s * 3.4, 96.0, c + s * 9.6, 96.0) }, mix(cream, shade, 0.5), 0.4)
        fill(both { s -> path(c + s * 10, 2.5, c + s * 16, 5.0, c + s * 28, 45.0, c + s * 21, 47.0, c + s * 13, 20.0) }, shade)
        val body = curve {
            moveTo(c - 5, 1.0); lineTo(c + 5, 1.0); lineTo(c + 15, 4.5); lineTo(c + 13, 28.0); lineTo(c + 18, 76.0)
            lineTo(c - 18, 76.0); lineTo(c - 13, 28.0); lineTo(c - 15, 4.5); closePath()
        }
        fill(body, base)
        clip(body) {
            fill(Rectangle2D.Double(0.0, 72.0, 60.0, 2.4), Color(0xD9, 0xB2, 0x4C))
            fill(both { s -> path(c + s * 6, 40.0, c + s * 9, 76.0, c + s * 5, 76.0) }, mix(base, shade, 0.6))
        }
        val gold = Color(0xD9, 0xB2, 0x4C)
        fill(Rectangle2D.Double(c - 1.6, 1.0, 3.2, 26.0), gold)
        line(path(c - 5, 1.0, c - 4.6, 4.0, c + 4.6, 4.0, c + 5, 1.0), gold, 1.0)
        for (i in 0..4) fill(Ellipse2D.Double(c - 0.6, 6.0 + i * 4.4, 1.2, 1.2), deep)
        line(both { s -> path(c + s * 21.4, 44.6, c + s * 27.4, 43.0) }, gold, 1.0)
    }

    private fun saree() {
        val c = 30.0
        val gold = Color(0xE2, 0xB4, 0x3E)
        fill(both { s -> path(c + s * 7, 3.0, c + s * 14, 5.0, c + s * 19, 19.0, c + s * 13, 21.0) }, deep)
        fill(path(c - 13, 4.0, c - 6, 2.0, c, 8.0, c + 6, 2.0, c + 13, 4.0, c + 12, 28.0, c - 12, 28.0), deep)
        fill(path(c - 12, 24.0, c + 12, 24.0, c + 13, 32.0, c - 13, 32.0), mix(base, shade, 0.5))
        val skirt = curve {
            moveTo(c - 12, 28.0); lineTo(c + 12, 28.0); quadTo(c + 19, 44.0, c + 20, 99.0); lineTo(c - 20, 99.0); quadTo(c - 19, 44.0, c - 12, 28.0); closePath()
        }
        fill(skirt, base)
        clip(skirt) {
            for (i in 0..5) line(path(c - 6 + i * 2.2, 32.0, c - 10 + i * 4.0, 99.0), shade, 0.6)
            fill(Rectangle2D.Double(0.0, 93.5, 60.0, 4.0), gold)
        }
        val drape = path(c + 12, 3.0, c + 6, 2.5, c - 13, 30.0, c - 12, 44.0, c + 13, 22.0, c + 25, 74.0, c + 15, 78.0, c + 11, 30.0, c + 13, 12.0)
        fill(drape, light); line(drape, gold, 0.9)
    }

    private fun blazer() {
        val c = 49.0
        fill(both { s -> path(c + s * 18, 4.0, c + s * 28, 9.0, c + s * 48, 88.0, c + s * 35, 92.0, c + s * 23, 36.0) }, shade)
        // Two open fronts, so the shirt stays visible underneath.
        val fronts = both { s -> path(c + s * 8, 1.0, c + s * 25, 7.0, c + s * 24, 40.0, c + s * 26, 98.0, c + s * 9, 98.0, c + s * 6, 56.0, c + s * 13, 20.0) }
        fill(fronts, base)
        fill(both { s -> path(c + s * 8, 1.0, c + s * 15, 4.0, c + s * 19, 24.0, c + s * 14, 27.0, c + s * 6.5, 55.0, c + s * 12, 20.0) }, light)
        line(both { s -> path(c + s * 13, 66.0, c + s * 23, 65.0) }, deep, 0.9)
        fill(Ellipse2D.Double(c + 7.6, 58.0, 2.4, 2.4), deep)
    }

    private fun sunglasses() {
        for (s in listOf(-1.0, 1.0)) {
            val c = 115.0 + s * 58
            fill(RoundRectangle2D.Double(c - 48, 14.0, 96.0, 74.0, 52.0, 60.0), base)
            fill(RoundRectangle2D.Double(c - 39, 23.0, 78.0, 56.0, 42.0, 50.0), Color(0x4A, 0x5B, 0x70))
            fill(path(c - 24, 28.0, c - 4, 28.0, c - 22, 66.0, c - 32, 58.0), Color(0x7C, 0x8E, 0xA4))
        }
        line(curve { moveTo(103.0, 36.0); quadTo(115.0, 24.0, 127.0, 36.0) }, base, 8.0)
    }

    private fun scarf() {
        fill(path(18.0, 2.0, 34.0, 2.0, 30.0, 97.0, 10.0, 95.0), shade)
        fill(path(28.0, 2.0, 50.0, 2.0, 62.0, 92.0, 40.0, 96.0), base)
        for (i in 0..3) line(path(31.0 + i * 1.2, 14.0 + i * 20, 52.0 + i * 2.6, 12.0 + i * 20), light, 3.0)
        for (i in 0..5) line(path(41.0 + i * 3.8, 95.0 - i * 0.6, 41.5 + i * 3.8, 99.5 - i * 0.6), base, 1.4)
    }

    private fun fill(s: Shape, c: Color) { g.color = c; g.fill(s) }

    private fun line(s: Shape, c: Color, width: Double) {
        g.color = c
        g.stroke = BasicStroke(width.toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.draw(s)
    }

    private fun clip(s: Shape, body: () -> Unit) { val old = g.clip; g.clip(s); body(); g.clip = old }

    private fun curve(build: Path2D.Double.() -> Unit): Shape = Path2D.Double().apply(build)

    private fun path(vararg xy: Double): Path2D.Double = Path2D.Double().apply {
        moveTo(xy[0], xy[1])
        for (i in 2 until xy.size step 2) lineTo(xy[i], xy[i + 1])
        if (xy.size > 4) closePath()
    }

    /** The same shape on both sides of the centre line. */
    private fun both(side: (Double) -> Shape): Shape =
        Path2D.Double().apply { append(side(-1.0), false); append(side(1.0), false) }

    private fun mix(a: Color, b: Color, t: Double) = Color(
        (a.red + (b.red - a.red) * t).toInt(), (a.green + (b.green - a.green) * t).toInt(), (a.blue + (b.blue - a.blue) * t).toInt(),
    )
}
