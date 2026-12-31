package com.mojtaba.mojigifcolorizer

import android.graphics.Bitmap
import android.graphics.Rect
import com.bumptech.glide.gifdecoder.GifDecoder
import com.bumptech.glide.gifdecoder.StandardGifDecoder
import com.github.penfeizhou.animation.loader.FileLoader
import com.github.penfeizhou.animation.loader.Loader
import com.github.penfeizhou.animation.webp.decode.WebPDecoder
import java.io.Closeable
import java.io.File
import java.io.FileInputStream

internal enum class AnimationFormat(val extension: String, val mimeType: String, val title: String) {
    GIF("gif", "image/gif", "GIF"),
    WEBP("webp", "image/webp", "WebP");

    companion object {
        fun detect(file: File): AnimationFormat {
            val header = ByteArray(12)
            var read = 0
            FileInputStream(file).use { input ->
                while (read < header.size) {
                    val count = input.read(header, read, header.size - read)
                    if (count < 0) break
                    read += count
                }
            }
            if (read >= 6) {
                val signature = String(header, 0, 6, Charsets.US_ASCII)
                if (signature == "GIF87a" || signature == "GIF89a") return GIF
            }
            if (read >= 12 &&
                String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WEBP"
            ) return WEBP
            throw IllegalArgumentException("فرمت فایل پشتیبانی نمی‌شود؛ فایل باید GIF یا WebP معتبر باشد.")
        }
    }
}

internal data class AnimationMetadata(
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val totalDurationMs: Long,
    val isGrayscale: Boolean,
    val format: AnimationFormat,
    val loopCount: Int
)

internal data class AnimationFrame(
    val bitmap: Bitmap,
    val durationMs: Int,
    val ownedBitmap: Boolean
) {
    fun release() {
        if (ownedBitmap && !bitmap.isRecycled) bitmap.recycle()
    }
}

internal interface AnimationFrameReader : Closeable {
    val width: Int
    val height: Int
    val frameCount: Int
    val loopCount: Int
    fun nextFrame(): AnimationFrame
}

internal object AnimationFrameReaders {
    private val gifBitmapProvider = object : GifDecoder.BitmapProvider {
        override fun obtain(width: Int, height: Int, config: Bitmap.Config): Bitmap =
            Bitmap.createBitmap(width, height, config)
        override fun obtainByteArray(size: Int): ByteArray = ByteArray(size)
        override fun obtainIntArray(size: Int): IntArray = IntArray(size)
        override fun release(bitmap: Bitmap) {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        override fun release(bytes: ByteArray) = Unit
        override fun release(array: IntArray) = Unit
    }

    fun open(file: File): AnimationFrameReader =
        when (AnimationFormat.detect(file)) {
            AnimationFormat.GIF -> GifFrameReader(file)
            AnimationFormat.WEBP -> WebPFrameReader(file)
        }

    fun inspect(file: File): AnimationMetadata {
        val format = AnimationFormat.detect(file)
        val reader = open(file)
        try {
            var duration = 0L
            var grayscale = true
            repeat(reader.frameCount) {
                val frame = reader.nextFrame()
                try {
                    val pixels = IntArray(reader.width * reader.height)
                    frame.bitmap.getPixels(pixels, 0, reader.width, 0, 0, reader.width, reader.height)
                    if (!GifProcessingPolicy.isGrayscale(pixels)) grayscale = false
                    duration += frame.durationMs.toLong()
                } finally {
                    frame.release()
                }
            }
            return AnimationMetadata(
                reader.width, reader.height, reader.frameCount, duration,
                grayscale, format, reader.loopCount
            )
        } finally {
            reader.close()
        }
    }

    private class GifFrameReader(file: File) : AnimationFrameReader {
        private val decoder = StandardGifDecoder(gifBitmapProvider)
        private var nextIndex = 0
        override val width: Int
        override val height: Int
        override val frameCount: Int
        override val loopCount: Int

        init {
            val status = decoder.read(file.readBytes())
            if (status != GifDecoder.STATUS_OK) {
                decoder.clear()
                throw IllegalArgumentException("فایل GIF معتبر نیست یا فریم‌های آن قابل خواندن نیستند.")
            }
            width = decoder.width
            height = decoder.height
            frameCount = decoder.frameCount
            loopCount = decoder.netscapeLoopCount
            if (frameCount < 2) {
                decoder.clear()
                throw IllegalArgumentException("فایل انتخاب‌شده انیمیشن متحرک نیست؛ حداقل دو فریم لازم است.")
            }
            if (!GifProcessingPolicy.isSafeFrameSize(width, height)) {
                decoder.clear()
                throw IllegalArgumentException("ابعاد فریم برای حافظه گوشی بیش از حد مجاز است.")
            }
        }

        override fun nextFrame(): AnimationFrame {
            check(nextIndex < frameCount) { "همه فریم‌ها خوانده شده‌اند." }
            decoder.advance()
            if (decoder.status != GifDecoder.STATUS_OK) {
                throw IllegalArgumentException("خواندن فریم " + (nextIndex + 1) + " از GIF ناموفق بود.")
            }
            val bitmap = decoder.nextFrame
                ?: throw IllegalArgumentException("فریم " + (nextIndex + 1) + " از GIF خالی است.")
            val delay = GifProcessingPolicy.normalizedDelay(decoder.nextDelay)
            nextIndex++
            return AnimationFrame(bitmap, delay, false)
        }

        override fun close() { decoder.clear() }
    }

    private class WebPFrameReader(file: File) : AnimationFrameReader {
        private val decoder = IndexedWebPDecoder(FileLoader(file.absolutePath))
        private var nextIndex = 0
        private val bounds: Rect
        override val width: Int
        override val height: Int
        override val frameCount: Int
        override val loopCount: Int

        init {
            bounds = decoder.prepare()
            width = bounds.width()
            height = bounds.height()
            frameCount = decoder.getFrameCount()
            loopCount = decoder.readLoopCount()
            if (width <= 0 || height <= 0 || frameCount < 2) {
                decoder.disposeDecoder()
                throw IllegalArgumentException("فایل WebP انتخاب‌شده انیمیشن متحرک معتبر نیست.")
            }
            if (!GifProcessingPolicy.isSafeFrameSize(width, height)) {
                decoder.disposeDecoder()
                throw IllegalArgumentException("ابعاد فریم WebP برای حافظه گوشی بیش از حد مجاز است.")
            }
        }

        override fun nextFrame(): AnimationFrame {
            check(nextIndex < frameCount) { "همه فریم‌ها خوانده شده‌اند." }
            val sourceFrame = decoder.getFrame(nextIndex)
                ?: throw IllegalArgumentException("اطلاعات فریم WebP ناقص است.")
            val bitmap = decoder.renderCompositeFrame(nextIndex, width, height)
            val delay = GifProcessingPolicy.normalizedDelay(sourceFrame.frameDuration)
            nextIndex++
            return AnimationFrame(bitmap, delay, true)
        }

        override fun close() { decoder.disposeDecoder() }
    }

    private class IndexedWebPDecoder(loader: Loader) : WebPDecoder(loader, null) {
        fun prepare(): Rect = getBounds()
        fun readLoopCount(): Int = getLoopCount()

        fun renderCompositeFrame(index: Int, width: Int, height: Int): Bitmap {
            frameIndex = index
            val frame = getFrame(index)
                ?: throw IllegalArgumentException("فریم WebP وجود ندارد.")
            renderFrame(frame)
            val buffer = frameBuffer
                ?: throw IllegalStateException("بافر رمزگشایی WebP آماده نیست.")
            buffer.rewind()
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                bitmap.copyPixelsFromBuffer(buffer)
            } catch (error: Exception) {
                bitmap.recycle()
                throw error
            } finally {
                buffer.rewind()
            }
            return bitmap
        }

        fun disposeDecoder() {
            if (getFrameCount() > 0) runCatching { getFrameBitmap(0)?.recycle() }
        }
    }
}
