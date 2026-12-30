package com.offlinewardrobe.app.ui

import android.net.TrafficStats
import android.net.Uri
import android.os.Process
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.offlinewardrobe.app.data.MotionChoice
import com.offlinewardrobe.app.data.Settings
import com.offlinewardrobe.core.LocalFakeStylingService
import com.offlinewardrobe.core.RestorePolicy
import com.offlinewardrobe.core.RestorePreview
import com.offlinewardrobe.core.RestoreStatus
import com.offlinewardrobe.core.Silhouette
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

@Composable
fun MoreScreen(vm: WardrobeViewModel, stylist: StylistViewModel, stylistUi: StylistUi, settings: Settings, imageBytes: Long?, undoLabel: String?, onBackup: () -> Unit, onOutline: () -> Unit, onSweep: () -> Unit) {
    val context = LocalContext.current
    var camera by remember { mutableStateOf(hasCamera(context)) }
    LifecycleResumeEffect(Unit) { camera = hasCamera(context); onPauseOrDispose {} }
    Column(Modifier.fillMaxSize()) {
        ScreenBar("More") { UndoButton(undoLabel, vm::undo) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Section("Your data") {
                MenuRow("Backup and restore", "Save a ZIP with your items and photos, or preview one", onBackup)
                MenuRow("Body outline", "Shoulders, waist, hips and leg length on screen", onOutline)
                Text("Photos use ${imageBytes?.let { Formatter.formatShortFileSize(context, it) } ?: "…"} on this phone.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onSweep) { Text("Clean up unused photos") }
                Text("Unused photos wait 7 days in a holding folder before they are deleted.", style = MaterialTheme.typography.bodySmall)
            }
            Section("Movement") {
                ChipChoice(MotionChoice.entries, { it == settings.motion }, { it.label }) { choice -> vm.updateSettings { it.copy(motion = choice) } }
                Text("Reduced makes pieces switch at once instead of sliding.", style = MaterialTheme.typography.bodySmall)
            }
            Section("Permissions") {
                Text("Camera: ${if (camera) "allowed" else "not allowed. You can still choose photos."}")
                if (!camera) TextButton({ openAppSettings(context) }) { Text("Open Android settings") }
                Text("Photos: not needed. Android's picker shares only what you choose.")
                Text("Internet: never requested. This app cannot open a connection.")
            }
            Section("Online calls and cost") {
                val sent = TrafficStats.getUidTxBytes(Process.myUid())
                Text("Online calls: ${stylistUi.counts.external}. Simulated calls: ${stylistUi.counts.simulated}. Cost: 0.")
                Text(if (sent < 0) "This phone does not report network use per app." else "Network data sent by this app since the phone started: $sent bytes.")
                Text("Simulated stylist: how it should behave", style = MaterialTheme.typography.titleSmall)
                ChipChoice(LocalFakeStylingService.Mode.entries, { it == stylistUi.mode }, { it.label }, stylist::setMode)
            }
            Section("Automatic photo tools") {
                Text("Finding clothes, naming them and removing backgrounds all run on this phone. Your photos are not sent anywhere or used for training.")
                Text("Built with Google's MediaPipe Magic Touch and MobileNetV3 (Apache 2.0), Open Images labels (CC BY 4.0) and Microsoft's ONNX Runtime (MIT).", style = MaterialTheme.typography.bodySmall)
            }
            Section("What this app can't do") {
                Text("It does not know your size and never predicts whether something fits.")
                Text("Colours are estimates. Light, shade and cameras change them, so confirm the ones that matter.")
                Text("Ideas come from fixed colour and tag rules, not from a trained model or fashion expert.")
                Text("It can miss or misname clothes in a photo, mostly when they overlap or the background is busy. You check each one before it is saved.")
                Text("It can't recognise ethnic wear, so choose that category yourself.")
            }
        }
    }
}

@Composable
fun OutlineScreen(silhouette: Silhouette, onChange: ((Silhouette) -> Silhouette) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        ScreenBar("Body outline", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Optional. The outline only decides where pictures sit in the mirror. It is not your measurements and says nothing about fit.", style = MaterialTheme.typography.bodyMedium)
            val fill = if (silhouette.visible) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant
            Canvas(Modifier.fillMaxWidth().height(280.dp).semantics { contentDescription = "Preview of the body outline" }) {
                drawPath(outlinePath(silhouette, size.width / 2, size.height).asComposePath(), fill)
            }
            SwitchRow("Show outline in the mirror", silhouette.visible) { on -> onChange { it.copy(visible = on) } }
            @Composable
            fun part(label: String, value: Float, change: (Silhouette, Float) -> Silhouette) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Slider(value, { v -> onChange { change(it, v) } }, Modifier.semantics { contentDescription = label; stateDescription = "${(value * 100).toInt()} percent" })
            }
            part("Shoulders", silhouette.shoulders) { s, v -> s.copy(shoulders = v) }
            part("Waist", silhouette.waist) { s, v -> s.copy(waist = v) }
            part("Hips", silhouette.hips) { s, v -> s.copy(hips = v) }
            part("Leg length", silhouette.legs) { s, v -> s.copy(legs = v) }
            TextButton({ onChange { Silhouette() } }) { Text("Reset outline") }
        }
    }
}

@Composable
fun BackupScreen(vm: BackupViewModel, ui: BackupUi, itemCount: Int, undoLabel: String?, onUndo: () -> Unit, onMessage: (String) -> Unit, onDemoAdded: () -> Unit, onBack: () -> Unit) {
    LaunchedEffect(ui) { if (ui is BackupUi.DemoAdded) { vm.close(); onDemoAdded() } }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? -> uri?.let(vm::export) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let(vm::preview) }
    Column(Modifier.fillMaxSize()) {
        ScreenBar(if (ui is BackupUi.Preview && ui.demo) "Demo wardrobe" else "Backup and restore", { vm.close(); onBack() }) { UndoButton(undoLabel, onUndo) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (ui) {
                is BackupUi.Working -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(); Text(ui.text)
                }
                is BackupUi.Preview -> RestorePreviewBody(ui.pending.preview, onRestore = vm::restore, onCancel = { vm.close(); if (ui.demo) onBack() }, demo = ui.demo)
                else -> {
                    if (ui is BackupUi.Done) Notice(ui.text)
                    if (ui is BackupUi.Failed) Notice(ui.text, warning = true)
                    Section("Make a backup") {
                        Text("One ZIP with backup.json and every photo, for all $itemCount items. You choose where it goes.")
                        Text("The file is not encrypted and includes your original photos, which can hold the time and place they were taken.", style = MaterialTheme.typography.bodySmall)
                        Button({ create.launchOr("wardrobe-${LocalDate.now()}.zip", onMessage) }, Modifier.fillMaxWidth(), enabled = itemCount > 0) { Text("Save backup file") }
                    }
                    Section("Restore") {
                        Text("You see what a file contains before anything changes. Restoring never deletes items on this phone.")
                        OutlinedButton({ open.launchOr(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"), onMessage) }, Modifier.fillMaxWidth()) { Text("Choose a backup file") }
                    }
                    Section("Demo wardrobe") {
                        Text("Drawn sample clothes: 5 shirts, 5 trousers, 3 footwear and some extras. No real photos.")
                        OutlinedButton(vm::previewDemo, Modifier.fillMaxWidth()) { Text("Preview the demo") }
                    }
                }
            }
        }
    }
}

@Composable
fun RestorePreviewBody(preview: RestorePreview, onRestore: (RestorePolicy) -> Unit, onCancel: () -> Unit, demo: Boolean = false) {
    Section(if (demo) "Not added yet" else "Restore preview") {
        if (demo) Text("These are drawn sample clothes. Tap the button to add them. You can undo it until you close the app.")
        else Text("Made ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(preview.createdAt))}. Nothing has changed yet.")
        fun counts(lines: List<com.offlinewardrobe.core.RestoreLine>) =
            "${preview.count(lines, RestoreStatus.NEW)} new, ${preview.count(lines, RestoreStatus.CHANGED)} different, ${preview.count(lines, RestoreStatus.SAME)} already here"
        Text("Items: ${counts(preview.garments)}")
        Text("Outfits: ${counts(preview.outfits)}")
        Text("Calendar entries to add: ${preview.newWearEvents}")
        if (preview.untouched > 0) Text("${preview.untouched} items on this phone are not in the file and will stay.")
        preview.problems.forEach { Notice(it, warning = true) }
        if (!preview.hasNew && !preview.hasChanges) Notice("Everything in this file is already on your phone.")
        if (preview.hasNew) Button({ onRestore(RestorePolicy.KEEP_MINE) }, Modifier.fillMaxWidth()) { Text(if (demo) "Add demo wardrobe" else "Add new items only") }
        if (preview.hasChanges) {
            OutlinedButton({ onRestore(RestorePolicy.USE_BACKUP) }, Modifier.fillMaxWidth()) { Text("Add new and replace different") }
            Text("Replacing uses the file's version of everything marked \"Different\". You can undo it until you close the app.", style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onCancel, Modifier.fillMaxWidth()) { Text("Cancel") }
    }
    if (preview.garments.isNotEmpty()) Section("Items in this file") {
        preview.garments.take(200).forEach { line ->
            Row {
                Text(line.name, Modifier.weight(1f))
                Text(when (line.status) { RestoreStatus.NEW -> "New"; RestoreStatus.CHANGED -> "Different"; RestoreStatus.SAME -> "Already here" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (preview.garments.size > 200) Text("and ${preview.garments.size - 200} more")
    }
}
