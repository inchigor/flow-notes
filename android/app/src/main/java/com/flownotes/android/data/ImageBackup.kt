package com.flownotes.android.data

import java.io.BufferedInputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal object ImageBackup {
    private const val METADATA = "notes.json"
    private const val MAX_METADATA = 32 * 1024 * 1024
    // Budget for the entire ZIP, including headers. Smaller images can share the same space.
    private const val MAX_ARCHIVE_BYTES = MAX_METADATA + 20L * MAX_IMAGE

    fun read(
        input: InputStream,
        now: Long,
        images: NoteImages,
        scratch: File,
        maxArchiveBytes: Long = MAX_ARCHIVE_BYTES,
    ): List<Note> {
        val buffered = BufferedInputStream(input)
        buffered.mark(4)
        val isZip = buffered.read() == 'P'.code && buffered.read() == 'K'.code &&
            buffered.read() == 3 && buffered.read() == 4
        buffered.reset()
        if (!isZip) return NoteJson.read(buffered, now)
        val temp = File.createTempFile("flow-notes-", ".part", scratch)
        try {
            temp.outputStream().use { output ->
                val buffer = ByteArray(32 * 1024)
                var remaining = minOf(maxArchiveBytes, MAX_ARCHIVE_BYTES)
                while (true) {
                    val count = buffered.read(buffer)
                    if (count < 0) break
                    require(count <= remaining) { "Backup archive is too large" }
                    output.write(buffer, 0, count)
                    remaining -= count
                }
            }
            return ZipFile(temp).use { archive ->
                val entries = archive.entries()
                require(entries.hasMoreElements())
                val metadata = entries.nextElement()
                require(metadata.name == METADATA && metadata.size in 1..MAX_METADATA.toLong())
                val notes = archive.readChecked(metadata) { NoteJson.read(it, now, withImages = true) }
                val expected = notes.mapNotNull { it.image }.toMutableSet()
                require(archive.size() == expected.size + 1)
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val id = entry.name.removePrefix("images/")
                    require(!entry.isDirectory && entry.name == "images/$id" && expected.remove(id))
                    require(entry.size in 1..MAX_IMAGE.toLong())
                    archive.readChecked(entry) { images.install(it, id) }
                }
                require(expected.isEmpty())
                notes
            }
        } finally {
            temp.delete()
        }
    }

    private fun <T> ZipFile.readChecked(entry: ZipEntry, read: (InputStream) -> T): T =
        CheckedInputStream(getInputStream(entry), CRC32()).use { input ->
            read(input).also { require(input.checksum.value == entry.crc) { "Invalid backup checksum" } }
        }

    fun write(output: OutputStream, notes: List<Note>, now: Long, images: NoteImages) {
        ZipOutputStream(output).use { archive ->
            archive.setLevel(0)
            archive.putNextEntry(ZipEntry(METADATA))
            val nonClosing = object : FilterOutputStream(archive) {
                private var written = 0

                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    require(length <= MAX_METADATA - written) { "Backup metadata is too large" }
                    out.write(bytes, offset, length)
                    written += length
                }

                override fun close() = flush()
            }
            NoteJson.write(nonClosing, notes, now, withImages = true)
            archive.closeEntry()
            for (id in notes.mapNotNull { it.image }.toSortedSet()) {
                require(images.matches(id)) { "Image checksum differs" }
                archive.putNextEntry(ZipEntry("images/$id"))
                images.original(id).inputStream().use { copyImage(it, archive) }
                archive.closeEntry()
            }
        }
    }
}
