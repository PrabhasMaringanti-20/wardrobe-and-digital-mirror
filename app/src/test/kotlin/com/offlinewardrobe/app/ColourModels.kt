package com.offlinewardrobe.app

import com.offlinewardrobe.core.ClothingKind
import com.offlinewardrobe.core.Picture
import com.offlinewardrobe.core.Seed
import com.offlinewardrobe.core.VisionModels
import kotlin.math.abs

/** Stands in for the networks: an item is whatever has the tapped colour. Reddish is a shirt, bluish is trousers. */
class ColourModels : VisionModels {
    override fun segment(rgb: FloatArray, seeds: List<Seed>): FloatArray {
        val side = VisionModels.SIDE
        val wanted = seeds.map { ((it.y * side).toInt().coerceIn(0, side - 1) * side + (it.x * side).toInt().coerceIn(0, side - 1)) * 3 }
        return FloatArray(side * side) { i -> if (wanted.any { w -> (0..2).sumOf { abs(rgb[w + it] - rgb[i * 3 + it]).toDouble() } < 0.12 }) 0.98f else 0.02f }
    }

    override fun classify(item: Picture): FloatArray {
        val p = item.pixels[item.height / 2 * item.width + item.width / 2]
        val kind = if ((p shr 16 and 255) > (p and 255)) ClothingKind.TOP else ClothingKind.BOTTOM
        return FloatArray(ClothingKind.entries.size) { if (it == kind.ordinal) 0.94f else 0.01f }
    }

    override fun close() = Unit
}
