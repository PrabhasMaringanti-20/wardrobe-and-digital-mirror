package com.offlinewardrobe.app.data

import android.graphics.Bitmap
import com.offlinewardrobe.core.CropRect
import com.offlinewardrobe.core.FoundItem
import com.offlinewardrobe.core.Guess
import com.offlinewardrobe.core.ItemFinder
import com.offlinewardrobe.core.Picture
import com.offlinewardrobe.core.Seed
import com.offlinewardrobe.core.VisionModels
import com.offlinewardrobe.core.grownBy

/**
 * The automatic photo tools. Both networks ship inside the app and run on this phone.
 * If they cannot run here, every call returns null and the owner marks items by hand as before.
 */
class ClothesFinder(private val load: () -> VisionModels) {
    private var models: VisionModels? = null

    /** False once the networks have failed to start or run. Null until they are first used. */
    @Volatile var works: Boolean? = null
        private set

    fun find(photo: Bitmap, keepGoing: () -> Boolean): List<FoundItem>? = use { it.find(photo.picture(), keepGoing) }

    fun findAt(photo: Bitmap, at: Seed): FoundItem? = use { it.findAt(photo.picture(), at) }

    fun guess(photo: Bitmap, crop: CropRect): Guess? = use { it.guess(photo.picture(), crop) }

    /** How solid each pixel of the crop is, or null when no clear item stands out. */
    fun cutout(photo: Bitmap, crop: CropRect, seeds: List<Seed>, width: Int, height: Int): FloatArray? {
        // The network judges edges better when it sees a little of what surrounds the item.
        val region = crop.grownBy(0.1f)
        fun x(v: Float) = ((v - region.left) / region.width).coerceIn(0f, 1f)
        fun y(v: Float) = ((v - region.top) / region.height).coerceIn(0f, 1f)
        val inside = CropRect(x(crop.left), y(crop.top), x(crop.right), y(crop.bottom))
        return use { finder -> finder.cutout(photo.picture(region), inside, seeds.map { Seed((it.x - region.left) / region.width, (it.y - region.top) / region.height) }, width, height) }
    }

    /** Frees about 60 MB. The networks load again when next needed. */
    @Synchronized fun release() {
        models?.close()
        models = null
    }

    @Synchronized private fun <T> use(block: (ItemFinder) -> T): T? {
        if (works == false) return null
        return try {
            val ready = models ?: load().also { models = it }
            block(ItemFinder(ready)).also { works = true }
        } catch (_: LinkageError) { // No native library for this phone's processor.
            fail()
        } catch (_: OutOfMemoryError) {
            release()
            null
        } catch (_: Exception) { // The runtime reports problems with its own checked exception.
            fail()
        }
    }

    private fun fail(): Nothing? {
        works = false
        models = null
        return null
    }

    private fun Bitmap.picture(region: CropRect = CropRect.FULL): Picture {
        val x = (region.left * width).toInt().coerceIn(0, width - 1)
        val y = (region.top * height).toInt().coerceIn(0, height - 1)
        val w = (region.width * width).toInt().coerceIn(1, width - x)
        val h = (region.height * height).toInt().coerceIn(1, height - y)
        val scale = minOf(1f, WORK_SIDE / maxOf(w, h).toFloat())
        val tw = (w * scale).toInt().coerceAtLeast(1)
        val th = (h * scale).toInt().coerceAtLeast(1)
        // Read a band at a time, so a large photo never needs a second full copy in memory.
        if (scale == 1f) return Picture(IntArray(w * h).also { getPixels(it, 0, w, x, y, w, h) }, w, h)
        val out = IntArray(tw * th)
        for (row in 0 until th) {
            val from = row * h / th
            val rows = ((row + 1) * h / th - from).coerceAtLeast(1)
            val band = IntArray(w * rows).also { getPixels(it, 0, w, x, y + from, w, rows) }
            Picture(band, w, rows).scaled(tw, 1).pixels.copyInto(out, row * tw)
        }
        return Picture(out, tw, th)
    }

    private companion object { const val WORK_SIDE = 1024 }
}
