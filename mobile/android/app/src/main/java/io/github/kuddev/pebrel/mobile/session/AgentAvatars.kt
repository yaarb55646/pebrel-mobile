package io.github.kuddev.pebrel.mobile.session

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.coroutines.coroutineContext

internal class AgentAvatars(directoryPath: () -> File) {
    constructor(directory: File) : this({ directory })

    private val directory by lazy(directoryPath)
    private val lock = Mutex()
    private var loaded = false
    private val current = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val images = current.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) { lock.withLock { loadFromDisk() } }

    suspend fun prepare(open: () -> InputStream?): Bitmap? = withContext(Dispatchers.IO) {
        lock.withLock {
            loadFromDisk()
            var source: File? = null
            try {
                val stream = open() ?: return@withLock null
                stream.use {
                    if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create avatar directory")
                    val input = File.createTempFile("avatar-source-", ".tmp", directory).also { source = it }
                    writeBounded(it, input)
                    decode(input)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } finally {
                source?.delete()
            }
        }
    }

    suspend fun replace(kind: String, decoded: Bitmap, crop: AvatarCrop): Boolean {
        if (kind !in kinds) return false
        return withContext(Dispatchers.IO) {
            lock.withLock {
                loadFromDisk()
                var pending: File? = null
                try {
                    val avatar = Bitmap.createBitmap(avatarSize, avatarSize, Bitmap.Config.ARGB_8888).also {
                        Canvas(it).drawBitmap(
                            decoded, crop.sourceRect(decoded.width, decoded.height),
                            Rect(0, 0, avatarSize, avatarSize), Paint(Paint.FILTER_BITMAP_FLAG),
                        )
                    }
                    val output = File.createTempFile("avatar-write-", ".tmp", directory).also { pending = it }
                    FileOutputStream(output).use {
                        if (!avatar.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("Cannot encode avatar")
                        it.fd.sync()
                    }
                    ensureActive()
                    Files.move(output.toPath(), file(kind).toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
                    current.value = current.value + (kind to avatar)
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                } finally {
                    pending?.delete()
                }
            }
        }
    }

    suspend fun restore(kind: String): Boolean {
        if (kind !in kinds) return false
        return withContext(Dispatchers.IO) {
            lock.withLock {
                loadFromDisk()
                try {
                    ensureActive()
                    Files.deleteIfExists(file(kind).toPath())
                    current.value = current.value - kind
                    true
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
        }
    }

    private fun loadFromDisk() {
        if (loaded) return
        // A previous process can die before its import's finally block.
        directory.listFiles()?.filter { it.name.startsWith("avatar-") && it.name.endsWith(".tmp") }
            ?.forEach { it.delete() }
        current.value = kinds.mapNotNull { kind ->
            val image = file(kind)
            if (image.length() !in 1..maxInputBytes.toLong()) return@mapNotNull null
            val bitmap = try { decode(image) } catch (_: IOException) { null }
                catch (_: IllegalArgumentException) { null }
            bitmap?.let { kind to it }
        }.toMap()
        loaded = true
    }

    private fun file(kind: String) = File(directory, "$kind.png")

    private suspend fun writeBounded(stream: InputStream, target: File) {
        FileOutputStream(target).use { output ->
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                coroutineContext.ensureActive()
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxInputBytes) throw IOException("Avatar input is too large")
                output.write(buffer, 0, count)
            }
        }
    }

    private fun decode(file: File): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) return decodeOriented(file)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (!validBounds(bounds.outWidth, bounds.outHeight)) return null
        val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            val edge = maxOf(bounds.outWidth, bounds.outHeight)
            while (edge / inSampleSize.coerceAtLeast(1) > decodedMaxEdge) {
                inSampleSize = inSampleSize.coerceAtLeast(1) * 2
            }
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null
        val orientation = try {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val transform = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            }
        }
        if (transform.isIdentity) return decoded
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, transform, true).also {
            if (it !== decoded) decoded.recycle()
        }
    }

    @RequiresApi(28)
    private fun decodeOriented(file: File): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            if (!validBounds(width, height)) throw IOException("Unsupported avatar dimensions")
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(width, height)
            if (longest > decodedMaxEdge) decoder.setTargetSize(
                (width * decodedMaxEdge / longest).coerceAtLeast(1),
                (height * decodedMaxEdge / longest).coerceAtLeast(1),
            )
        }

    private fun validBounds(width: Int, height: Int) = width in 1..maxSourceEdge && height in 1..maxSourceEdge &&
        width.toLong() * height <= maxSourcePixels

    companion object {
        val kinds = listOf("codex", "claude", "pi")
        private const val avatarSize = 256
        private const val decodedMaxEdge = 768
        private const val maxSourceEdge = 24_000
        private const val maxSourcePixels = 64_000_000L
        private const val maxInputBytes = 16 * 1024 * 1024

    }
}
