package com.offlinewardrobe.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.offlinewardrobe.app.data.MotionChoice
import com.offlinewardrobe.app.data.Settings
import com.offlinewardrobe.core.Categories
import com.offlinewardrobe.core.Edits
import com.offlinewardrobe.core.MirrorState
import com.offlinewardrobe.core.WardrobeSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the real activity the way an owner would. Runs on the JVM and on a device. See DeviceFlowTest for the rest. */
@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    private companion object { const val WAIT = 90_000L } // Software-emulated phones are slow.
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app: WardrobeApp = ApplicationProvider.getApplicationContext()
    private val repository get() = app.container.repository

    @Before fun startEmpty() {
        runBlocking { repository.edit("reset") { WardrobeSnapshot(it.categories) } }
        app.container.preferences.update { Settings() }
        app.container.preferences.mirror = MirrorState()
        await(hasText("Your mirror is empty"))
    }

    private fun await(matcher: SemanticsMatcher) = rule.waitUntil(WAIT) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    private fun tap(text: String) {
        await(hasText(text))
        val node = rule.onAllNodesWithText(text).onFirst()
        try { node.performScrollTo() } catch (_: AssertionError) { /* Not in a scrolling page. */ }
        node.performClick()
    }
    private fun tab(name: String) = tap(name)

    private fun loadDemo() {
        tap("Add sample clothes")
        await(hasText("75 combinations"))
    }

    @Test fun demoShows75ThenOneDirtyShirtShows60ThenUndo() {
        loadDemo()
        await(hasText("5 tops × 5 trousers × 3 footwear"))
        tab("Closet")
        val button = hasContentDescription("Move Maroon polo to laundry")
        await(hasTestTag("closet"))
        rule.onNodeWithTag("closet").performScrollToNode(button)
        rule.onNode(button).performClick()
        await(hasText("19 items · 1 in laundry"))
        tab("Mirror")
        await(hasText("60 combinations"))
        await(hasText("4 tops × 5 trousers × 3 footwear · 1 in laundry"))
        rule.onNodeWithContentDescription("Undo: Maroon polo moved to laundry").performClick()
        await(hasText("75 combinations"))
    }

    /** An owner had an item or two, saw 0, and could not tell why or what to do. */
    @Test fun zeroCombinationsSaysWhatIsMissingAndSamplesComeAndGoInOneTap() {
        loadDemo()
        val shirt = runBlocking { repository.current().garments.first { it.categoryId == Categories.SHIRTS } }.copy(id = "mine", name = "My shirt")
        runBlocking { repository.edit("one shirt") { Edits.putGarments(WardrobeSnapshot(it.categories), listOf(shirt), 1) } }
        await(hasText("0 combinations"))
        await(hasText("Still missing: trousers, footwear.", substring = true))
        tap("Add sample clothes")
        await(hasText("90 combinations")) // Six tops now: the owner's shirt stays.
        tab("More")
        tap("Remove sample clothes")
        rule.waitUntil(WAIT) { runBlocking { repository.current().garments.map { it.id } } == listOf("mine") }
        tab("Mirror")
        await(hasText("0 combinations"))
    }

    @Test fun swipingSnapsToTheNextPieceAndALockHoldsIt() {
        loadDemo()
        for (motion in listOf(MotionChoice.FULL, MotionChoice.REDUCED)) {
            app.container.preferences.update { it.copy(motion = motion) }
            rule.waitForIdle()
            val top = rule.onNodeWithTag("strip-TOP")
            val before = position()
            top.performTouchInput { swipeLeft() }
            await(hasTestTag("strip-TOP") and hasStateDescription("${before + 1} of 5"))
            rule.onNode(hasContentDescription("Lock shirt", substring = true)).performClick()
            await(hasTestTag("strip-TOP") and hasStateDescription("${before + 1} of 5, locked"))
            top.performTouchInput { swipeLeft() }
            rule.waitForIdle()
            assertEquals(before + 1, position())
            rule.onNodeWithContentDescription("Next shirt").assertIsNotEnabled()
            rule.onNode(hasContentDescription("Lock shirt", substring = true)).performClick()
        }
    }

    private fun position(): Int = rule.onNodeWithTag("strip-TOP").fetchSemanticsNode()
        .config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription].substringBefore(' ').toInt()

    @Test fun nothingIsSentUntilTheOwnerApproves() {
        loadDemo()
        tap("Ideas")
        await(hasText("75 base combinations"))
        rule.onNodeWithTag("ideas").performScrollToNode(hasText("Ask the simulated stylist"))
        tap("Ask the simulated stylist")
        await(hasText("Check before sending"))
        assertEquals(0, app.container.ledger.counts.simulated)
        await(hasTestTag("payload"))
        rule.onNodeWithText("Approve and ask").performScrollTo().performClick()
        await(hasText("Simulated answer"))
        assertEquals(1, app.container.ledger.counts.simulated)
        assertEquals(0, app.container.ledger.counts.external)
    }

    @Test fun theInstalledAppHoldsNoNetworkOrPhotoPermission() {
        val requested = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toList()
        assertTrue(Manifest.permission.CAMERA in requested)
        val banned = listOf("INTERNET", "ACCESS_NETWORK_STATE", "READ_MEDIA_IMAGES", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE")
        assertFalse(requested.toString(), requested.any { p -> banned.any { p.endsWith(".$it") } })
    }

    @Test fun plannerFillsFiveDays() {
        loadDemo()
        tab("Plan")
        tap("Fill empty days for me")
        rule.waitUntil(WAIT) { runBlocking { repository.current().wearEvents.size } == 5 }
        assertEquals(5, runBlocking { repository.current().wearEvents.mapNotNull { it.outfitId }.toSet().size })
    }
}
