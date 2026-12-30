package com.offlinewardrobe.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.offlinewardrobe.app.R
import java.io.File

fun hasCamera(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

fun openAppSettings(context: Context) = context.startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
)

@Composable
fun CaptureScreen(itemCount: Int, newFile: () -> File, onPhoto: (File) -> Unit, onGallery: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(hasCamera(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; asked = true }
    // The owner may change the permission in Settings and come back.
    LifecycleResumeEffect(Unit) { allowed = hasCamera(context); onPauseOrDispose {} }
    LaunchedEffect(Unit) { if (!allowed && !asked) ask.launch(Manifest.permission.CAMERA) }

    Column(Modifier.fillMaxSize()) {
        ScreenBar("Take a photo", onBack)
        if (allowed) CameraView(newFile, onPhoto, onGallery) else CameraDenied(itemCount, onGallery, { ask.launch(Manifest.permission.CAMERA) }) { openAppSettings(context) }
    }
}

@Composable
fun CameraDenied(itemCount: Int, onGallery: () -> Unit, onAsk: () -> Unit, onSettings: () -> Unit) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Notice("Camera access is off, so this app can't take photos. Your $itemCount saved items are unchanged and everything else still works.", warning = true)
        Button(onGallery, Modifier.fillMaxWidth()) { Text("Choose a photo instead") }
        OutlinedButton(onAsk, Modifier.fillMaxWidth()) { Text("Ask for camera access again") }
        TextButton(onSettings, Modifier.fillMaxWidth()) { Text("Open Android settings") }
        Text("Choosing a photo needs no permission: Android shows its own picker and shares only what you pick.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CameraView(newFile: () -> File, onPhoto: (File) -> Unit, onGallery: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var problem by remember { mutableStateOf<String?>(null) }
    var taking by remember { mutableStateOf(false) }
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE)
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
        }
    }
    DisposableEffect(owner) {
        controller.bindToLifecycle(owner)
        controller.initializationFuture.addListener({
            val usable = try { controller.initializationFuture.get(); controller.hasCamera(controller.cameraSelector) } catch (_: Exception) { false }
            if (!usable) problem = "This phone's camera is not available. You can choose a photo instead."
        }, ContextCompat.getMainExecutor(context))
        onDispose { controller.unbind() }
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView({ PreviewView(it).apply { this.controller = controller; contentDescription = "Camera view" } }, Modifier.fillMaxSize())
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            problem?.let { Notice(it, warning = true) }
            Text("Lay items flat on a plain surface that contrasts with them. Several items are fine: leave a gap between them.", style = MaterialTheme.typography.bodyMedium)
            Button(
                {
                    taking = true
                    val file = newFile()
                    controller.takePicture(
                        ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(context),
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(results: ImageCapture.OutputFileResults) { taking = false; onPhoto(file) }
                            override fun onError(e: ImageCaptureException) {
                                taking = false
                                file.delete()
                                problem = "The photo was not taken. Your saved items have not changed. Try again."
                            }
                        },
                    )
                },
                Modifier.fillMaxWidth(), enabled = !taking && problem?.startsWith("This phone") != true,
            ) { IconLabel(R.drawable.ic_camera, if (taking) "Taking photo…" else "Take photo") }
            TextButton(onGallery, Modifier.fillMaxWidth()) { Text("Choose a photo instead") }
        }
    }
}
