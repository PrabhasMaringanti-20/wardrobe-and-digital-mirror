package com.offlinewardrobe.app.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.offlinewardrobe.core.Colours
import com.offlinewardrobe.core.CropRect
import com.offlinewardrobe.core.Cutout
import com.offlinewardrobe.core.ImageStore
import com.offlinewardrobe.core.NamedColour
import com.offlinewardrobe.core.Seed
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

class PhotoException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** A photo waiting in the cache while the owner marks crops. It is not part of the wardrobe yet. */
data class StagedPhoto(val file: File, val extension: String)

/** How the background of a crop was hidden. */
enum class Backdrop { KEPT, HIDDEN_BY_SHAPE, HIDDEN_BY_COLOUR }

class CroppedImage(val bitmap: Bitmap, val backdrop: Backdrop, val colour: NamedColour, val rgb: Int) {
    val backgroundHidden get() = backdrop != Backdrop.KEPT
}

/** Reads photos without ever writing to the original. */
class Photos(cacheDir: File, private val finder: ClothesFinder? = null) {
    private val staging = File(cacheDir, "staging")

    fun newStagingFile(): File {
        staging.mkdirs()
        return File(staging, "${UUID.randomUUID()}.photo")
    }

    /** Copies the owner's chosen picture. The app only ever reads from [uri]. */
    fun stage(resolver: ContentResolver, uri: Uri): StagedPhoto =
        stage { resolver.openInputStream(uri) ?: throw PhotoException("That photo could not be opened.") }

    fun stage(open: () -> InputStream): StagedPhoto {
        val target = newStagingFile()
        try {
            open().use { i -> target.outputStream().use { ImageStore.copyHashed(i, it, ImageStore.MAX_IMAGE_BYTES) } }
            return check(target)
        } catch (e: SecurityException) {
            target.delete()
            throw PhotoException("Android did not allow access to that photo. Your saved items have not changed.", e)
        } catch (e: IOException) {
            target.delete()
            throw e as? PhotoException ?: PhotoException(e.message ?: "That photo could not be read.", e)
        } catch (e: RuntimeException) { // Other apps' photo providers can fail in any way they like.
            target.delete()
            throw PhotoException("That photo could not be read.", e)
        }
    }

    /** Confirms the file is a picture this phone can decode. The file's own bytes decide its type. */
    fun check(file: File): StagedPhoto {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val extension = when (bounds.outMimeType) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heif", "image/heic" -> "heic"
            else -> throw PhotoException("That file is not a JPEG, PNG, WebP or HEIC photo.")
        }
        if (bounds.outWidth < 32 || bounds.outHeight < 32) throw PhotoException("That photo is too small.")
        if (bounds.outWidth.toLong() * bounds.outHeight > MAX_PIXELS) throw PhotoException("That photo is too large.")
        return StagedPhoto(file, extension)
    }

    /** Decodes the right way up, scaled so the longer side is at most [maxSide]. */
    fun decodeUpright(file: File, maxSide: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply {
            inSampleSize = generateSequence(1) { it * 2 }.first { longest / (it * 2) < maxSide }
        }
        val raw = BitmapFactory.decodeFile(file.path, options) ?: throw PhotoException("That photo could not be decoded.")
        val matrix = Matrix()
        val scale = maxSide / maxOf(raw.width, raw.height).toFloat()
        if (scale < 1f) matrix.postScale(scale, scale)
        when (orientation(file)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        }
        if (matrix.isIdentity) return raw
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also { if (it !== raw) raw.recycle() }
    }

    private fun orientation(file: File): Int = try {
        ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }

    /** Cuts out one item. [seeds] are points on it, so a neighbour inside the same box is left out. */
    fun crop(upright: Bitmap, rect: CropRect, hideBackground: Boolean, maxSide: Int = CROP_SIDE, seeds: List<Seed> = emptyList()): CroppedImage {
        val x = (rect.left * upright.width).toInt().coerceIn(0, upright.width - 1)
        val y = (rect.top * upright.height).toInt().coerceIn(0, upright.height - 1)
        val w = (rect.width * upright.width).toInt().coerceIn(1, upright.width - x)
        val h = (rect.height * upright.height).toInt().coerceIn(1, upright.height - y)
        val scale = minOf(1f, maxSide / maxOf(w, h).toFloat())
        val cut = Bitmap.createBitmap(upright, x, y, w, h, Matrix().apply { setScale(scale, scale) }, true)
        val pixels = IntArray(cut.width * cut.height)
        cut.getPixels(pixels, 0, cut.width, 0, 0, cut.width, cut.height)
        val alpha = if (hideBackground) finder?.cutout(upright, rect, seeds, cut.width, cut.height) else null
        val cleared = when {
            alpha != null -> IntArray(pixels.size) { ((alpha[it] * 255 + 0.5f).toInt() shl 24) or (pixels[it] and 0xFFFFFF) }
            hideBackground -> Cutout.hidePlainBackground(pixels, cut.width, cut.height)
            else -> null
        }
        val (colour, rgb) = Colours.estimate(cleared ?: pixels, cut.width, cut.height)
        val bitmap = if (cleared == null) cut else {
            Bitmap.createBitmap(cleared, cut.width, cut.height, Bitmap.Config.ARGB_8888)
        }
        val backdrop = if (cleared == null) Backdrop.KEPT else if (alpha != null) Backdrop.HIDDEN_BY_SHAPE else Backdrop.HIDDEN_BY_COLOUR
        return CroppedImage(bitmap, backdrop, colour, rgb)
    }

    /** PNG keeps a cleared background; everything else is JPEG. */
    fun encode(image: CroppedImage): Pair<String, ByteArray> {
        val out = ByteArrayOutputStream()
        val png = image.backgroundHidden
        image.bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, out)
        return (if (png) "png" else "jpg") to out.toByteArray()
    }

    /** Removes photos left behind by an abandoned crop. */
    fun clearOldStaging(now: Long) {
        staging.listFiles().orEmpty().filter { now - it.lastModified() > ImageStore.GRACE_MILLIS }.forEach { it.delete() }
    }

    companion object {
        const val CROP_SIDE = 1024
        const val WORK_SIDE = 3000
        private const val MAX_PIXELS = 120_000_000L
    }
}
