package com.offlinewardrobe.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.offlinewardrobe.app.data.Settings
import com.offlinewardrobe.core.Combination
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.PreparedSuggest
import com.offlinewardrobe.core.SharedFields
import com.offlinewardrobe.core.Text as CleanText

@Composable
fun Thumbnails(garments: List<Garment>) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        garments.forEach { GarmentImage(it, Modifier.size(58.dp).clip(MaterialTheme.shapes.small), side = 180) }
    }
}

@Composable
fun IdeasScreen(vm: WardrobeViewModel, ui: IdeasUi?, mirror: MirrorUi, settings: Settings, onShow: (Combination) -> Unit, onStylist: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        val total = ui?.total ?: 0
        val kind = if (ui?.fullOutfits == true) "full outfits" else "base combinations"
        ScreenBar("$total $kind", onBack, "Ranked on this phone by colour, tags and last worn")
        if (ui == null) { CircularProgressIndicator(Modifier.padding(24.dp)); return@Column }
        LazyColumn(Modifier.weight(1f).testTag("ideas"), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column {
                    var wish by rememberSaveable { mutableStateOf(ui.wish) }
                    OutlinedTextField(
                        wish, { wish = it; vm.setWish(it) }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Describe what you want") }, placeholder = { Text("office, blue shirt, not black") },
                        supportingText = if (ui.unknown.isEmpty()) null else ({ Text("Not used: ${ui.unknown.joinToString()}") }),
                    )
                    ChipChoice(listOf(null) + CleanText.occasions, { it == ui.occasion }, { it?.replaceFirstChar(Char::uppercase) ?: "Any" }, vm::setOccasion)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(ui.fullOutfits, { vm.showFullOutfitIdeas(!ui.fullOutfits) }, { Text("Full outfits") })
                        FilterChip(settings.includeDirty, { vm.updateSettings { it.copy(includeDirty = !it.includeDirty) } }, { Text("Include laundry") })
                    }
                    val locked = mirror.mirror.locked.mapNotNull { mirror.mirror.selected[it]?.let(mirror.pool::find)?.name }
                    val lines = listOfNotNull(
                        locked.takeIf { it.isNotEmpty() }?.let { "Locked: ${it.joinToString()}. Showing ${ui.ideas.size} that keep it." },
                        mirror.countPool.hiddenDirty.takeIf { it > 0 }?.let { "$it in laundry, left out." },
                        "Showing the best ${ui.ideas.size}.".takeIf { locked.isEmpty() && ui.ideas.size < ui.total && ui.wish.isBlank() },
                        "${ui.ideas.size} match your words.".takeIf { locked.isEmpty() && ui.wish.isNotBlank() && ui.ideas.isNotEmpty() },
                    )
                    if (lines.isNotEmpty()) Text(lines.joinToString(" "), Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (ui.ideas.isEmpty()) item {
                if (ui.wish.isNotBlank() && ui.total > 0) EmptyState("Nothing matches those words", "Try fewer words, or check that the pieces are clean.")
                else EmptyState("No combinations yet", if (ui.fullOutfits) "Add ethnic wear or a dress and footwear, or mark some clean." else "You need at least one clean shirt, one pair of trousers and one pair of footwear.")
            }
            items(ui.ideas, key = { it.combination.key }) { idea -> IdeaCard(idea.combination, idea.reasons.joinToString(" · ") { it.text }) { onShow(idea.combination) } }
            item { OutlinedButton(onStylist, Modifier.fillMaxWidth()) { Text("Ask the simulated stylist") } }
        }
    }
}

@Composable
private fun IdeaCard(combination: Combination, note: String, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = "Show in mirror", onClick = onClick).padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Thumbnails(combination.garments)
            Column(Modifier.weight(1f)) {
                Text(combination.garments.joinToString(" + ") { it.name }, style = MaterialTheme.typography.titleSmall)
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Shows exactly what would leave the phone and does nothing until the owner approves it. */
@Composable
fun StylistScreen(vm: StylistViewModel, ui: StylistUi, mirror: MirrorUi, onShow: (Combination) -> Unit, onBack: () -> Unit) {
    var photos by rememberSaveable { mutableStateOf(false) }
    var occasion by rememberSaveable { mutableStateOf<String?>(null) }
    var colours by rememberSaveable { mutableStateOf(true) }
    var tags by rememberSaveable { mutableStateOf(true) }
    Column(Modifier.fillMaxSize()) {
        ScreenBar("Check before sending", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Notice("This is a simulation. No online stylist is connected and this app has no internet permission, so approving runs a stand-in on this phone.")
            ChipChoice(listOf(false, true), { it == photos }, { if (it) "Outfit picture (photos)" else "Outfit ideas (tags only)" }) { photos = it; vm.clear() }
            ui.problem?.let { Notice(it, warning = true) }
            if (photos) {
                val shown = mirror.mirror.shownIds.mapNotNull(mirror.pool::find)
                Section("Photos that would be sent") {
                    if (shown.isEmpty()) Text("Nothing is in the mirror.") else Thumbnails(shown)
                    Text(shown.joinToString { it.name }, style = MaterialTheme.typography.bodyMedium)
                    Text("${shown.size} cropped photos from the mirror. Not included: original photos, item names, dates, other items.", style = MaterialTheme.typography.bodySmall)
                    Button({ vm.approvePhotos(shown) }, Modifier.fillMaxWidth(), enabled = !ui.busy && shown.isNotEmpty()) { Text("Approve these ${shown.size} photos") }
                    TextButton(onBack, Modifier.fillMaxWidth()) { Text("Don't send") }
                }
                ui.picture?.let {
                    Text("Simulated picture", style = MaterialTheme.typography.titleMedium)
                    Image(it.asImageBitmap(), "Simulated picture of the outfit in the mirror", Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium), contentScale = ContentScale.FillWidth)
                }
            } else {
                val prepared = remember(mirror.countPool, occasion, colours, tags) { PreparedSuggest.from(mirror.countPool, occasion, SharedFields(colours, tags)) }
                Section("What you want help with") {
                    ChipChoice(listOf(null) + CleanText.occasions, { it == occasion }, { it?.replaceFirstChar(Char::uppercase) ?: "Any" }) { occasion = it; vm.clear() }
                    SwitchRow("Include colours", colours) { colours = it; vm.clear() }
                    SwitchRow("Include occasion tags", tags, "Your own tags are never included") { tags = it; vm.clear() }
                }
                Section("What would be sent") {
                    Text("${prepared.request.items.size} clean items as temporary labels. Not included: photos, item names, your own tags, dates.", style = MaterialTheme.typography.bodyMedium)
                    SelectionContainer {
                        Text(
                            prepared.payload,
                            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp).testTag("payload"),
                            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = if (ui.answers == null) 40 else 8,
                        )
                    }
                    Button({ vm.approveTags(prepared, prepared.payload) }, Modifier.fillMaxWidth(), enabled = !ui.busy && mirror.countPool.baseCount + mirror.countPool.fullOutfitCount > 0) { Text("Approve and ask") }
                    TextButton(onBack, Modifier.fillMaxWidth()) { Text("Don't send") }
                }
                ui.answers?.let { answers ->
                    Text("Simulated answer", style = MaterialTheme.typography.titleMedium)
                    answers.forEach { (combination, note) -> IdeaCard(combination, note) { onShow(combination) } }
                }
            }
            Text("Calls so far: ${ui.counts.external} online, ${ui.counts.simulated} simulated. Cost: 0.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
