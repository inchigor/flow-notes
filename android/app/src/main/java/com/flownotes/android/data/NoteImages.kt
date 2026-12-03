package com.flownotes.android.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex

internal const val MAX_IMAGE = 24 * 1024 * 1024
internal val imageIdPattern = Regex("[0-9a-f]{64}")
private const val THUMB_PIXELS = 360
private const val MAX_PIXELS = 100_000_000L
private val formats = setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/heic", "image/heif", "image/bmp")

internal class NoteImages(private val root: File) {
    val gate = Mutex()
    val undo = mutableMapOf<String, String>()
    private val dir get() = root.apply { check(isDirectory || mkdirs()) }

    fun original(id: String): File {
        require(imageIdPattern.matches(id))
        return File(dir, id)
    }

    fun contains(id: String) = original(id).isFile

    fun bytes(id: String): ByteArray = original(id).inputStream().use { input ->
        val size = input.channel.size()
        require(size in 1..MAX_IMAGE.toLong())
        val data = ByteArray(size.toInt())
        java.io.DataInputStream(input).readFully(data)
        require(input.read() == -1 && hashImage(data) == id)
        data
    }

    fun install(input: InputStream, expected: String? = null): String {
        val temp = File(dir, ".part-${UUID.randomUUID()}")
        val thumbnail = File(dir, ".part-${UUID.randomUUID()}")
        try {
            val checksum = MessageDigest.getInstance("SHA-256")
            val size = FileOutputStream(temp).use { output ->
                val result = copyImage(DigestInputStream(input, checksum), output)
                output.fd.sync()
                result
            }
            require(size > 0)
            val id = checksum.digest().hexImage()
            require(expected == null || expected == id)
            val original = original(id)
            if (original.isFile && matches(id)) return id
            writeThumbnail(temp, thumbnail)
            check(thumbnail.renameTo(File(dir, "$id.png")))
            check(temp.renameTo(original))
            syncDirectory(dir)
            return id
        } finally {
            temp.delete()
            thumbnail.delete()
        }
    }

    fun matches(id: String): Boolean {
        return runCatching {
            val checksum = MessageDigest.getInstance("SHA-256")
            val count = original(id).inputStream().use { input ->
                copyImage(DigestInputStream(input, checksum), null)
            }
            count > 0 && checksum.digest().hexImage() == id
        }.getOrDefault(false)
    }

    fun load(id: String, full: Boolean, limit: Int = 2560): Bitmap? {
        val original = original(id)
        if (!original.isFile) return null
        if (full) return decode(original, limit)
        val cached = File(dir, "$id.png")
        return BitmapFactory.decodeFile(cached.path) ?: decode(original, THUMB_PIXELS)
    }

    fun collect(keep: Set<String>) {
        val before = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)
        for (file in dir.listFiles().orEmpty()) {
            val id = file.name.removeSuffix(".png")
            val staged = file.name.startsWith(".part-") &&
                runCatching { UUID.fromString(file.name.removePrefix(".part-")) }.isSuccess
            if (file.isFile && file.lastModified() in 1 until before &&
                (staged || (imageIdPattern.matches(id) && id !in keep))) file.delete()
        }
    }

    private fun writeThumbnail(input: File, output: File) {
        val bitmap = requireNotNull(decode(input, THUMB_PIXELS))
        try {
            FileOutputStream(output).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                it.fd.sync()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun decode(file: File, pixels: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                require(info.mimeType in formats && validSize(width, height))
                val factor = minOf(1.0, pixels.toDouble() / maxOf(width, height))
                decoder.setTargetSize(maxOf(1, (width * factor).toInt()), maxOf(1, (height * factor).toInt()))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        require(bounds.outMimeType in formats && validSize(bounds.outWidth, bounds.outHeight))
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > pixels) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        return applyExifOrientation(file, bitmap)
    }

    private fun validSize(width: Int, height: Int): Boolean =
        width in 1..32768 && height in 1..32768 && width.toLong() * height <= MAX_PIXELS
}

internal fun hashImage(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).hexImage()

private fun ByteArray.hexImage(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

internal fun copyImage(input: InputStream, output: java.io.OutputStream?): Int {
    val buffer = ByteArray(32 * 1024)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        require(total <= MAX_IMAGE) { "Image is too large" }
        output?.write(buffer, 0, count)
    }
    return total
}

private fun syncDirectory(dir: File) {
    val fd = android.system.Os.open(dir.path, android.system.OsConstants.O_RDONLY, 0)
    try {
        android.system.Os.fsync(fd)
    } finally {
        android.system.Os.close(fd)
    }
}

private fun applyExifOrientation(file: File, bitmap: Bitmap): Bitmap {
    val exif = runCatching { ExifInterface(file) }.getOrNull() ?: return bitmap
    val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return bitmap
    }
    val corrected = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (corrected !== bitmap) bitmap.recycle()
    return corrected
}
