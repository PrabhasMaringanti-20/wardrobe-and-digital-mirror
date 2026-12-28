package com.offlinewardrobe.app.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import com.offlinewardrobe.core.Category
import com.offlinewardrobe.core.CleanState
import com.offlinewardrobe.core.CropRect
import com.offlinewardrobe.core.Garment
import com.offlinewardrobe.core.LaundryState
import com.offlinewardrobe.core.Outfit
import com.offlinewardrobe.core.OutfitItem
import com.offlinewardrobe.core.Slot
import com.offlinewardrobe.core.WardrobeSnapshot
import com.offlinewardrobe.core.WearEvent
import com.offlinewardrobe.core.WearKind

@Entity(tableName = "category")
data class CategoryRow(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo("default_slot") val defaultSlot: Slot,
    @ColumnInfo("sort_order") val sortOrder: Int,
)

@Entity(
    tableName = "garment",
    foreignKeys = [ForeignKey(CategoryRow::class, ["id"], ["category_id"])],
    indices = [Index("category_id")],
)
data class GarmentRow(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo("category_id") val categoryId: String,
    val slot: Slot,
    @ColumnInfo("original_file") val originalFile: String,
    @ColumnInfo("crop_file") val cropFile: String,
    @ColumnInfo("crop_left") val cropLeft: Float,
    @ColumnInfo("crop_top") val cropTop: Float,
    @ColumnInfo("crop_right") val cropRight: Float,
    @ColumnInfo("crop_bottom") val cropBottom: Float,
    @ColumnInfo("hide_background") val hideBackground: Boolean,
    @ColumnInfo("colour_key") val colourKey: String,
    @ColumnInfo("colour_hex") val colourHex: String,
    @ColumnInfo("colour_confirmed") val colourConfirmed: Boolean,
    /** Comma separated. Tags are cleaned on entry and cannot contain commas. */
    val tags: String,
    val favourite: Boolean,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(tableName = "outfit")
data class OutfitRow(
    @PrimaryKey val id: String,
    val name: String,
    val favourite: Boolean,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "outfit_item",
    primaryKeys = ["outfit_id", "slot"],
    foreignKeys = [
        ForeignKey(OutfitRow::class, ["id"], ["outfit_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(GarmentRow::class, ["id"], ["garment_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("garment_id")],
)
data class OutfitItemRow(
    @ColumnInfo("outfit_id") val outfitId: String,
    val slot: Slot,
    @ColumnInfo("garment_id") val garmentId: String,
    val position: Int,
)

@Entity(
    tableName = "wear_event",
    foreignKeys = [
        ForeignKey(OutfitRow::class, ["id"], ["outfit_id"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(GarmentRow::class, ["id"], ["garment_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("outfit_id"), Index("garment_id"), Index("epoch_day")],
)
data class WearEventRow(
    @PrimaryKey val id: String,
    @ColumnInfo("epoch_day") val epochDay: Long,
    val kind: WearKind,
    @ColumnInfo("outfit_id") val outfitId: String?,
    @ColumnInfo("garment_id") val garmentId: String?,
)

@Entity(
    tableName = "clean_state",
    foreignKeys = [ForeignKey(GarmentRow::class, ["id"], ["garment_id"], onDelete = ForeignKey.CASCADE)],
)
data class CleanStateRow(
    @PrimaryKey @ColumnInfo("garment_id") val garmentId: String,
    val state: LaundryState,
    @ColumnInfo("changed_at") val changedAt: Long,
)

@Dao
abstract class WardrobeDao {
    @Query("SELECT * FROM category ORDER BY sort_order, id") protected abstract suspend fun categories(): List<CategoryRow>
    @Query("SELECT * FROM garment ORDER BY created_at, id") protected abstract suspend fun garments(): List<GarmentRow>
    @Query("SELECT * FROM outfit ORDER BY created_at, id") protected abstract suspend fun outfits(): List<OutfitRow>
    @Query("SELECT * FROM outfit_item ORDER BY outfit_id, position") protected abstract suspend fun outfitItems(): List<OutfitItemRow>
    @Query("SELECT * FROM wear_event ORDER BY epoch_day, id") protected abstract suspend fun wearEvents(): List<WearEventRow>
    @Query("SELECT * FROM clean_state ORDER BY garment_id") protected abstract suspend fun cleanStates(): List<CleanStateRow>

    @Upsert protected abstract suspend fun putCategories(rows: List<CategoryRow>)
    @Upsert protected abstract suspend fun putGarments(rows: List<GarmentRow>)
    @Upsert protected abstract suspend fun putOutfits(rows: List<OutfitRow>)
    @Upsert protected abstract suspend fun putOutfitItems(rows: List<OutfitItemRow>)
    @Upsert protected abstract suspend fun putWearEvents(rows: List<WearEventRow>)
    @Upsert protected abstract suspend fun putCleanStates(rows: List<CleanStateRow>)

    @Delete protected abstract suspend fun dropCategories(rows: List<CategoryRow>)
    @Delete protected abstract suspend fun dropGarments(rows: List<GarmentRow>)
    @Delete protected abstract suspend fun dropOutfits(rows: List<OutfitRow>)
    @Delete protected abstract suspend fun dropOutfitItems(rows: List<OutfitItemRow>)
    @Delete protected abstract suspend fun dropWearEvents(rows: List<WearEventRow>)
    @Delete protected abstract suspend fun dropCleanStates(rows: List<CleanStateRow>)

    /** All six tables, read together so the rows always agree with each other. */
    @Transaction
    open suspend fun read() = WardrobeSnapshot(
        categories().map { it.toModel() }, garments().map { it.toModel() }, outfits().map { it.toModel() },
        outfitItems().map { it.toModel() }, wearEvents().map { it.toModel() }, cleanStates().map { it.toModel() },
    )

    /**
     * Applies [change] and writes only the rows that differ, all or nothing.
     * Children are removed before parents and added after them, so foreign keys always hold.
     */
    @Transaction
    open suspend fun update(change: (WardrobeSnapshot) -> WardrobeSnapshot): Pair<WardrobeSnapshot, WardrobeSnapshot> {
        val before = read()
        val after = change(before)
        val items = Diff(before.outfitItems, after.outfitItems) { it.outfitId to it.slot }
        val events = Diff(before.wearEvents, after.wearEvents) { it.id }
        val states = Diff(before.cleanStates, after.cleanStates) { it.garmentId }
        val outfits = Diff(before.outfits, after.outfits) { it.id }
        val garments = Diff(before.garments, after.garments) { it.id }
        val categories = Diff(before.categories, after.categories) { it.id }
        dropOutfitItems(items.gone.map { it.toRow() })
        dropWearEvents(events.gone.map { it.toRow() })
        dropCleanStates(states.gone.map { it.toRow() })
        dropOutfits(outfits.gone.map { it.toRow() })
        dropGarments(garments.gone.map { it.toRow() })
        putCategories(categories.changed.map { it.toRow() })
        putGarments(garments.changed.map { it.toRow() })
        putOutfits(outfits.changed.map { it.toRow() })
        putOutfitItems(items.changed.map { it.toRow() })
        putWearEvents(events.changed.map { it.toRow() })
        putCleanStates(states.changed.map { it.toRow() })
        dropCategories(categories.gone.map { it.toRow() })
        return before to after
    }

    private class Diff<T, K>(before: List<T>, after: List<T>, key: (T) -> K) {
        private val old = before.associateBy(key)
        private val keys = after.mapTo(HashSet(), key)
        val gone = before.filter { key(it) !in keys }
        val changed = after.filter { old[key(it)] != it }
    }
}

@Database(
    entities = [CategoryRow::class, GarmentRow::class, OutfitRow::class, OutfitItemRow::class, WearEventRow::class, CleanStateRow::class],
    version = 1,
)
abstract class WardrobeDatabase : RoomDatabase() {
    abstract fun wardrobe(): WardrobeDao

    companion object {
        const val FILE = "wardrobe.db"
        val tables = arrayOf("category", "garment", "outfit", "outfit_item", "wear_event", "clean_state")
    }
}

private fun CategoryRow.toModel() = Category(id, name, defaultSlot, sortOrder)
private fun Category.toRow() = CategoryRow(id, name, defaultSlot, sortOrder)
private fun OutfitRow.toModel() = Outfit(id, name, favourite, createdAt, updatedAt)
private fun Outfit.toRow() = OutfitRow(id, name, favourite, createdAt, updatedAt)
private fun OutfitItemRow.toModel() = OutfitItem(outfitId, garmentId, slot, position)
private fun OutfitItem.toRow() = OutfitItemRow(outfitId, slot, garmentId, position)
private fun WearEventRow.toModel() = WearEvent(id, epochDay, kind, outfitId, garmentId)
private fun WearEvent.toRow() = WearEventRow(id, epochDay, kind, outfitId, garmentId)
private fun CleanStateRow.toModel() = CleanState(garmentId, state, changedAt)
private fun CleanState.toRow() = CleanStateRow(garmentId, state, changedAt)

private fun GarmentRow.toModel() = Garment(
    id, name, categoryId, slot, originalFile, cropFile, CropRect(cropLeft, cropTop, cropRight, cropBottom),
    hideBackground, colourKey, colourHex, colourConfirmed, tags.split(',').filter { it.isNotEmpty() },
    favourite, createdAt, updatedAt,
)

private fun Garment.toRow() = GarmentRow(
    id, name, categoryId, slot, originalFile, cropFile, crop.left, crop.top, crop.right, crop.bottom,
    hideBackground, colourKey, colourHex, colourConfirmed, tags.joinToString(","), favourite, createdAt, updatedAt,
)
