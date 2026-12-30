package com.offlinewardrobe.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * App-private image files named by the SHA-256 of their bytes, so the same photo is stored once
 * however many garments use it, and a stored file is never rewritten.
 */
class ImageStore(root: File, private val now: () -> Long = System::currentTimeMillis) {
    private val images = File(root, "images")
    private val quarantine = File(root, "quarantine")

    data class Stored(val ref: ImageRef, val bytes: Long, val lastModified: Long)

    data class SweepReport(val quarantined: Int, val quarantinedBytes: Long, val recovered: Int, val purged: Int)

    fun put(kind: ImageKind, extension: String, input: InputStream, maxBytes: Long = MAX_IMAGE_BYTES): String {
        val dir = dir(images, kind)
        val temp = File.createTempFile("in-", ".part", dir)
        try {
            val sha = temp.outputStream().use { out ->
                copyHashed(input, out, maxBytes).also { out.fd.sync() } // On disk before any row points at it.
            }
            val name = "$sha.${extension.lowercase()}"
            require(isSafeName(name)) { "Unsupported image type" }
            val target = File(dir, name)
            // The name promises the content. A different length means an earlier copy was cut short, so replace it.
            if (target.exists() && target.length() == temp.length()) {
                // Fresh timestamp keeps a file that is about to be referenced out of the next sweep.
                target.setLastModified(now())
            } else if (!temp.renameTo(target)) {
                throw IOException("Could not store image")
            }
            return name
        } finally {
            temp.delete()
        }
    }

    fun file(ref: ImageRef): File {
        require(isSafeName(ref.name)) { "Bad image name" }
        return File(File(images, ref.kind.dir), ref.name)
    }

    fun exists(ref: ImageRef): Boolean = isSafeName(ref.name) && file(ref).isFile

    fun list(): List<Stored> = listIn(images)

    /**
     * Two-step clean-up. Files nothing refers to are moved to a holding folder, and only deleted
     * after [holdMillis]. A referenced file found in the holding folder is moved back.
     * New files are left alone for [graceMillis] so a save in progress is never touched.
     */
    fun sweep(
        referenced: Set<ImageRef>,
        graceMillis: Long = GRACE_MILLIS,
        holdMillis: Long = HOLD_MILLIS,
    ): SweepReport {
        val time = now()
        var recovered = 0
        var purged = 0
        for (held in listIn(quarantine)) {
            val file = File(File(quarantine, held.ref.kind.dir), held.ref.name)
            if (held.ref in referenced) {
                val target = file(held.ref)
                target.parentFile!!.mkdirs()
                if (!target.exists() && file.renameTo(target)) recovered++
            } else if (time - held.lastModified >= holdMillis && file.delete()) {
                purged++
            }
        }
        var moved = 0
        var bytes = 0L
        for (stored in list()) {
            if (stored.ref in referenced || time - stored.lastModified < graceMillis) continue
            val target = File(dir(quarantine, stored.ref.kind), stored.ref.name)
            target.delete()
            if (file(stored.ref).renameTo(target)) {
                target.setLastModified(time) // The holding period starts now.
                moved++
                bytes += stored.bytes
            }
        }
        // Leftovers from an interrupted write.
        for (kind in ImageKind.entries) {
            File(images, kind.dir).listFiles { f -> f.name.endsWith(".part") }.orEmpty()
                .filter { time - it.lastModified() >= graceMillis }.forEach { it.delete() }
        }
        return SweepReport(moved, bytes, recovered, purged)
    }

    /** Which of these files exist, after moving any back out of the holding folder. */
    fun recover(refs: Set<ImageRef>): Set<ImageRef> = refs.filterTo(HashSet()) { ref ->
        if (exists(ref)) return@filterTo true
        val held = File(File(quarantine, ref.kind.dir), ref.name)
        isSafeName(ref.name) && held.isFile && held.renameTo(File(dir(images, ref.kind), ref.name))
    }

    fun totalBytes(): Long = list().sumOf { it.bytes }

    private fun listIn(base: File): List<Stored> = ImageKind.entries.flatMap { kind ->
        File(base, kind.dir).listFiles().orEmpty().filter { it.isFile && isSafeName(it.name) }
            .map { Stored(ImageRef(kind, it.name), it.length(), it.lastModified()) }
    }

    private fun dir(base: File, kind: ImageKind) = File(base, kind.dir).apply { mkdirs() }

    companion object {
        const val MAX_IMAGE_BYTES = 40L * 1024 * 1024
        const val GRACE_MILLIS = 24L * 60 * 60 * 1000
        const val HOLD_MILLIS = 7 * GRACE_MILLIS
        private val safeName = Regex("[0-9a-f]{64}\\.(jpg|png|webp|heic)")

        fun isSafeName(name: String): Boolean = safeName.matches(name)

        fun shaOf(name: String): String = name.substringBefore('.')

        /** Copies and returns the SHA-256, stopping at [maxBytes]. */
        fun copyHashed(input: InputStream, output: java.io.OutputStream, maxBytes: Long): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw IOException("Image is larger than ${maxBytes / (1024 * 1024)} MB")
                digest.update(buffer, 0, n)
                output.write(buffer, 0, n)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
