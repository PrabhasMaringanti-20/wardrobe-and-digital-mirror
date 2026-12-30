package com.offlinewardrobe.core

import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException

/**
 * A second copy of every row, rewritten after each change. Photos are not copied: they already sit outside the database.
 * It guards against a damaged database, not against a lost phone. Backups do that.
 */
class SafetyCopy(private val file: File) {
    sealed interface Content {
        data object None : Content
        data object Damaged : Content
        data class Wardrobe(val snapshot: WardrobeSnapshot) : Content
    }

    /** Never fails the owner's change: the database already holds it. */
    fun write(snapshot: WardrobeSnapshot): Boolean {
        val temp = File(file.path + ".part")
        return try {
            file.parentFile?.mkdirs()
            temp.outputStream().use { out ->
                out.write(BackupArchive.json.encodeToString(WardrobeSnapshot.serializer(), snapshot).toByteArray())
                out.fd.sync()
            }
            temp.renameTo(file)
        } catch (_: IOException) {
            false
        }.also { written ->
            // An old copy is still useful, except after everything was deleted on purpose: it would bring items back.
            if (!written) { temp.delete(); if (snapshot.garments.isEmpty()) file.delete() }
        }
    }

    fun read(): Content {
        if (!file.isFile) return Content.None
        return try {
            Content.Wardrobe(BackupArchive.json.decodeFromString(WardrobeSnapshot.serializer(), file.readText()))
        } catch (_: IOException) {
            Content.Damaged
        } catch (_: SerializationException) {
            Content.Damaged
        } catch (_: IllegalArgumentException) {
            Content.Damaged
        }
    }
}
