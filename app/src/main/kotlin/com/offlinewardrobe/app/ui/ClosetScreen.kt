package com.offlinewardrobe.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.offlinewardrobe.app.R
import com.offlinewardrobe.core.Categories
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.NamedColour
import com.offlinewardrobe.core.Search
import com.offlinewardrobe.core.Slot
import com.offlinewardrobe.core.WardrobeSnapshot
import com.offlinewardrobe.core.Text as CleanText

@Composable
fun SearchField(query: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        query, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        leadingIcon = { Icon(R.drawable.ic_search, null) },
        trailingIcon = { if (query.isNotEmpty()) IconButton({ onChange("") }) { Icon(R.drawable.ic_close, "Clear search") } },
    )
}

@Composable
fun ClosetScreen(
    vm: WardrobeViewModel, wardrobe: WardrobeSnapshot, undoLabel: String?,
    onOpen: (Garment) -> Unit, onCamera: () -> Unit, onGallery: () -> Unit, onSamples: () -> Unit, onSamplePhoto: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    val dirty = remember(wardrobe) { wardrobe.dirtyIds }
    val shown = remember(wardrobe, query, category) {
        Search.garments(query, wardrobe.garments, wardrobe.categories, dirty).filter { category == null || it.categoryId == category }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenBar("Closet", subtitle = "${wardrobe.garments.size} items" + if (dirty.isNotEmpty()) " · ${dirty.size} in laundry" else "") {
            if (dirty.isNotEmpty()) TextButton(vm::washAll) { Text("All washed") }
            UndoButton(undoLabel, vm::undo)
        }
        LazyVerticalGrid(
            GridCells.Adaptive(152.dp), Modifier.weight(1f).testTag("closet"), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (wardrobe.garments.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState("No clothes yet", "Take a photo or choose one below. One photo can hold several items. No clothes to hand? Use the samples.") {
                        FilledTonalButton(onSamples) { Text("Add sample clothes") }
                        TextButton(onSamplePhoto) { Text("Try a sample photo") }
                    }
                }
            } else {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SearchField(query, "Search name, colour, tag or laundry") { query = it }
                        ChipChoice(wardrobe.categories, { it.id == category }, { it.name }) { category = if (category == it.id) null else it.id }
                    }
                }
                items(shown, key = { it.id }) { g -> GarmentCard(g, g.id in dirty, vm) { onOpen(g) } }
                if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState("Nothing matches", "Try a colour, a category such as “trousers”, or “dirty”.")
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onCamera, Modifier.weight(1f)) { IconLabel(R.drawable.ic_camera, "Take photo") }
            FilledTonalButton(onGallery, Modifier.weight(1f)) { IconLabel(R.drawable.ic_gallery, "Choose photo") }
        }
    }
}

@Composable
private fun GarmentCard(garment: Garment, dirty: Boolean, vm: WardrobeViewModel, onOpen: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.clickable(onClickLabel = "Edit", onClick = onOpen).semantics(mergeDescendants = true) { if (dirty) contentDescription = "In laundry" }) {
            GarmentImage(garment, Modifier.fillMaxWidth().aspectRatio(1.05f))
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) {
                Text(garment.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ColourLabel(garment)
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (dirty) "In laundry" else "Clean", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                color = if (dirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            )
            IconButton({ vm.setDirty(garment.id, garment.name, !dirty) }) {
                Icon(R.drawable.ic_laundry, if (dirty) "Mark ${garment.name} clean" else "Move ${garment.name} to laundry", tint = if (dirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FavouriteButton(garment.name, garment.favourite) { vm.toggleFavourite(garment.id) }
        }
    }
}

/** Name, category, colour and tags. Shared by the crop editor and the item screen. */
@Composable
fun GarmentFields(
    name: String, onName: (String) -> Unit, namePlaceholder: String,
    categoryId: String, onCategory: (String) -> Unit, slot: Slot, onSlot: (Slot) -> Unit,
    estimate: NamedColour?, confirmed: String?, onColour: (String?) -> Unit,
    tags: List<String>, onTags: (List<String>) -> Unit,
) {
    var pickingColour by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(name, { onName(it.take(CleanText.MAX_NAME)) }, Modifier.fillMaxWidth(), label = { Text("Name") }, placeholder = { Text(namePlaceholder) }, singleLine = true)
    Text("Category", style = MaterialTheme.typography.titleSmall)
    ChipChoice(Categories.builtIn, { it.id == categoryId }, { it.name }) { onCategory(it.id) }
    val slots = Categories.slotChoices(categoryId)
    if (slots.size > 1) {
        Text("Worn as", style = MaterialTheme.typography.titleSmall)
        ChipChoice(slots, { it == slot }, { if (it == Slot.TOP) "Top only (kurta)" else if (it == Slot.BOTTOM) "Bottom only" else it.label }, onSlot)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val chosen = confirmed?.let(NamedColour::of)
        Column(Modifier.weight(1f)) {
            Text("Colour", style = MaterialTheme.typography.titleSmall)
            Text(
                chosen?.let { "${it.label}, set by you" } ?: estimate?.let { "Approx. ${it.label.lowercase()}, estimated from the photo" } ?: "Estimating…",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (chosen == null && estimate != null) TextButton({ onColour(estimate.key) }) { Text("Confirm") }
        TextButton({ pickingColour = !pickingColour }) { Text(if (pickingColour) "Close" else "Change") }
    }
    if (pickingColour) {
        ColourPicker(confirmed ?: estimate?.key) { onColour(it.key); pickingColour = false }
        if (confirmed != null) TextButton({ onColour(null); pickingColour = false }) { Text("Use the photo estimate instead") }
    }
    Text("Good for", style = MaterialTheme.typography.titleSmall)
    ChipChoice(CleanText.occasions, { it in tags }, { it.replaceFirstChar(Char::uppercase) }) { onTags(if (it in tags) tags - it else tags + it) }
    val own = tags.filter { it !in CleanText.occasions }
    var ownText by rememberSaveable { mutableStateOf(own.joinToString(", ")) }
    OutlinedTextField(
        ownText, { text -> ownText = text; onTags(tags.filter { it in CleanText.occasions } + CleanText.cleanTags(text.split(','))) },
        Modifier.fillMaxWidth(), label = { Text("Your own tags") }, placeholder = { Text("linen, summer") }, singleLine = true,
        supportingText = { Text("Separate with commas. Used by search.") },
    )
}

@Composable
fun GarmentScreen(
    vm: WardrobeViewModel, garment: Garment, wardrobe: WardrobeSnapshot,
    onBack: () -> Unit, onCrop: (another: Boolean) -> Unit,
) {
    var name by rememberSaveable(garment.id) { mutableStateOf(garment.name) }
    var categoryId by rememberSaveable(garment.id) { mutableStateOf(garment.categoryId) }
    var slot by rememberSaveable(garment.id) { mutableStateOf(garment.slot) }
    var colour by rememberSaveable(garment.id) { mutableStateOf(garment.colourKey.takeIf { garment.colourConfirmed }) }
    var tags by rememberSaveable(garment.id) { mutableStateOf(garment.tags) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    val estimate = NamedColour.of(garment.colourKey)
    val changed = garment.copy(
        name = CleanText.cleanName(name, garment.name), categoryId = categoryId, slot = slot, tags = CleanText.cleanTags(tags),
        colourKey = colour ?: garment.colourKey, colourConfirmed = colour != null,
        colourHex = if (colour != null && colour != garment.colourKey) NamedColour.of(colour!!)!!.hex else garment.colourHex,
    )
    val dirty = garment.id in wardrobe.dirtyIds
    val outfits = wardrobe.outfitItems.count { it.garmentId == garment.id }
    val siblings = wardrobe.garments.count { it.originalFile == garment.originalFile } - 1
    val leave = { if (changed != garment) leaving = true else onBack() }
    BackHandler(onBack = leave)
    Column(Modifier.fillMaxSize()) {
        ScreenBar(garment.name, leave) {
            FavouriteButton(garment.name, garment.favourite) { vm.toggleFavourite(garment.id) }
            IconButton({ onBack(); vm.deleteGarment(garment.id, garment.name) }) { Icon(R.drawable.ic_delete, "Delete ${garment.name}") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GarmentImage(garment, Modifier.fillMaxWidth().heightIn(max = 260.dp).aspectRatio(1.4f), side = 1024)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ onCrop(false) }, Modifier.weight(1f)) { Text("Change crop") }
                OutlinedButton({ onCrop(true) }, Modifier.weight(1f)) { Text("Mark another item") }
            }
            SwitchRow("In laundry", dirty, "Left out of the mirror and ideas until it is clean") { vm.setDirty(garment.id, garment.name, it) }
            GarmentFields(
                name, { name = it }, garment.name, categoryId, { categoryId = it; slot = Categories.slotChoices(it).first() }, slot, { slot = it },
                estimate, colour, { colour = it }, tags, { tags = it },
            )
            Text(
                "Used in $outfits outfits." + if (siblings > 0) " Shares its original photo with $siblings other." else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Button({ vm.saveGarment(changed); onBack() }, Modifier.fillMaxWidth().padding(16.dp), enabled = changed != garment) { Text("Save changes") }
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false }, title = { Text("Discard your changes?") }, text = { Text("${garment.name} will stay as it was.") },
        confirmButton = { Button({ leaving = false }) { Text("Keep editing") } },
        dismissButton = { TextButton({ leaving = false; onBack() }) { Text("Discard") } },
    )
}
