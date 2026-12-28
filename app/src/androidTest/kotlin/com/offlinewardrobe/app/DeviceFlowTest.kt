package com.offlinewardrobe.app

import android.Manifest
import android.net.Uri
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
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.offlinewardrobe.app.data.Settings
import com.offlinewardrobe.app.ui.BackupUi
import com.offlinewardrobe.app.ui.BackupViewModel
import com.offlinewardrobe.core.Edits
import com.offlinewardrobe.core.ImageKind
import com.offlinewardrobe.core.ImageRef
import com.offlinewardrobe.core.MirrorState
import com.offlinewardrobe.core.RestorePolicy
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

    private fun pieces(outfit: String) = runBlocking { repository.current().itemsOf(outfit).map { it.garmentId } }

    private companion object { const val WAIT = 90_000L }
}
