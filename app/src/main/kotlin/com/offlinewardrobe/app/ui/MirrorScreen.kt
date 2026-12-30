package com.offlinewardrobe.app.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.offlinewardrobe.app.R
import com.offlinewardrobe.core.Colours
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.MirrorState
import com.offlinewardrobe.core.Silhouette
import com.offlinewardrobe.core.Slot
import com.offlinewardrobe.core.WardrobePool
import kotlinx.coroutines.flow.drop
import kotlin.math.absoluteValue

const val NOT_FIT = "Pictures only. This does not show size or fit."

private val Arch = RoundedCornerShape(topStartPercent = 42, topEndPercent = 42, bottomStartPercent = 6, bottomEndPercent = 6)

/** Says why the count is 0 and what to do about it. */
@Composable
private fun NoCombinations(counts: WardrobePool, onAdd: () -> Unit, onSamples: () -> Unit) {
    val missing = listOf(Slot.TOP to "a top", Slot.BOTTOM to "trousers", Slot.FOOTWEAR to "footwear").filter { counts[it.first].isEmpty() }.map { it.second }
    Section("Why 0 combinations?") {
        Text("A combination needs a clean top, trousers and footwear. Still missing: ${missing.joinToString()}.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onAdd) { Text("Open closet") }
            TextButton(onSamples) { Text("Add sample clothes") }
        }
    }
}

@Composable
fun MirrorScreen(vm: WardrobeViewModel, ui: MirrorUi, silhouette: Silhouette, undoLabel: String?, onIdeas: () -> Unit, onAdd: () -> Unit, onSamples: () -> Unit) {
    val counts = ui.countPool
    var naming by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        ScreenBar(
            title = ui.editing?.let { "Editing ${it.name}" } ?: "${counts.baseCount} combinations",
            subtitle = "${counts[Slot.TOP].size} tops × ${counts[Slot.BOTTOM].size} trousers × ${counts[Slot.FOOTWEAR].size} footwear" +
                if (counts.hiddenDirty > 0) " · ${counts.hiddenDirty} in laundry" else "",
        ) {
            if (ui.editing != null) TextButton(vm::stopEditing) { Text("Stop editing") }
            UndoButton(undoLabel, vm::undo)
        }
        if (ui.wardrobe.garments.isEmpty()) {
            EmptyState("Your mirror is empty", "Photograph your own clothes, or add samples to see 75 combinations now. You can remove the samples later. Everything stays on this phone.") {
                Button(onSamples) { Text("Add sample clothes") }
                TextButton(onAdd) { Text("Add your first item") }
            }
            return@Column
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            // On short screens the mirror keeps a usable height and the page scrolls instead.
            val panel = (maxHeight - CONTROLS_HEIGHT).coerceAtLeast(MIN_PANEL)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                if (counts.baseCount == 0L) NoCombinations(counts, onAdd, onSamples)
                MirrorPanel(vm, ui, silhouette, Modifier.fillMaxWidth().height(panel))
                Text(NOT_FIT, Modifier.fillMaxWidth().padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                SlotChips(vm, ui)
                ActivePiece(vm, ui)
                // With large text the words matter more than the icons.
                val icons = LocalDensity.current.fontScale < 1.2f
                @Composable
                fun label(icon: Int, text: String) = if (icons) IconLabel(icon, text) else Text(text, maxLines = 1)
                val tight = PaddingValues(horizontal = 8.dp)
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(vm::shuffle, Modifier.weight(1f), contentPadding = tight) { label(R.drawable.ic_shuffle, "Shuffle") }
                    FilledTonalButton(onIdeas, Modifier.weight(1f), contentPadding = tight) { label(R.drawable.ic_ideas, "Ideas") }
                    Button({ naming = true }, Modifier.weight(1f), enabled = ui.mirror.shownIds.isNotEmpty(), contentPadding = tight) { label(R.drawable.ic_check, "Save") }
                }
            }
        }
    }
    if (naming) SaveDialog(ui, onDismiss = { naming = false }) { name, asNew -> naming = false; vm.saveOutfit(name, asNew) }
}

private val CONTROLS_HEIGHT = 208.dp
private val MIN_PANEL = 360.dp

@Composable
private fun MirrorPanel(vm: WardrobeViewModel, ui: MirrorUi, silhouette: Silhouette, modifier: Modifier) {
    val colours = MaterialTheme.colorScheme
    val mirror = ui.mirror
    BoxWithConstraints(modifier.testTag("mirror")) {
        val height = maxHeight
        // Only the pictures are clipped. The buttons and labels may sit in the corners beside the arch.
        Box(
            Modifier.fillMaxSize().clip(Arch).background(Brush.verticalGradient(listOf(colours.surfaceContainerLow, colours.surfaceVariant)))
                .border(2.dp, colours.outlineVariant, Arch),
        ) {
            if (silhouette.visible) {
                val fill = colours.outlineVariant
                Canvas(Modifier.fillMaxSize()) { drawPath(outlinePath(silhouette, size.width / 2, size.height).asComposePath(), fill) }
            }
            for (slot in Silhouette.drawOrder.filter { it in mirror.visibleSlots }) {
                val band = silhouette.band(slot)
                val strip = Modifier.fillMaxWidth().offset(y = height * band.start).height(height * (band.endInclusive - band.start))
                val options = MirrorState.options(slot, ui.pool)
                val byId = ui.pool[slot].associateBy { it.id }
                val picture: @Composable (String?) -> Unit = { id -> byId[id]?.let { WornPicture(it, silhouette, height) } }
                // The layer covers the shirt, so only the one being worked on takes swipes.
                val swipes = when (slot) {
                    Slot.LAYER -> mirror.active == Slot.LAYER
                    Slot.TOP, Slot.FULL_BODY -> mirror.active != Slot.LAYER
                    else -> true
                }
                if (options.isEmpty()) continue
                if (swipes) {
                    SwipeStrip(slot, options, mirror.selected[slot], slot in mirror.locked, description(slot, mirror, ui), strip, vm, picture)
                } else {
                    Box(strip) { picture(mirror.selected[slot]) }
                }
            }
        }
        for (slot in mirror.visibleSlots) Gutter(slot, ui, silhouette, height) { vm.changeMirror { m, _ -> m.toggleLock(slot) } }
    }
}

private fun description(slot: Slot, mirror: MirrorState, ui: MirrorUi): String {
    val piece = mirror.selected[slot]?.let(ui.pool::find) ?: return "${slot.label}: none"
    return "${slot.label}: ${piece.name}, ${Colours.label(piece.colourKey, piece.colourConfirmed)}" +
        if (piece.id in ui.wardrobe.dirtyIds) ", in laundry" else ""
}

/** A garment drawn at its place on the outline. */
@Composable
private fun WornPicture(garment: Garment, silhouette: Silhouette, panelHeight: Dp) {
    val image = rememberCrop(garment.cropFile, 1024) ?: return
    Box(Modifier.fillMaxSize()) {
        val alignment = when (garment.slot) {
            Slot.FOOTWEAR -> Alignment.BottomCenter
            Slot.ACCESSORY -> Alignment.Center
            else -> Alignment.TopCenter
        }
        Image(
            image, null,
            Modifier.align(alignment).offset(x = panelHeight * silhouette.offsetX(garment.slot))
                .width(panelHeight * silhouette.maxWidth(garment.slot)).fillMaxSize().align(alignment),
            contentScale = ContentScale.Fit, alignment = alignment,
        )
    }
}

/** One swipeable layer. Snaps to a piece; with reduced motion it jumps instead of sliding. */
@Composable
private fun SwipeStrip(
    slot: Slot,
    options: List<String?>,
    selected: String?,
    locked: Boolean,
    description: String,
    modifier: Modifier,
    vm: WardrobeViewModel,
    picture: @Composable (String?) -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val index = options.indexOf(selected).coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = index) { options.size }
    val current by rememberUpdatedState(options)
    val shownIndex by rememberUpdatedState(index)
    // Above zero while the code, not a finger, is moving the pager.
    var following by remember { mutableIntStateOf(0) }

    LaunchedEffect(index, options) {
        if (pager.currentPage == index && !pager.isScrollInProgress) return@LaunchedEffect
        following++
        try {
            if (reduced) pager.scrollToPage(index) else pager.animateScrollToPage(index, animationSpec = snapSpring())
        } finally {
            following--
        }
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.drop(1).collect { page ->
            // A page we scrolled to ourselves is already the selected one. Only a new page is the owner's choice.
            if (following == 0 && page != shownIndex && page in current.indices) vm.changeMirror { m, _ -> m.select(slot, current[page]).copy(active = slot) }
        }
    }

    val position = "${index + 1} of ${options.size}" + if (locked) ", locked" else ""
    HorizontalPager(
        state = pager,
        modifier = modifier.testTag("strip-${slot.name}").clickable(
            interactionSource = null, indication = null, onClickLabel = "Work on ${slot.label.lowercase()}",
        ) { vm.changeMirror { m, _ -> m.copy(active = slot) } }.semantics {
            contentDescription = description
            stateDescription = position
            customActions = listOf(
                CustomAccessibilityAction("Next") { vm.changeMirror { m, p -> m.step(slot, 1, p) }; true },
                CustomAccessibilityAction("Previous") { vm.changeMirror { m, p -> m.step(slot, -1, p) }; true },
                CustomAccessibilityAction(if (locked) "Unlock" else "Lock") { vm.changeMirror { m, _ -> m.toggleLock(slot) }; true },
            )
        },
        userScrollEnabled = !locked,
        beyondViewportPageCount = 1,
        key = { options[it] ?: "none" },
        flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = if (reduced) snap() else snapSpring()),
    ) { page ->
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                if (!reduced) alpha = 1f - 0.6f * ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
            },
        ) { picture(options[page]) }
    }
}

private fun snapSpring() = spring<Float>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)

/** Lock button on the left and a colour label on the right of each worn piece. */
@Composable
private fun Gutter(slot: Slot, ui: MirrorUi, silhouette: Silhouette, height: Dp, onLock: () -> Unit) {
    val piece = ui.mirror.selected[slot]?.let(ui.pool::find) ?: return
    val locked = slot in ui.mirror.locked
    val layered = ui.mirror.selected[Slot.LAYER] != null
    val band = silhouette.band(slot)
    var centre = if (slot == Slot.ACCESSORY) 0.dp else height * ((band.start + band.endInclusive) / 2)
    // The shirt and the layer share a band, so their buttons sit one above the other.
    if (layered && slot == Slot.LAYER) centre -= 27.dp
    if (layered && (slot == Slot.TOP || slot == Slot.FULL_BODY)) centre += 27.dp
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).offset(y = centre.coerceIn(24.dp, height - 26.dp) - 24.dp).height(48.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledIconToggleButton(
            locked, { onLock() },
            colors = IconButtonDefaults.filledIconToggleButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow, contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer, checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
        ) {
            Icon(if (locked) R.drawable.ic_lock else R.drawable.ic_lock_open, "Lock ${slot.label.lowercase()}: ${piece.name}", Modifier.size(20.dp))
        }
        // The strip already reads this out.
        Text(
            Colours.label(piece.colourKey, piece.colourConfirmed), Modifier.width(76.dp).clearAndSetSemantics {},
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SlotChips(vm: WardrobeViewModel, ui: MirrorUi) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ui.pool[Slot.FULL_BODY].isNotEmpty() || ui.mirror.fullOutfit) {
            FilterChip(
                ui.mirror.fullOutfit, { vm.changeMirror { m, p -> m.withFullOutfit(!m.fullOutfit, p) } }, { Text("Full outfit") },
                leadingIcon = if (ui.mirror.fullOutfit) ({ Icon(R.drawable.ic_check, null, Modifier.size(18.dp)) }) else null,
            )
        }
        for (slot in ui.mirror.visibleSlots.filter { it != Slot.FULL_BODY }) {
            FilterChip(ui.mirror.active == slot, { vm.changeMirror { m, _ -> m.copy(active = slot) } }, { Text(slot.label) })
        }
    }
}

/** Buttons that do the same as swiping, for the piece being worked on. */
@Composable
private fun ActivePiece(vm: WardrobeViewModel, ui: MirrorUi) {
    val slot = ui.mirror.active
    val options = MirrorState.options(slot, ui.pool)
    val index = options.indexOf(ui.mirror.selected[slot])
    val piece = ui.mirror.selected[slot]?.let(ui.pool::find)
    val locked = slot in ui.mirror.locked
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton({ vm.changeMirror { m, p -> m.step(slot, -1, p) } }, enabled = !locked && index > 0) {
            Icon(R.drawable.ic_left, "Previous ${slot.label.lowercase()}")
        }
        Column(Modifier.weight(1f).padding(horizontal = 8.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            val none = if (options.size > 1) "No ${slot.label.lowercase()}. Swipe or press next to add one." else "No clean ${slot.label.lowercase()} to show"
            Text(piece?.name ?: none, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (piece != null) {
                val at = if (slot.optional) index else index + 1
                Text(
                    Colours.label(piece.colourKey, piece.colourConfirmed) + " · $at of ${ui.pool[slot].size}" +
                        (if (locked) " · locked" else "") + if (piece.id in ui.wardrobe.dirtyIds) " · in laundry" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        FilledTonalIconButton({ vm.changeMirror { m, p -> m.step(slot, 1, p) } }, enabled = !locked && index < options.lastIndex) {
            Icon(R.drawable.ic_right, "Next ${slot.label.lowercase()}")
        }
    }
}

@Composable
private fun SaveDialog(ui: MirrorUi, onDismiss: () -> Unit, onSave: (String, Boolean) -> Unit) {
    val editing = ui.editing
    var name by rememberSaveable { mutableStateOf(editing?.name ?: "") }
    val pieces = ui.mirror.shownIds.mapNotNull(ui.pool::find)
    val final = name.ifBlank { "Outfit ${ui.wardrobe.outfits.size + 1}" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editing != null) "Save changes" else "Save outfit") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogNameField("Outfit name", name, placeholder = final) { name = it }
                Text(pieces.joinToString { it.name }, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button({ onSave(final, false) }) { Text(if (editing != null) "Update outfit" else "Save outfit") } },
        dismissButton = {
            if (editing != null) TextButton({ onSave(final, true) }) { Text("Save as new") } else TextButton(onDismiss) { Text("Cancel") }
        },
    )
}
