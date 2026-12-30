package com.offlinewardrobe.app

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings.Global
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.offlinewardrobe.app.data.Backdrop
import com.offlinewardrobe.app.data.Settings
import com.offlinewardrobe.app.ui.AddViewModel
import com.offlinewardrobe.app.ui.BackupUi
import com.offlinewardrobe.app.ui.BackupViewModel
import com.offlinewardrobe.core.Edits
import com.offlinewardrobe.core.ImageKind
import com.offlinewardrobe.core.ImageRef
import com.offlinewardrobe.core.MirrorState
import com.offlinewardrobe.core.RestorePolicy
import com.offlinewardrobe.core.Seed
import com.offlinewardrobe.core.Slot
import com.offlinewardrobe.core.WardrobeSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * The parts only a device can show: the real camera, and text fields inside dialogs.
 * Runs against the separate ".devicetest" app, so an owner's wardrobe is never opened or cleared.
 */
@RunWith(AndroidJUnit4::class)
class DeviceFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app: WardrobeApp = ApplicationProvider.getApplicationContext()
    private val repository get() = app.container.repository

    @Before fun startEmpty() {
        assertTrue("Refusing to clear a real wardrobe: ${app.packageName}", app.packageName.endsWith(".devicetest"))
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.CAMERA)
        runBlocking {
            repository.prepare()
            repository.edit("reset") { WardrobeSnapshot(it.categories) }
        }
        app.container.preferences.update { Settings() }
        app.container.preferences.mirror = MirrorState()
        await(hasText("Your mirror is empty"))
    }

    private fun await(matcher: SemanticsMatcher) = rule.waitUntil(WAIT) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    private fun tap(text: String) { await(hasText(text)); rule.onAllNodesWithText(text).onFirst().performClick() }

    @Test fun photographCropAndSaveWithTheCameraInAirplaneMode() {
        assumeTrue("Turn airplane mode on first", Global.getInt(app.contentResolver, Global.AIRPLANE_MODE_ON, 0) == 1)
        tap("Add your first item")
        tap("Take photo") // In the closet: opens the camera.
        await(hasText("Lay items flat", substring = true))
        await(hasText("Take photo") and isEnabled())
        rule.onNode(hasText("Take photo") and isEnabled()).performClick()
        await(hasTestTag("crop-editor"))
        rule.onNode(hasText("Name") and hasSetTextAction()).performScrollTo().performTextInput("Camera shirt")
        await(hasText("Save item") and isEnabled())
        tap("Save item")
        rule.waitUntil(WAIT) { runBlocking { repository.current().garments.size } == 1 }

        val saved = runBlocking { repository.current().garments.single() }
        assertEquals("Camera shirt", saved.name)
        assertTrue(repository.images.file(ImageRef(ImageKind.ORIGINAL, saved.originalFile)).length() > 0)
        assertTrue(repository.images.file(ImageRef(ImageKind.CROP, saved.cropFile)).length() > 0)
    }

    @Test fun nameSaveReopenAndEditAnOutfit() {
        runBlocking { repository.restore(repository.previewRestore(app.container.openDemo()), RestorePolicy.KEEP_MINE) }
        await(hasText("75 combinations"))
        tap("Save")
        await(hasText("Outfit name"))
        rule.onNode(hasText("Outfit name") and SemanticsMatcher.keyIsDefined(SemanticsActions.SetText)).performTextInput("Office")
        rule.onAllNodesWithText("Save outfit").onLast().performClick()
        rule.waitUntil(WAIT) { runBlocking { repository.current().outfits.any { it.name == "Office" } } }

        rule.activityRule.scenario.recreate()
        tap("Outfits")
        await(hasText("Office"))
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Office"))
        rule.onAllNodesWithText("Edit").onFirst().performClick()
        await(hasText("Stop editing"))
        val editing = app.container.preferences.mirror.editingOutfitId!!
        val before = pieces(editing)
        rule.onNodeWithTag("strip-BOTTOM").assertExists()
        tap("Trousers")
        await(hasContentDescription("Next trousers"))
        rule.onNodeWithContentDescription("Next trousers").performClick()
        await(hasTestTag("strip-BOTTOM") and hasStateDescription("2 of 5"))
        tap("Save")
        tap("Update outfit")
        rule.waitUntil(WAIT) { pieces(editing) != before }
        assertEquals(before.size, pieces(editing).size)
    }

    /** Uses a plain file where an owner would use Android's file picker. */
    @Test fun backUpToAFileClearRestoreAndEdit() {
        runBlocking { repository.restore(repository.previewRestore(app.container.openDemo()), RestorePolicy.KEEP_MINE) }
        val before = runBlocking { repository.current() }
        val file = File(app.cacheDir, "device-test-backup.zip")
        val backup = BackupViewModel(app.container, app.contentResolver)
        fun waitFor(done: (BackupUi) -> Boolean) = rule.waitUntil(WAIT) {
            (backup.ui.value as? BackupUi.Failed)?.let { throw AssertionError(it.text) }
            done(backup.ui.value)
        }
        backup.export(Uri.fromFile(file))
        waitFor { it is BackupUi.Done }

        runBlocking { repository.edit("clear") { WardrobeSnapshot(it.categories) } }
        backup.preview(Uri.fromFile(file))
        waitFor { it is BackupUi.Preview }
        assertEquals(0, runBlocking { repository.current().garments.size })
        backup.restore(RestorePolicy.KEEP_MINE)
        waitFor { it is BackupUi.Done }
        val after = runBlocking { repository.current() }
        assertEquals(before.garments.toSet(), after.garments.toSet())
        assertEquals(before.outfitItems.toSet(), after.outfitItems.toSet())
        await(hasText("75 combinations"))

        val outfit = after.outfits.first()
        val changed = after.itemsOf(outfit.id).map { if (it.slot == Slot.BOTTOM) "demo-trousers-5" else it.garmentId }
        runBlocking { repository.edit("change trousers") { Edits.saveOutfit(it, outfit.id, outfit.name, changed, 1) } }
        assertEquals(changed.toSet(), pieces(outfit.id).toSet())
        file.delete()
    }

    /** The real networks, loaded from the installed app on this processor. */
    @Test fun theAutomaticPhotoToolsRunOnThisDevice() {
        val photo = Bitmap.createBitmap(900, 900, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(photo).apply { drawColor(0xFFE4DFD3.toInt()) }
        fun shape(colour: Long, vararg xy: Float) = canvas.drawPath(
            Path().apply { moveTo(xy[0], xy[1]); for (i in 2 until xy.size step 2) lineTo(xy[i], xy[i + 1]); close() },
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour.toInt() },
        )
        shape(0xFF8C2233, 150f, 80f, 200f, 105f, 250f, 80f, 310f, 105f, 390f, 220f, 330f, 260f, 295f, 215f, 295f, 430f, 105f, 430f, 105f, 215f, 70f, 260f, 10f, 220f, 90f, 105f)
        shape(0xFF27375F, 560f, 80f, 780f, 80f, 810f, 480f, 700f, 480f, 672f, 190f, 640f, 480f, 530f, 480f)
        val finder = app.container.finder
        val start = SystemClock.elapsedRealtime()
        val legs = finder.findAt(photo, Seed(0.75f, 0.15f))
        println("WARDROBE first tap ${SystemClock.elapsedRealtime() - start} ms, works=${finder.works}")
        assertEquals(true, finder.works)
        assertTrue("$legs", legs != null && abs(legs.crop.left - 0.585f) < 0.03f && abs(legs.crop.bottom - 0.54f) < 0.03f)
        val cut = repository.photos.crop(photo, legs!!.crop, hideBackground = true, seeds = legs.seeds)
        assertEquals(Backdrop.HIDDEN_BY_SHAPE, cut.backdrop)
        val between = cut.bitmap.getPixel(cut.bitmap.width / 2, cut.bitmap.height * 8 / 10) ushr 24
        assertTrue("backdrop between the legs: $between", between < 60)
        finder.release()
    }

    /** Pass `-e groupPhoto /data/local/tmp/photo.jpg` to run the whole flow on a photo of your own choosing. */
    @Test fun aGroupPhotoGoesFromFileToCloset() {
        val source = InstrumentationRegistry.getArguments().getString("groupPhoto")
        assumeTrue("No group photo given", source != null)
        val add = AddViewModel(repository, app.container.finder, app.contentResolver, SavedStateHandle())
        val start = SystemClock.elapsedRealtime()
        InstrumentationRegistry.getInstrumentation().runOnMainSync { add.fromCapture(File(source!!).copyTo(add.newCaptureFile(), overwrite = true)) }
        rule.waitUntil(WAIT) { add.ui.value.note != null }
        val drafts = add.ui.value.session!!.drafts
        println("WARDROBE ${add.ui.value.note} ${SystemClock.elapsedRealtime() - start} ms ${drafts.map { it.categoryId to it.guess }}")
        assertTrue(add.ui.value.note!!, drafts.all { it.seeds.isNotEmpty() })
        var saved = 0
        InstrumentationRegistry.getInstrumentation().runOnMainSync { add.save { saved = it } }
        rule.waitUntil(WAIT) { saved == drafts.size }
        assertEquals(1, runBlocking { repository.current() }.garments.map { it.originalFile }.toSet().size)
    }

    private fun pieces(outfit: String) = runBlocking { repository.current().itemsOf(outfit).map { it.garmentId } }

    private companion object {
        /** An emulator without hardware help runs the networks hundreds of times slower than a phone: pass `-e waitSeconds 1500`. */
        val WAIT = (InstrumentationRegistry.getArguments().getString("waitSeconds")?.toLong() ?: 90) * 1000
    }
}
