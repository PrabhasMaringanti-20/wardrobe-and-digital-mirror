package com.offlinewardrobe.app.ui

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.offlinewardrobe.app.AppContainer
import com.offlinewardrobe.app.BuildConfig
import com.offlinewardrobe.app.data.WardrobeRepository
import com.offlinewardrobe.core.RestorePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

sealed interface BackupUi {
    data object Idle : BackupUi
    data class Working(val text: String) : BackupUi
    data class Preview(val pending: WardrobeRepository.PendingRestore, val demo: Boolean = false) : BackupUi
    /** The demo is in. The screen closes and shows the mirror. */
    data object DemoAdded : BackupUi
    data class Done(val text: String) : BackupUi
    data class Failed(val text: String) : BackupUi
}

class BackupViewModel(private val app: AppContainer, private val resolver: ContentResolver) : ViewModel() {
    private val _ui = MutableStateFlow<BackupUi>(BackupUi.Idle)
    val ui: StateFlow<BackupUi> = _ui.asStateFlow()

    /** Writes the backup, then reads it back and checks every photo before reporting success. */
    fun export(uri: Uri) = work("Writing backup…", "No backup was made.") {
        val exported = (resolver.openOutputStream(uri, "wt") ?: throw IOException("That location can't be written to.")).use {
            app.repository.export(it, app.preferences.settings.value.silhouette, BuildConfig.VERSION_NAME)
        }
        val written = exported.manifest
        _ui.value = BackupUi.Working("Checking backup…")
        val check = app.repository.previewRestore(open(uri))
        val intact = check.preview.problems.isEmpty() && check.staged.images.size == written.images.size
        check.staged.discard()
        if (!intact) throw IOException("The file was written but did not read back correctly. Try another location.")
        BackupUi.Done("Backup saved and checked: ${written.wardrobe.garments.size} items, ${written.wardrobe.outfits.size} outfits, ${written.images.size} image files." +
            if (exported.leftOut.isEmpty()) "" else " Left out because their photos are missing: ${exported.leftOut.joinToString()}.")
    }

    fun preview(uri: Uri) = work("Checking backup…", UNCHANGED) { BackupUi.Preview(app.repository.previewRestore(open(uri))) }

    fun previewDemo() = work("Opening demo…", UNCHANGED) { BackupUi.Preview(app.repository.previewRestore(app.openDemo()), demo = true) }

    fun restore(policy: RestorePolicy) {
        val shown = _ui.value as? BackupUi.Preview ?: return
        val pending = shown.pending
        work(if (shown.demo) "Adding demo…" else "Restoring…", UNCHANGED) {
            app.repository.restore(pending, policy)
            if (policy == RestorePolicy.USE_BACKUP) {
                pending.staged.manifest.silhouette?.let { s -> app.preferences.update { it.copy(silhouette = s) } }
            }
            if (shown.demo) BackupUi.DemoAdded else BackupUi.Done("Restore finished. Use undo at the top if you change your mind.")
        }
    }

    fun close() {
        (_ui.value as? BackupUi.Preview)?.pending?.staged?.let { app.scope.launch(Dispatchers.IO) { it.discard() } }
        _ui.value = BackupUi.Idle
    }

    private fun open(uri: Uri): InputStream = resolver.openInputStream(uri) ?: throw FileNotFoundException("That file could not be opened.")

    private fun work(start: String, onFailure: String, block: suspend () -> BackupUi) {
        if (_ui.value is BackupUi.Working) return
        _ui.value = BackupUi.Working(start)
        viewModelScope.launch {
            _ui.value = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { // File providers throw many types; every one must end in a message, not a crash.
                BackupUi.Failed("${e.message ?: "Something went wrong."} $onFailure")
            }
        }
    }

    private companion object {
        const val UNCHANGED = "Your wardrobe has not changed."
    }
}
