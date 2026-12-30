package com.offlinewardrobe.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.offlinewardrobe.app.R
import com.offlinewardrobe.app.data.Backdrop
import com.offlinewardrobe.app.data.GarmentDraft
import com.offlinewardrobe.core.Categories
import com.offlinewardrobe.core.CropRect

@Composable
fun CropScreen(vm: AddViewModel, ui: AddUi, onSaved: (Int) -> Unit, onClose: () -> Unit) {
    var leaving by rememberSaveable { mutableStateOf(false) }
    val close = { vm.cancel(); onClose() }
    val session = ui.session
    BackHandler { if (session == null) close() else leaving = true }
    Column(Modifier.fillMaxSize()) {
        ScreenBar(if (session?.editingExisting == true) "Change crop" else "Mark your items", { if (session == null) close() else leaving = true })
        if (session == null || ui.photo == null) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (ui.error != null) {
                    Notice("${ui.error} Your existing items have not changed.", warning = true)
                    Button(close) { Text("Go back") }
                } else CircularProgressIndicator()
            }
            return@Column
        }
        val draft = session.draft
        val preview = ui.previews[draft.id]
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CropEditor(ui, session, vm)
            if (ui.finding) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text("Looking for clothes on this phone…", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(vm::markByHand) { Text("Mark by hand") }
                }
            }
            ui.note?.let { Notice(it) }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                session.drafts.forEachIndexed { i, d ->
                    FilterChip(i == session.selected, { vm.select(i) }, { Text("${i + 1}. " + d.name.ifBlank { Categories.builtIn.first { it.id == d.categoryId }.name }) })
                }
                AssistChip(vm::addDraft, { Text("Mark another item") }, leadingIcon = { Icon(R.drawable.ic_add, null, Modifier.size(18.dp)) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(88.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.outlineVariant), contentAlignment = Alignment.Center) {
                    if (preview != null) Image(preview.bitmap.asImageBitmap(), "Preview of item ${session.selected + 1}", Modifier.padding(4.dp), contentScale = ContentScale.Fit)
                }
                Column(Modifier.weight(1f)) {
                    SwitchRow("Remove background", draft.hideBackground, "The original photo is kept as it is") { on -> vm.update { it.copy(hideBackground = on) } }
                    if (draft.hideBackground && preview != null) {
                        Text(
                            when (preview.backdrop) {
                                Backdrop.HIDDEN_BY_SHAPE -> "Check the preview. If a part is missing, move the box or turn this off."
                                Backdrop.HIDDEN_BY_COLOUR -> "Check the preview. Pale clothes on a pale wall can lose parts."
                                Backdrop.KEPT -> "No clear item found, so the whole box is kept."
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            EdgeSliders(draft.crop) { crop -> vm.update { it.copy(crop = crop) } }
            suggestion(draft)?.let { Notice(it, warning = draft.unsure || draft.guess?.sure == false) }
            key(draft.id) {
                GarmentFields(
                    draft.name, { v -> vm.update { it.copy(name = v) } }, "Leave empty to use the colour and category",
                    draft.categoryId, vm::setCategory, draft.slot, { v -> vm.update { it.copy(slot = v) } },
                    preview?.colour, draft.confirmedColour, { v -> vm.update { it.copy(confirmedColour = v) } },
                    draft.tags, { v -> vm.update { it.copy(tags = v) } },
                )
            }
            if (session.drafts.size > 1) TextButton(vm::removeDraft) { Text("Remove item ${session.selected + 1}") }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.error?.let { Notice(it, warning = true) }
            Button({ vm.save(onSaved) }, Modifier.fillMaxWidth(), enabled = !ui.busy && !ui.finding) {
                Text(if (ui.busy) "Saving…" else if (session.drafts.size == 1) "Save item" else "Save ${session.drafts.size} items")
            }
        }
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false }, title = { Text("Leave without saving?") },
        text = { Text("The crops you marked here will be lost. Your saved items stay as they are.") },
        confirmButton = { Button({ leaving = false }) { Text("Keep editing") } },
        dismissButton = { TextButton({ leaving = false; close() }) { Text("Leave") } },
    )
}

/** Says what the app guessed. Disappears once the owner picks a category. */
private fun suggestion(draft: GarmentDraft): String? {
    val name = Categories.builtIn.firstOrNull { it.id == draft.guess?.categoryId }?.name
    return when {
        draft.unsure -> "Not sure what this is. Choose a category."
        name == null -> null
        draft.guess?.sure == true -> "Looks like: $name. Change it below if that's wrong. Kurtas and sarees need \"Ethnic wear\"."
        else -> "Maybe: $name. Please check the category."
    }
}

/** Drag inside a box to move it, or a corner to resize it. Tap another box to select it, or an unmarked item to add it. */
@Composable
private fun CropEditor(ui: AddUi, session: AddSession, vm: AddViewModel) {
    val photo = ui.photo!!
    val image = remember(photo) { photo.asImageBitmap() }
    val live by rememberUpdatedState(session)
    val accent = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.heightIn(max = 380.dp).aspectRatio(photo.width / photo.height.toFloat(), matchHeightConstraintsFirst = true).clip(MaterialTheme.shapes.small)) {
            Image(image, "Photo with ${session.drafts.size} marked item${if (session.drafts.size == 1) "" else "s"}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(
                Modifier.fillMaxSize().testTag("crop-editor")
                    .pointerInput(photo) {
                        detectTapGestures { at ->
                            val x = at.x / size.width
                            val y = at.y / size.height
                            hit(live, x, y)?.let(vm::select) ?: vm.addAt(x, y)
                        }
                    }
                    .pointerInput(photo) {
                        var handle: CropRect.Handle? = null
                        var moving = false
                        detectDragGestures(
                            onDragStart = { at ->
                                val reach = 32.dp.toPx()
                                val c = live.draft.crop
                                handle = CropRect.Handle.entries.map { h ->
                                    val x = (if (h.left) c.left else c.right) * size.width
                                    val y = (if (h.top) c.top else c.bottom) * size.height
                                    h to (at - Offset(x, y)).getDistance()
                                }.filter { it.second <= reach }.minByOrNull { it.second }?.first
                                moving = false
                                if (handle == null) hit(live, at.x / size.width, at.y / size.height)?.let { vm.select(it); moving = true }
                            },
                        ) { change, drag ->
                            val dx = drag.x / size.width
                            val dy = drag.y / size.height
                            val h = handle
                            if (h != null) vm.update { it.copy(crop = it.crop.resizedBy(h, dx, dy)) }
                            else if (moving) vm.update { it.copy(crop = it.crop.movedBy(dx, dy)) }
                            if (h != null || moving) change.consume()
                        }
                    },
            ) {
                session.drafts.forEachIndexed { i, d ->
                    val on = i == session.selected
                    val topLeft = Offset(d.crop.left * size.width, d.crop.top * size.height)
                    val box = Size(d.crop.width * size.width, d.crop.height * size.height)
                    // Dark under light, so the box shows on any photo.
                    drawRect(Color.Black.copy(alpha = 0.6f), topLeft, box, style = Stroke((if (on) 5 else 3).dp.toPx()))
                    drawRect(if (on) Color.White else Color(0xFFD0D3DE), topLeft, box, style = Stroke((if (on) 2.5f else 1f).dp.toPx()))
                    if (on) for (h in CropRect.Handle.entries) {
                        val at = Offset(if (h.left) topLeft.x else topLeft.x + box.width, if (h.top) topLeft.y else topLeft.y + box.height)
                        drawCircle(Color.White, 11.dp.toPx(), at)
                        drawCircle(accent, 8.dp.toPx(), at)
                    }
                }
            }
        }
    }
}

private fun hit(session: AddSession, x: Float, y: Float): Int? {
    fun inside(c: CropRect) = x in c.left..c.right && y in c.top..c.bottom
    return if (inside(session.draft.crop)) session.selected else session.drafts.indexOfLast { inside(it.crop) }.takeIf { it >= 0 }
}

/** The same crop without dragging, for switch access, TalkBack or fine control. */
@Composable
private fun EdgeSliders(crop: CropRect, onChange: (CropRect) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton({ open = !open }) { Text(if (open) "Hide crop sliders" else "Adjust crop with sliders") }
    if (!open) return
    val min = CropRect.MIN_SIZE
    @Composable
    fun edge(label: String, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> CropRect) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(0.25f), style = MaterialTheme.typography.bodyMedium)
            Slider(
                value, { onChange(change(it.coerceIn(range))) }, Modifier.weight(0.75f).semantics { contentDescription = "$label edge"; stateDescription = "${(value * 100).toInt()} percent" },
            )
        }
    }
    edge("Left", crop.left, 0f..(crop.right - min)) { crop.copy(left = it) }
    edge("Right", crop.right, (crop.left + min)..1f) { crop.copy(right = it) }
    edge("Top", crop.top, 0f..(crop.bottom - min)) { crop.copy(top = it) }
    edge("Bottom", crop.bottom, (crop.top + min)..1f) { crop.copy(bottom = it) }
}
