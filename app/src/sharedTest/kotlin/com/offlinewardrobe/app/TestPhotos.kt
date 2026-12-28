package com.offlinewardrobe.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.offlinewardrobe.app.data.GarmentDraft
import com.offlinewardrobe.app.data.PhotoSource
import com.offlinewardrobe.app.data.StagedPhoto
import com.offlinewardrobe.app.data.WardrobeRepository
import com.offlinewardrobe.core.Categories
import com.offlinewardrobe.core.CropRect
import com.offlinewardrobe.core.NamedColour
import com.offlinewardrobe.core.Slot
import java.io.File

/** Synthetic photos only: coloured blocks on a plain backdrop. */
object TestPhotos {
    private const val BACKDROP = 0xFFE9E7E1.toInt()

    fun draw(file: File, vararg blocks: Pair<CropRect, NamedColour>, width: Int = 400, height: Int = 500): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(BACKDROP)
        for ((r, colour) in blocks) {
            val paint = Paint().apply { color = colour.rgb or Color.BLACK }
            canvas.drawRect(r.left * width, r.top * height, r.right * width, r.bottom * height, paint)
        }
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        return file
    }

    private val block = CropRect(0.2f, 0.2f, 0.8f, 0.8f)

    fun draft(category: String, slot: Slot, name: String = "", crop: CropRect = CropRect(0.15f, 0.15f, 0.85f, 0.85f)) =
        GarmentDraft(name = name, categoryId = category, slot = slot, crop = crop, hideBackground = true)

    suspend fun save(repository: WardrobeRepository, colour: NamedColour, draft: GarmentDraft): String {
        val file = draw(repository.photos.newStagingFile(), block to colour)
        return repository.savePhoto(PhotoSource.New(StagedPhoto(file, "jpg")), listOf(draft)).single()
    }

    /** Five shirts, five trousers and three pairs of footwear, each from its own photo. */
    suspend fun acceptanceWardrobe(repository: WardrobeRepository): Map<Slot, List<String>> {
        suspend fun many(n: Int, category: String, slot: Slot, colours: List<NamedColour>) =
            slot to (0 until n).map { save(repository, colours[it], draft(category, slot, "${slot.label} ${it + 1}")) }
        return mapOf(
            many(5, Categories.SHIRTS, Slot.TOP, listOf(NamedColour.MAROON, NamedColour.SKY, NamedColour.GREEN, NamedColour.MUSTARD, NamedColour.TEAL)),
            many(5, Categories.TROUSERS, Slot.BOTTOM, listOf(NamedColour.NAVY, NamedColour.CHARCOAL, NamedColour.OLIVE, NamedColour.DENIM, NamedColour.BLACK)),
            many(3, Categories.FOOTWEAR, Slot.FOOTWEAR, listOf(NamedColour.BROWN, NamedColour.TAN, NamedColour.PURPLE)),
        )
    }
}
