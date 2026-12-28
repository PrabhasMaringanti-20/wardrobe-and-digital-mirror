package com.offlinewardrobe.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.offlinewardrobe.app.data.Preferences
import com.offlinewardrobe.core.ApprovedPhotos
import com.offlinewardrobe.core.CallLedger
import com.offlinewardrobe.core.ImageKind
import com.offlinewardrobe.core.ImageRef
import com.offlinewardrobe.core.ImageStore
import com.offlinewardrobe.core.PhotoPreviewService
import com.offlinewardrobe.core.Silhouette
import com.offlinewardrobe.core.Slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Neutral body outline centred on [cx], drawn [h] pixels high. */
fun outlinePath(s: Silhouette, cx: Float, h: Float): Path {
    val sh = s.shoulderHalf
    val half = Path().apply {
        moveTo(0f, 0.12f)
        lineTo(0.023f, 0.12f)
        quadTo(0.023f, 0.158f, 0.045f, 0.165f)
        quadTo(sh, 0.176f, sh + 0.008f, 0.215f)
        quadTo(sh + 0.024f, 0.32f, sh + 0.032f, 0.46f)
        quadTo(sh + 0.042f, 0.515f, sh + 0.024f, 0.525f)
        quadTo(sh + 0.006f, 0.52f, sh + 0.010f, 0.46f)
        quadTo(sh - 0.004f, 0.34f, sh - 0.016f, 0.265f)
        quadTo(s.waistHalf - 0.004f, s.waistY - 0.03f, s.waistHalf, s.waistY)
        quadTo(s.hipHalf, s.waistY + 0.05f, s.hipHalf, s.hipY + 0.02f)
        quadTo(s.hipHalf - 0.002f, 0.66f, s.hipHalf - 0.022f, 0.74f)
        quadTo(s.hipHalf - 0.024f, 0.84f, 0.050f, 0.92f)
        quadTo(0.074f, 0.965f, 0.058f, 0.972f)
        lineTo(0.026f, 0.972f)
        quadTo(0.018f, 0.95f, 0.026f, 0.92f)
        quadTo(0.024f, 0.76f, 0.010f, s.crotchY + 0.03f)
        quadTo(0.004f, s.crotchY, 0f, s.crotchY)
        close()
    }
    return Path().apply {
        addOval(RectF(-0.043f, 0.008f, 0.043f, 0.136f), Path.Direction.CW)
        op(half, Path.Op.UNION)
        op(Path().apply { addPath(half, Matrix().apply { setScale(-1f, 1f) }) }, Path.Op.UNION)
        transform(Matrix().apply { setScale(h, h); postTranslate(cx, 0f) })
    }
}

/** Where a [w] x [h] picture goes on a drawing [drawH] high, centred on [cx]. */
fun placement(s: Silhouette, slot: Slot, w: Int, h: Int, cx: Float, drawH: Float): RectF {
    val band = s.band(slot)
    val boxH = (band.endInclusive - band.start) * drawH
    val scale = minOf(boxH / h, s.maxWidth(slot) * drawH / w)
    val pw = w * scale
    val ph = h * scale
    val left = cx + s.offsetX(slot) * drawH - pw / 2
    val top = when (slot) {
        Slot.FOOTWEAR -> band.endInclusive * drawH - ph
        Slot.ACCESSORY -> band.start * drawH + (boxH - ph) / 2
        else -> band.start * drawH
    }
    return RectF(left, top, left + pw, top + ph)
}

/** Stands in for an online picture service: composes the crops on the outline, on this phone. */
class LocalPreviewService(
    private val images: ImageStore,
    private val preferences: Preferences,
    private val ledger: CallLedger,
) : PhotoPreviewService<Bitmap> {
    override val name = "Simulated picture (drawn on this phone)"
    override val remote = false

    override suspend fun preview(approved: ApprovedPhotos): Result<Bitmap> = withContext(Dispatchers.Default) {
        ledger.record(remote)
        runCatching {
            val w = 720
            val h = 960
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(0xFFE9EBF3.toInt())
            val s = preferences.settings.value.silhouette
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val drawH = h - 90f
            canvas.save()
            canvas.translate(0f, 20f)
            paint.color = 0xFFC9CDDB.toInt()
            canvas.drawPath(outlinePath(s, w / 2f, drawH), paint)
            for (photo in approved.photos.sortedBy { Silhouette.drawOrder.indexOf(it.slot) }) {
                val bitmap = BitmapFactory.decodeFile(images.file(ImageRef(ImageKind.CROP, photo.cropFile)).path) ?: continue
                canvas.drawBitmap(bitmap, null, placement(s, photo.slot, bitmap.width, bitmap.height, w / 2f, drawH), paint)
            }
            canvas.restore()
            paint.color = 0xFF1A1C25.toInt()
            canvas.drawRect(0f, h - 58f, w.toFloat(), h.toFloat(), paint)
            paint.color = Color.WHITE
            paint.textSize = 27f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("SIMULATED PICTURE. Does not show fit.", w / 2f, h - 20f, paint)
            out
        }
    }
}
