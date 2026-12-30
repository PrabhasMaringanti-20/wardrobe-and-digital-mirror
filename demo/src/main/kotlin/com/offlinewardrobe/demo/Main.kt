package com.offlinewardrobe.demo

import com.offlinewardrobe.core.BackupArchive
import com.offlinewardrobe.core.Categories
import com.offlinewardrobe.core.CleanState
import com.offlinewardrobe.core.CombinationEngine
import com.offlinewardrobe.core.Colours
import com.offlinewardrobe.core.CropRect
import com.offlinewardrobe.core.Cutout
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.ImageKind
import com.offlinewardrobe.core.ImageStore
import com.offlinewardrobe.core.LaundryState
import com.offlinewardrobe.core.NamedColour
import com.offlinewardrobe.core.Outfit
import com.offlinewardrobe.core.OutfitItem
import com.offlinewardrobe.core.PreparedSuggest
import com.offlinewardrobe.core.RankContext
import com.offlinewardrobe.core.RulesEngine
import com.offlinewardrobe.core.SharedFields
import com.offlinewardrobe.core.Silhouette
import com.offlinewardrobe.core.Slot
import com.offlinewardrobe.core.WardrobePool
import com.offlinewardrobe.core.WardrobeSnapshot
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.ImageWriteParam

private const val EPOCH = 1_767_225_600_000L // 1 Jan 2026 UTC: fixed so every run gives the same file.
private val paleBackdrop = Color(0xE9, 0xE7, 0xE1)
private val darkBackdrop = Color(0x3A, 0x4A, 0x66)

/** Like a careful owner, the demo puts pale clothes on a dark backdrop so the cut-out can tell them apart. */
private fun backdropFor(group: List<Piece>) =
    if (group.any { Colours.lightness(it.colour.rgb) > 70 || it.art == Art.KURTA_SET }) darkBackdrop else paleBackdrop

private class Piece(
    val id: String,
    val name: String,
    val category: String,
    val slot: Slot,
    val colour: NamedColour,
    val art: Art,
    val tags: List<String>,
    val favourite: Boolean = false,
    /** Pieces with the same photo name are drawn into, and cropped from, one original. */
    val photo: String = id,
)

private val pieces = listOf(
    Piece("demo-shirt-1", "White Oxford shirt", Categories.SHIRTS, Slot.TOP, NamedColour.WHITE, Art.SHIRT, listOf("work", "festive"), true),
    Piece("demo-shirt-2", "Sky blue shirt", Categories.SHIRTS, Slot.TOP, NamedColour.SKY, Art.SHIRT, listOf("work")),
    Piece("demo-shirt-3", "Maroon polo", Categories.SHIRTS, Slot.TOP, NamedColour.MAROON, Art.POLO, listOf("casual")),
    Piece("demo-shirt-4", "Green striped tee", Categories.SHIRTS, Slot.TOP, NamedColour.GREEN, Art.STRIPED_TEE, listOf("casual", "sport")),
    Piece("demo-shirt-5", "Mustard linen shirt", Categories.SHIRTS, Slot.TOP, NamedColour.MUSTARD, Art.SHIRT, listOf("casual", "festive")),
    Piece("demo-trousers-1", "Navy chinos", Categories.TROUSERS, Slot.BOTTOM, NamedColour.NAVY, Art.TROUSERS, listOf("work", "casual"), true),
    Piece("demo-trousers-2", "Charcoal formals", Categories.TROUSERS, Slot.BOTTOM, NamedColour.CHARCOAL, Art.TROUSERS, listOf("work")),
    Piece("demo-trousers-3", "Beige chinos", Categories.TROUSERS, Slot.BOTTOM, NamedColour.BEIGE, Art.TROUSERS, listOf("work", "casual")),
    Piece("demo-trousers-4", "Blue jeans", Categories.TROUSERS, Slot.BOTTOM, NamedColour.DENIM, Art.JEANS, listOf("casual")),
    Piece("demo-trousers-5", "Olive cargos", Categories.TROUSERS, Slot.BOTTOM, NamedColour.OLIVE, Art.TROUSERS, listOf("casual", "sport"), photo = "demo-two-in-one"),
    Piece("demo-shoes-1", "Brown Derby shoes", Categories.FOOTWEAR, Slot.FOOTWEAR, NamedColour.BROWN, Art.SHOES, listOf("work", "festive")),
    Piece("demo-shoes-2", "White sneakers", Categories.FOOTWEAR, Slot.FOOTWEAR, NamedColour.WHITE, Art.SNEAKERS, listOf("casual", "sport")),
    Piece("demo-shoes-3", "Black sandals", Categories.FOOTWEAR, Slot.FOOTWEAR, NamedColour.BLACK, Art.SANDALS, listOf("casual"), photo = "demo-two-in-one"),
    Piece("demo-ethnic-1", "Teal kurta set", Categories.ETHNIC, Slot.FULL_BODY, NamedColour.TEAL, Art.KURTA_SET, listOf("festive"), true),
    Piece("demo-ethnic-2", "Magenta saree", Categories.ETHNIC, Slot.FULL_BODY, NamedColour.MAGENTA, Art.SAREE, listOf("festive")),
    Piece("demo-layer-1", "Charcoal blazer", Categories.LAYERS, Slot.LAYER, NamedColour.CHARCOAL, Art.BLAZER, listOf("work")),
    Piece("demo-layer-2", "Tan overshirt", Categories.LAYERS, Slot.LAYER, NamedColour.TAN, Art.BLAZER, listOf("casual")),
    Piece("demo-accessory-1", "Sunglasses", Categories.ACCESSORIES, Slot.ACCESSORY, NamedColour.BLACK, Art.SUNGLASSES, listOf("casual")),
    Piece("demo-accessory-2", "Coral scarf", Categories.ACCESSORIES, Slot.ACCESSORY, NamedColour.CORAL, Art.SCARF, listOf("festive")),
)

/** Draws every demo photo, runs it through the app's own crop and cut-out code, and packs a backup. */
fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "app/src/main/assets/demo-wardrobe.zip" })
    val examples = File(args.getOrElse(1) { "docs/examples" })
    val work = Files.createTempDirectory("wardrobe-demo").toFile()
    try {
        val store = ImageStore(work)
        val snapshot = buildSnapshot(store)
        out.absoluteFile.parentFile.mkdirs()
        val manifest = out.outputStream().use {
            BackupArchive.write(it, snapshot, Silhouette(), store, EPOCH, "demo")
        }
        File(out.absoluteFile.parentFile, "sample-photo.jpg").writeBytes(jpeg(SamplePhoto.draw()))
        examples.mkdirs()
        File(examples, "backup.json").writeText(BackupArchive.json.encodeToString(com.offlinewardrobe.core.BackupManifest.serializer(), manifest) + "\n")
        writeExamples(snapshot, examples)
        println("Wrote ${out.path}: ${snapshot.garments.size} items, ${manifest.images.size} image files, ${out.length() / 1024} KB")
    } finally {
        work.deleteRecursively()
    }
}

private fun buildSnapshot(store: ImageStore): WardrobeSnapshot {
    val garments = ArrayList<Garment>()
    for ((_, group) in pieces.groupBy { it.photo }) {
        val photo = BufferedImage(if (group.size > 1) 1200 else 900, 1100, BufferedImage.TYPE_INT_RGB)
        val g = photo.createGraphics().apply { Draw.quality(this); color = backdropFor(group); fillRect(0, 0, photo.width, photo.height) }
        val cell = photo.width / group.size
        val boxes = group.mapIndexed { i, p -> p to Draw.garment(g, p.art, Color(p.colour.rgb), i * cell, 0, cell, photo.height) }
        g.dispose()
        val original = store.put(ImageKind.ORIGINAL, "jpg", jpeg(photo).inputStream())
        for ((p, box) in boxes) {
            val pad = 10
            val left = (box.x - pad).coerceAtLeast(0)
            val top = (box.y - pad).coerceAtLeast(0)
            val right = (box.x + box.width + pad).coerceAtMost(photo.width)
            val bottom = (box.y + box.height + pad).coerceAtMost(photo.height)
            val index = pieces.indexOf(p)
            garments += Garment(
                id = p.id, name = p.name, categoryId = p.category, slot = p.slot,
                originalFile = original,
                cropFile = store.put(ImageKind.CROP, "png", png(crop(photo, left, top, right, bottom)).inputStream()),
                crop = CropRect(
                    left / photo.width.toFloat(), top / photo.height.toFloat(),
                    right / photo.width.toFloat(), bottom / photo.height.toFloat(),
                ),
                hideBackground = true, colourKey = p.colour.key, colourHex = p.colour.hex, colourConfirmed = false,
                tags = p.tags, favourite = p.favourite, createdAt = EPOCH + index * 1000L, updatedAt = EPOCH + index * 1000L,
            )
        }
    }
    garments.sortBy { it.createdAt }
    val outfits = listOf(
        Triple("demo-outfit-1", "Monday meeting", listOf("demo-shirt-1", "demo-trousers-1", "demo-shoes-1", "demo-layer-1")),
        Triple("demo-outfit-2", "Weekend walk", listOf("demo-shirt-3", "demo-trousers-4", "demo-shoes-2", "demo-accessory-1")),
        Triple("demo-outfit-3", "Festival evening", listOf("demo-ethnic-1", "demo-shoes-1")),
    )
    val byId = garments.associateBy { it.id }
    return WardrobeSnapshot(
        categories = Categories.builtIn,
        garments = garments,
        outfits = outfits.mapIndexed { i, (id, name, _) -> Outfit(id, name, i == 0, EPOCH + i, EPOCH + i) },
        outfitItems = outfits.flatMap { (id, _, ids) ->
            ids.mapIndexed { i, gid -> OutfitItem(id, gid, byId.getValue(gid).slot, i) }
        },
        cleanStates = garments.map { CleanState(it.id, LaundryState.CLEAN, EPOCH) },
    )
}

/** Example outputs quoted in the docs, produced by the same code the app runs. */
private fun writeExamples(s: WardrobeSnapshot, dir: File) {
    val clean = WardrobePool.of(s.garments, emptySet())
    val oneDirty = WardrobePool.of(s.garments, setOf("demo-shirt-3"))
    val text = buildString {
        appendLine("Demo wardrobe, everything clean")
        appendLine("  ${clean[Slot.TOP].size} shirts x ${clean[Slot.BOTTOM].size} trousers x ${clean[Slot.FOOTWEAR].size} footwear = ${clean.baseCount} base combinations")
        appendLine("  listed and distinct: ${CombinationEngine.base(clean).map { it.key }.toSet().size}")
        appendLine("  full outfits counted separately: ${clean.fullOutfitCount}")
        appendLine()
        appendLine("Maroon polo marked dirty")
        appendLine("  ${oneDirty[Slot.TOP].size} x ${oneDirty[Slot.BOTTOM].size} x ${oneDirty[Slot.FOOTWEAR].size} = ${oneDirty.baseCount} base combinations, ${oneDirty.hiddenDirty} dirty piece hidden")
        for (occasion in listOf(null, "work", "casual")) {
            appendLine()
            appendLine("Top five, occasion: ${occasion ?: "any"}")
            RulesEngine.rank(CombinationEngine.base(clean), RankContext(occasion = occasion)).take(5).forEach { r ->
                appendLine("  ${r.score}  ${r.combination.garments.joinToString(" + ") { it.name }}  [${r.reasons.joinToString { it.text }}]")
            }
        }
    }
    File(dir, "combinations.txt").writeText(text)
    val prepared = PreparedSuggest.from(clean, "work", SharedFields())
    File(dir, "suggest-request.json").writeText(prepared.payload + "\n")
}

private fun crop(photo: BufferedImage, l: Int, t: Int, r: Int, b: Int): BufferedImage {
    val w = r - l
    val h = b - t
    val pixels = photo.getRGB(l, t, w, h, null, 0, w)
    val out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
    out.setRGB(0, 0, w, h, Cutout.hidePlainBackground(pixels, w, h) ?: error("Backdrop not found"), 0, w)
    val scale = minOf(1.0, 640.0 / maxOf(w, h))
    val small = BufferedImage((w * scale).toInt(), (h * scale).toInt(), BufferedImage.TYPE_INT_ARGB)
    small.createGraphics().apply { Draw.quality(this); drawImage(out, 0, 0, small.width, small.height, null); dispose() }
    return small
}

private fun png(image: BufferedImage) = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()

private fun jpeg(image: BufferedImage): ByteArray {
    val out = ByteArrayOutputStream()
    val writer = ImageIO.getImageWritersByFormatName("jpg").next()
    ImageIO.createImageOutputStream(out).use { stream ->
        writer.output = stream
        val param = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = 0.9f }
        writer.write(writer.getDefaultImageMetadata(ImageTypeSpecifier(image), param), IIOImage(image, null, null), param)
    }
    writer.dispose()
    return out.toByteArray()
}
