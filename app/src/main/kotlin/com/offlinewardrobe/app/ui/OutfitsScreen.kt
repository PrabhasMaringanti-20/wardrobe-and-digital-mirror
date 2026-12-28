package com.offlinewardrobe.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.offlinewardrobe.app.R
import com.offlinewardrobe.core.FiveDayPlanner
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.Outfit
import com.offlinewardrobe.core.Search
import com.offlinewardrobe.core.WardrobeSnapshot
import com.offlinewardrobe.core.plannedOutfit
import com.offlinewardrobe.core.wasWorn
import java.time.LocalDate

private fun WardrobeSnapshot.piecesOf(outfit: Outfit): List<Garment> {
    val byId = garments.associateBy { it.id }
    return itemsOf(outfit.id).mapNotNull { byId[it.garmentId] }
}

@Composable
private fun OutfitBody(outfit: Outfit, wardrobe: WardrobeSnapshot) {
    val pieces = remember(outfit, wardrobe) { wardrobe.piecesOf(outfit) }
    val dirty = pieces.filter { it.id in wardrobe.dirtyIds }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) { Thumbnails(pieces) }
    Text(pieces.joinToString { it.name }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (dirty.isNotEmpty()) Text("In laundry: ${dirty.joinToString { it.name }}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
}

@Composable
fun OutfitsScreen(vm: WardrobeViewModel, wardrobe: WardrobeSnapshot, today: LocalDate, undoLabel: String?, onEdit: (Outfit) -> Unit, onMirror: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Outfit?>(null) }
    var wearing by remember { mutableStateOf<Outfit?>(null) }
    val shown = remember(wardrobe, query) {
        Search.outfits(query, wardrobe).sortedWith(compareByDescending<Outfit> { it.favourite }.thenByDescending { it.updatedAt })
    }
    Column(Modifier.fillMaxSize()) {
        ScreenBar("Outfits", subtitle = "${wardrobe.outfits.size} saved") { UndoButton(undoLabel, vm::undo) }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (wardrobe.outfits.isEmpty()) item {
                EmptyState("No outfits saved", "Mix pieces in the mirror, then save the ones you like.") { Button(onMirror) { Text("Open the mirror") } }
            } else item { SearchField(query, "Search outfits") { query = it } }
            items(shown, key = { it.id }) { outfit ->
                Section(outfit.name) {
                    OutfitBody(outfit, wardrobe)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton({ onEdit(outfit) }) { Text("Edit") }
                        val worn = wardrobe.wasWorn(today.toEpochDay(), outfit.id)
                        TextButton({ wearing = outfit }, enabled = !worn) { Text(if (worn) "Worn today" else "Wear today") }
                        Box(Modifier.weight(1f))
                        FavouriteButton(outfit.name, outfit.favourite) { vm.toggleOutfitFavourite(outfit.id) }
                        OutfitMenu(outfit, onRename = { renaming = outfit }, onDelete = { vm.deleteOutfit(outfit) })
                    }
                }
            }
            if (wardrobe.outfits.isNotEmpty() && shown.isEmpty()) item { EmptyState("Nothing matches", "Try an outfit name, an item or a colour.") }
        }
    }
    renaming?.let { outfit ->
        var name by remember(outfit) { mutableStateOf(outfit.name) }
        AlertDialog(
            onDismissRequest = { renaming = null }, title = { Text("Rename outfit") },
            text = { DialogNameField("Outfit name", name) { name = it } },
            confirmButton = { Button({ vm.renameOutfit(outfit.id, name); renaming = null }, enabled = name.isNotBlank()) { Text("Rename") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } },
        )
    }
    wearing?.let { WearDialog(it, { wearing = null }) { laundry -> vm.wearToday(it, laundry); wearing = null } }
}

@Composable
private fun OutfitMenu(outfit: Outfit, onRename: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(R.drawable.ic_dots, "More for ${outfit.name}") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Rename") }, { open = false; onRename() })
            DropdownMenuItem({ Text("Delete") }, { open = false; onDelete() })
        }
    }
}

@Composable
private fun WearDialog(outfit: Outfit, onDismiss: () -> Unit, onWear: (Boolean) -> Unit) {
    var laundry by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Wear ${outfit.name} today") },
        text = { SwitchRow("Move clothes to laundry", laundry, "Footwear and accessories stay clean") { laundry = it } },
        confirmButton = { Button({ onWear(laundry) }) { Text("Mark as worn") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun PlannerScreen(vm: WardrobeViewModel, wardrobe: WardrobeSnapshot, today: LocalDate, undoLabel: String?, onEdit: (Outfit) -> Unit) {
    var choosing by remember { mutableStateOf<LocalDate?>(null) }
    var wearing by remember { mutableStateOf<Outfit?>(null) }
    val days = (0L until FiveDayPlanner.DAYS).map { today.plusDays(it) }
    Column(Modifier.fillMaxSize()) {
        ScreenBar("Next five days", subtitle = "Plans stay on this phone") { UndoButton(undoLabel, vm::undo) }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (days.any { wardrobe.plannedOutfit(it.toEpochDay()) == null }) item {
                Button(vm::fillPlan, Modifier.fillMaxWidth(), enabled = wardrobe.garments.isNotEmpty()) { Text("Fill empty days for me") }
            }
            items(days, key = { it.toEpochDay() }) { day ->
                val outfit = wardrobe.plannedOutfit(day.toEpochDay())
                val label = (if (day == today) "Today, " else if (day == today.plusDays(1)) "Tomorrow, " else "") + WardrobeViewModel.dayName(day)
                Section(label) {
                    if (outfit == null) {
                        Text("Nothing planned", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FilledTonalButton({ choosing = day }, enabled = wardrobe.outfits.isNotEmpty()) { Text("Choose outfit") }
                    } else {
                        Text(outfit.name, style = MaterialTheme.typography.titleSmall)
                        OutfitBody(outfit, wardrobe)
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            if (day == today) {
                                val worn = wardrobe.wasWorn(day.toEpochDay(), outfit.id)
                                TextButton({ wearing = outfit }, enabled = !worn) { Text(if (worn) "Worn today" else "Wear today") }
                            }
                            TextButton({ choosing = day }) { Text("Swap") }
                            TextButton({ onEdit(outfit) }) { Text("Edit") }
                            TextButton({ vm.plan(day, null) }) { Text("Clear") }
                        }
                    }
                }
            }
        }
    }
    choosing?.let { day ->
        AlertDialog(
            onDismissRequest = { choosing = null }, title = { Text("Outfit for ${WardrobeViewModel.dayName(day)}") },
            text = {
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(wardrobe.outfits, key = { it.id }) { outfit ->
                        Column(Modifier.fillMaxWidth().clickable { vm.plan(day, outfit.id); choosing = null }.padding(vertical = 10.dp)) {
                            Text(outfit.name, style = MaterialTheme.typography.titleSmall)
                            OutfitBody(outfit, wardrobe)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ choosing = null }) { Text("Cancel") } },
        )
    }
    wearing?.let { WearDialog(it, { wearing = null }) { laundry -> vm.wearToday(it, laundry); wearing = null } }
}
