package com.offlinewardrobe.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.offlinewardrobe.app.data.ClothesFinder
import com.offlinewardrobe.app.data.Photos
import com.offlinewardrobe.app.data.Preferences
import com.offlinewardrobe.app.data.WardrobeDatabase
import com.offlinewardrobe.app.data.WardrobeRepository
import com.offlinewardrobe.app.ui.LocalPreviewService
import com.offlinewardrobe.core.CallLedger
import com.offlinewardrobe.core.ImageStore
import com.offlinewardrobe.core.LocalFakeStylingService
import com.offlinewardrobe.core.OnnxModels
import com.offlinewardrobe.core.SafetyCopy
import com.offlinewardrobe.core.VisionModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.ByteArrayOutputStream
import java.io.File

open class WardrobeApp : Application() {
    open val container: AppContainer by lazy { AppContainer(this) }
}

/** Everything the screens share. No dependency-injection library needed at this size. */
class AppContainer(private val context: Context, models: () -> VisionModels = { bundledModels(context) }) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val preferences = Preferences(context)
    val ledger = CallLedger()

    private val database = Room.databaseBuilder(context, WardrobeDatabase::class.java, WardrobeDatabase.FILE).build()
    val finder = ClothesFinder(models)
    val repository = WardrobeRepository(
        database, ImageStore(context.filesDir), Photos(context.cacheDir, finder), context.cacheDir,
        safety = SafetyCopy(File(context.filesDir, "safety/wardrobe.json")),
    )

    /** Swap these two for real clients once a backend exists. See docs/suggest-api.md. */
    val styling = LocalFakeStylingService(ledger)
    val photoPreview = LocalPreviewService(repository.images, preferences, ledger)

    fun openDemo() = context.assets.open("demo-wardrobe.zip")

    fun openSamplePhoto() = context.assets.open("sample-photo.jpg")

    /** The stored name of the sample photo, which marks the items that were cut from it. */
    val samplePhotoName: String by lazy { openSamplePhoto().use { ImageStore.copyHashed(it, ByteArrayOutputStream(), ImageStore.MAX_IMAGE_BYTES) } + ".jpg" }

    fun close() = database.close()
}

private fun bundledModels(context: Context): VisionModels {
    fun asset(name: String) = context.assets.open("models/$name").use { it.readBytes() }
    return OnnxModels(asset("segmenter.onnx"), asset("clothing.onnx"), Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
}
