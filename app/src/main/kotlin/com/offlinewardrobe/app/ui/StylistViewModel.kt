package com.offlinewardrobe.app.ui

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.offlinewardrobe.app.AppContainer
import com.offlinewardrobe.core.ApprovedPhotos
import com.offlinewardrobe.core.ApprovedTransfer
import com.offlinewardrobe.core.CallLedger
import com.offlinewardrobe.core.Combination
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.LocalFakeStylingService
import com.offlinewardrobe.core.PreparedSuggest
import com.offlinewardrobe.core.StylingResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StylistUi(
    val busy: Boolean = false,
    val answers: List<Pair<Combination, String>>? = null,
    val picture: Bitmap? = null,
    val problem: String? = null,
    val counts: CallLedger.Counts = CallLedger.Counts(),
    val mode: LocalFakeStylingService.Mode = LocalFakeStylingService.Mode.ANSWER,
)

class StylistViewModel(private val app: AppContainer) : ViewModel() {
    private val _ui = MutableStateFlow(StylistUi(counts = app.ledger.counts, mode = app.styling.mode))
    val ui: StateFlow<StylistUi> = _ui.asStateFlow()

    fun setMode(mode: LocalFakeStylingService.Mode) {
        app.styling.mode = mode
        _ui.update { it.copy(mode = mode) }
    }

    /** Called only by the approve button, with the exact text on screen. */
    fun approveTags(prepared: PreparedSuggest, shown: String) = run {
        when (val result = app.styling.suggest(ApprovedTransfer.byOwner(prepared, shown))) {
            is StylingResult.Unavailable -> it.copy(answers = null, problem = "${result.reason} Offline ideas still work.")
            is StylingResult.Success -> prepared.resolve(result.response).let { ideas ->
                if (ideas.isEmpty()) it.copy(answers = null, problem = "The answer did not match your clothes, so it was ignored. Offline ideas still work.")
                else it.copy(answers = ideas, problem = null)
            }
        }
    }

    /** Called only by the approve button, with the photos on screen. */
    fun approvePhotos(shown: List<Garment>) = run {
        app.photoPreview.preview(ApprovedPhotos.byOwner(shown)).fold(
            { picture -> it.copy(picture = picture, problem = null) },
            { _ -> it.copy(picture = null, problem = "The picture could not be made. Your wardrobe has not changed.") },
        )
    }

    fun clear() = _ui.update { it.copy(answers = null, picture = null, problem = null) }

    private fun run(block: suspend (StylistUi) -> StylistUi) {
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            val next = block(_ui.value)
            _ui.value = next.copy(busy = false, counts = app.ledger.counts)
        }
    }
}
