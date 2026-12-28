package com.offlinewardrobe.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.offlinewardrobe.app.data.Photos
import com.offlinewardrobe.app.data.Preferences
import com.offlinewardrobe.app.data.WardrobeDatabase
import com.offlinewardrobe.app.data.WardrobeRepository
import com.offlinewardrobe.app.ui.LocalPreviewService
import com.offlinewardrobe.core.CallLedger
import com.offlinewardrobe.core.ImageStore
import com.offlinewardrobe.core.LocalFakeStylingService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

open class WardrobeApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}

/** Everything the screens share. No dependency-injection library needed at this size. */
class AppContainer(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val preferences = Preferences(context)
    val ledger = CallLedger()

    private val database = Room.databaseBuilder(context, WardrobeDatabase::class.java, WardrobeDatabase.FILE).build()
    val repository = WardrobeRepository(database, ImageStore(context.filesDir), Photos(context.cacheDir), context.cacheDir)

    /** Swap these two for real clients once a backend exists. See docs/suggest-api.md. */
    val styling = LocalFakeStylingService(ledger)
    val photoPreview = LocalPreviewService(repository.images, preferences, ledger)

    fun openDemo() = context.assets.open("demo-wardrobe.zip")

    fun close() = database.close()
}
