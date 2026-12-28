package com.offlinewardrobe.app.ui

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.result.ActivityResultLauncher
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.offlinewardrobe.app.R
import com.offlinewardrobe.core.Text as CleanText
import com.offlinewardrobe.core.Colours
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.ImageKind
import com.offlinewardrobe.core.ImageRef
import com.offlinewardrobe.core.ImageStore
import com.offlinewardrobe.core.NamedColour
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Decodes crops off the main thread and keeps recent ones. File names are content hashes, so entries never go stale. */
class CropImages(private val store: ImageStore) {
    private val cache = object : LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 / 1024
    }

    fun cached(name: String, side: Int): ImageBitmap? = cache.get("$name@$side")

    suspend fun load(name: String, side: Int): ImageBitmap? = cached(name, side) ?: withContext(Dispatchers.IO) {
        decode(store.file(ImageRef(ImageKind.CROP, name)), side)?.asImageBitmap()?.also { cache.put("$name@$side", it) }
    }

    private fun decode(file: File, side: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        val longest = maxOf(options.outWidth, options.outHeight)
        return BitmapFactory.decodeFile(
            file.path,
            BitmapFactory.Options().apply { inSampleSize = generateSequence(1) { it * 2 }.first { longest / (it * 2) < side } },
        )
    }
}

val LocalCrops = staticCompositionLocalOf<CropImages> { error("No crop loader") }

@Composable
fun rememberCrop(name: String, side: Int): ImageBitmap? {
    val crops = LocalCrops.current
    var image by remember(name, side) { mutableStateOf(crops.cached(name, side)) }
    LaunchedEffect(name, side) { if (image == null) image = crops.load(name, side) }
    return image
}

/** Decorative: the name always appears as text next to the picture. */
@Composable
fun GarmentImage(garment: Garment, modifier: Modifier = Modifier, side: Int = 320) {
    val image = rememberCrop(garment.cropFile, side)
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (image != null) Image(image, null, Modifier.padding(6.dp), contentScale = ContentScale.Fit)
    }
}

@Composable
fun Icon(@DrawableRes id: Int, description: String?, modifier: Modifier = Modifier, tint: Color = androidx.compose.material3.LocalContentColor.current) =
    Icon(painterResource(id), description, modifier.size(24.dp), tint)

/** Icon and word for the inside of a button. */
@Composable
fun IconLabel(@DrawableRes icon: Int, text: String) {
    Icon(icon, null, Modifier.size(20.dp))
    Text(text, Modifier.padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun ScreenBar(title: String, onBack: (() -> Unit)? = null, subtitle: String? = null, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = {
            Column {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        navigationIcon = { if (onBack != null) IconButton(onBack) { Icon(R.drawable.ic_back, "Back") } },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

@Composable
fun UndoButton(label: String?, onUndo: () -> Unit) {
    IconButton(onUndo, enabled = label != null) {
        Icon(R.drawable.ic_undo, if (label == null) "Nothing to undo" else "Undo: $label")
    }
}

/** Colour word plus a swatch. The word carries the meaning; the swatch only supports it. */
@Composable
fun ColourLabel(garment: Garment, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(10.dp).clip(CircleShape).background(Color(Colours.rgb(garment.colourHex) or (0xFF shl 24)))
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        )
        Text(
            Colours.label(garment.colourKey, garment.colourConfirmed), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
fun Notice(text: String, modifier: Modifier = Modifier, warning: Boolean = false) {
    Surface(
        modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = if (warning) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (warning) Icon(R.drawable.ic_warning, null, Modifier.padding(top = 1.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun EmptyState(title: String, body: String, actions: @Composable ColumnScope.() -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(body, Modifier.widthIn(max = 420.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        actions()
    }
}

/** The whole row toggles, so the target is large and the label is read with the state. */
@Composable
fun SwitchRow(label: String, checked: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, null)
    }
}

@Composable
fun <T> ChipChoice(options: List<T>, selected: (T) -> Boolean, label: (T) -> String, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            val on = selected(option)
            FilterChip(on, { onPick(option) }, { Text(label(option)) }, leadingIcon = if (on) ({ Icon(R.drawable.ic_check, null, Modifier.size(18.dp)) }) else null)
        }
    }
}

@Composable
fun ColourPicker(selectedKey: String?, onPick: (NamedColour) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        NamedColour.entries.forEach { colour ->
            val on = colour.key == selectedKey
            Box(
                Modifier.size(48.dp).selectable(on, role = Role.RadioButton) { onPick(colour) }
                    .semantics { contentDescription = colour.label },
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    Modifier.size(34.dp), shape = CircleShape, color = Color(colour.rgb or (0xFF shl 24)),
                    border = BorderStroke(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                ) {
                    if (on) Box(contentAlignment = Alignment.Center) {
                        Icon(R.drawable.ic_check, null, Modifier.size(18.dp), if (Colours.lightness(colour.rgb) > 55) Color.Black else Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun MenuRow(title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(R.drawable.ic_right, null)
    }
}

/** Opens one of Android's own pickers. A few phones have none, and that must not close the app. */
fun <I> ActivityResultLauncher<I>.launchOr(input: I, onMissing: (String) -> Unit) = try {
    launch(input)
} catch (_: ActivityNotFoundException) {
    onMissing("This phone has no file picker, so nothing was opened. Your items have not changed.")
}

@Composable
fun FavouriteButton(name: String, favourite: Boolean, onToggle: () -> Unit) = IconButton(onToggle) {
    Icon(
        if (favourite) R.drawable.ic_heart_filled else R.drawable.ic_heart,
        if (favourite) "Remove $name from favourites" else "Add $name to favourites",
        tint = if (favourite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The name field shared by the save and rename dialogs. */
@Composable
fun DialogNameField(label: String, name: String, placeholder: String = "", onName: (String) -> Unit) {
    OutlinedTextField(
        name, { onName(it.take(CleanText.MAX_NAME)) }, label = { Text(label) }, placeholder = { Text(placeholder) }, singleLine = true,
    )
}
