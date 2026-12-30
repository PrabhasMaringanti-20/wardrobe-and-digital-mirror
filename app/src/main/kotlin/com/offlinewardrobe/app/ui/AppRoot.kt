package com.offlinewardrobe.app.ui

import android.content.Context
import android.provider.Settings.Global
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.offlinewardrobe.app.AppContainer
import com.offlinewardrobe.app.R
import com.offlinewardrobe.app.data.MotionChoice
import com.offlinewardrobe.core.Outfit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Tab(val route: String, val label: String, val icon: Int) {
    MIRROR("mirror", "Mirror", R.drawable.ic_mirror),
    CLOSET("closet", "Closet", R.drawable.ic_closet),
    OUTFITS("outfits", "Outfits", R.drawable.ic_outfits),
    PLAN("plan", "Plan", R.drawable.ic_plan),
    MORE("more", "More", R.drawable.ic_more),
}

private fun systemReducesMotion(context: Context) = Global.getFloat(context.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

private fun NavHostController.toTab(route: String) = navigate(route) {
    popUpTo(Tab.MIRROR.route) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
fun AppRoot(app: AppContainer, vm: WardrobeViewModel, add: AddViewModel, backup: BackupViewModel, stylist: StylistViewModel) {
    val context = LocalContext.current
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val mirrorUi by vm.mirrorUi.collectAsStateWithLifecycle()
    val undoLabel by vm.undoLabel.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val stylistUi by stylist.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val crops = remember { CropImages(app.repository.images) }

    var systemReduced by remember { mutableStateOf(systemReducesMotion(context)) }
    LifecycleResumeEffect(Unit) { systemReduced = systemReducesMotion(context); onPauseOrDispose {} }
    val reduced = when (settings.motion) {
        MotionChoice.SYSTEM -> systemReduced
        MotionChoice.REDUCED -> true
        MotionChoice.FULL -> false
    }

    LaunchedEffect(Unit) {
        // The newest message replaces an older one, so Undo always refers to the latest change.
        vm.messages.collectLatest { message ->
            val result = snackbar.showSnackbar(message.text, if (message.canUndo) "Undo" else null, duration = if (message.canUndo) SnackbarDuration.Long else SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) vm.undo()
        }
    }

    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) { add.fromGallery(uri); nav.navigate("crop") { popUpTo("camera") { inclusive = true } } }
    }
    val pick = { gallery.launchOr(PickVisualMediaRequest(PickVisualMedia.ImageOnly), vm::say) }
    val camera = { nav.navigate("camera") { launchSingleTop = true } }
    val samples = { vm.addSamples(); nav.toTab(Tab.MIRROR.route) }
    val samplePhoto = { add.fromSample(app::openSamplePhoto); nav.navigate("crop") }
    val edit: (Outfit) -> Unit = { vm.openOutfit(it); nav.toTab(Tab.MIRROR.route) }

    CompositionLocalProvider(LocalReducedMotion provides reduced, LocalCrops provides crops) {
        val entry by nav.currentBackStackEntryAsState()
        val route = entry?.destination?.route
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (route == null || Tab.entries.any { it.route == route }) NavigationBar {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            route == tab.route, { nav.toTab(tab.route) }, { Icon(tab.icon, null) },
                            label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            },
        ) { padding ->
            val ui = mirrorUi
            if (ui == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                return@Scaffold
            }
            NavHost(
                nav, Tab.MIRROR.route, Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
                enterTransition = { if (reduced) EnterTransition.None else fadeIn(tween(160)) },
                exitTransition = { if (reduced) ExitTransition.None else fadeOut(tween(120)) },
            ) {
                composable(Tab.MIRROR.route) {
                    MirrorScreen(vm, ui, settings.silhouette, undoLabel, { nav.navigate("ideas") }, { nav.toTab(Tab.CLOSET.route) }, samples)
                }
                composable(Tab.CLOSET.route) {
                    ClosetScreen(vm, ui.wardrobe, undoLabel, { nav.navigate("garment/${it.id}") }, camera, pick, samples, samplePhoto)
                }
                composable(Tab.OUTFITS.route) { OutfitsScreen(vm, ui.wardrobe, today, undoLabel, edit) { nav.toTab(Tab.MIRROR.route) } }
                composable(Tab.PLAN.route) { PlannerScreen(vm, ui.wardrobe, today, undoLabel, edit) }
                composable(Tab.MORE.route) {
                    val hasSamples by produceState(false, ui.wardrobe.garments) { value = withContext(Dispatchers.IO) { vm.hasSamples(ui.wardrobe) } }
                    val bytes by produceState<Long?>(null, ui.wardrobe.garments) { value = withContext(Dispatchers.IO) { app.repository.images.totalBytes() } }
                    MoreScreen(vm, stylist, stylistUi, settings, bytes, undoLabel, { nav.navigate("backup") }, { nav.navigate("outline") }, hasSamples, samples, samplePhoto) {
                        scope.launch {
                            val report = app.repository.sweep()
                            vm.say(if (report.quarantined == 0) "No unused photos to clean up" else "Set aside ${report.quarantined} unused photos for 7 days")
                        }
                    }
                }
                composable("ideas") {
                    val ideas by vm.ideas.collectAsStateWithLifecycle()
                    IdeasScreen(vm, ideas, ui, settings, { vm.show(it); nav.popBackStack(Tab.MIRROR.route, false) }, { nav.navigate("stylist") }, nav::popBackStack)
                }
                composable("stylist") {
                    StylistScreen(stylist, stylistUi, ui, { vm.show(it); nav.popBackStack(Tab.MIRROR.route, false) }) { stylist.clear(); nav.popBackStack() }
                }
                composable("garment/{id}") { back ->
                    val garment = ui.wardrobe.garments.firstOrNull { it.id == back.arguments?.getString("id") }
                    if (garment != null) GarmentScreen(vm, garment, ui.wardrobe, { nav.popBackStack() }) { another ->
                        add.fromGarment(garment, another)
                        nav.navigate("crop")
                    }
                }
                composable("camera") {
                    CaptureScreen(ui.wardrobe.garments.size, add::newCaptureFile, { add.fromCapture(it); nav.navigate("crop") { popUpTo("camera") { inclusive = true } } }, pick) { nav.popBackStack() }
                }
                composable("crop") {
                    val addUi by add.ui.collectAsStateWithLifecycle()
                    CropScreen(add, addUi, { count -> nav.popBackStack("crop", true); vm.saved(count) }) { nav.popBackStack() }
                }
                composable("backup") {
                    val backupUi by backup.ui.collectAsStateWithLifecycle()
                    BackupScreen(backup, backupUi, ui.wardrobe.garments.size, undoLabel, vm::undo, vm::say) { nav.popBackStack() }
                }
                composable("outline") {
                    OutlineScreen(settings.silhouette, { change -> vm.updateSettings { it.copy(silhouette = change(it.silhouette)) } }) { nav.popBackStack() }
                }
            }
        }
    }
}
