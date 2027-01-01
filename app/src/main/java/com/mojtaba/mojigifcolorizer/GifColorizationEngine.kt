package com.mojtaba.mojigifcolorizer

import android.graphics.Bitmap
import com.bumptech.glide.gifdecoder.GifDecoder
import com.bumptech.glide.gifdecoder.StandardGifDecoder
import com.squareup.gifencoder.GifEncoder
import com.squareup.gifencoder.ImageOptions
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

internal data class GifInfo(
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val totalDurationMs: Long,
    val isGrayscale: Boolean
)

internal object GifColorizationEngine {
    private const val GIF_HEADER_AND_SCREEN_BYTES = 13L
    private const val NETSCAPE_EXTENSION_BYTES = 19L

    private val bitmapProvider = object : GifDecoder.BitmapProvider {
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

    fun inspect(data: ByteArray): GifInfo {
        val decoder = StandardGifDecoder(bitmapProvider)
        try {
            val status = decoder.read(data)
            if (status != GifDecoder.STATUS_OK) {
                throw IllegalArgumentException("فایل انتخاب‌شده GIF معتبر نیست یا کامل خوانده نشد.")
            }
            val count = decoder.frameCount
            val width = decoder.width
            val height = decoder.height
            if (count < 2) {
                throw IllegalArgumentException("این فایل GIF متحرک نیست؛ باید حداقل دو فریم داشته باشد.")
            }
            if (!GifProcessingPolicy.isSafeFrameSize(width, height)) {
                throw IllegalArgumentException("ابعاد هر فریم بیش از حد مجاز برای حافظه گوشی است.")
            }

            var duration = 0L
            var grayscale = true
            for (index in 0 until count) {
                decoder.advance()
                val frame = decoder.nextFrame
                    ?: throw IllegalArgumentException("فریم " + (index + 1) + " قابل رمزگشایی نیست.")
                if (decoder.status != GifDecoder.STATUS_OK) {
                    throw IllegalArgumentException("خطا در خواندن فریم " + (index + 1) + " GIF.")
                }
                duration += GifProcessingPolicy.normalizedDelay(decoder.getDelay(index))
                val pixels = IntArray(width * height)
                frame.getPixels(pixels, 0, width, 0, 0, width, height)
                if (!GifProcessingPolicy.isGrayscale(pixels)) grayscale = false
            }

            return GifInfo(width, height, count, duration, grayscale)
        } finally {
            decoder.clear()
        }
    }

    fun process(
        input: ByteArray,
        outputFile: File,
        colorizer: DdColorizer,
        onProgress: (completed: Int, total: Int) -> Unit
    ) {
        val decoder = StandardGifDecoder(bitmapProvider)
        var outputStream: BufferedOutputStream? = null
        var removeLoopExtension = false
        try {
            val status = decoder.read(input)
            if (status != GifDecoder.STATUS_OK || decoder.frameCount < 2) {
                throw IllegalArgumentException("این فایل GIF متحرک و قابل پردازش نیست.")
            }

            val width = decoder.width
            val height = decoder.height
            if (!GifProcessingPolicy.isSafeFrameSize(width, height)) {
                throw IllegalArgumentException("ابعاد هر فریم بیش از حد مجاز برای حافظه گوشی است.")
            }

            val totalFrames = decoder.frameCount
            val inputLoopCount = decoder.netscapeLoopCount
            removeLoopExtension = inputLoopCount < 0
            val encoderLoopCount = if (inputLoopCount < 0) 0 else inputLoopCount

            outputFile.parentFile?.let {
                if (!it.exists() && !it.mkdirs()) throw IllegalStateException("ساخت پوشه خروجی ناموفق بود.")
            }
            outputStream = BufferedOutputStream(FileOutputStream(outputFile))
            val encoder = GifEncoder(outputStream, width, height, encoderLoopCount)

            for (frameIndex in 0 until totalFrames) {
                if (Thread.currentThread().isInterrupted) {
                    throw InterruptedException("پردازش GIF لغو شد.")
                }

                decoder.advance()
                val delay = GifProcessingPolicy.normalizedDelay(decoder.nextDelay)
                val frame = decoder.nextFrame
                    ?: throw IllegalStateException("فریم " + (frameIndex + 1) + " قابل رمزگشایی نیست.")
                if (decoder.status != GifDecoder.STATUS_OK) {
                    throw IllegalStateException("خطا در رمزگشایی فریم " + (frameIndex + 1) + ".")
                }

                val originalPixels = IntArray(width * height)
                frame.getPixels(originalPixels, 0, width, 0, 0, width, height)
                if (!GifProcessingPolicy.isGrayscale(originalPixels)) {
                    throw IllegalArgumentException(
                        "در فریم " + (frameIndex + 1) + " رنگ تشخیص داده شد؛ ورودی باید کاملاً سیاه‌وسفید باشد."
                    )
                }

                val colorized = colorizer.colorize(frame)
                try {
                    val pixels = IntArray(width * height)
                    colorized.getPixels(pixels, 0, width, 0, 0, width, height)
                    val rows = Array(height) { y ->
                        IntArray(width) { x -> pixels[y * width + x] and 0x00FFFFFF }
                    }
                    val options = ImageOptions().setDelay(delay.toLong(), TimeUnit.MILLISECONDS)
                    encoder.addImage(rows, options)
                } finally {
                    colorized.recycle()
                }
                onProgress(frameIndex + 1, totalFrames)
            }

            encoder.finishEncoding()
            outputStream.flush()
        } catch (error: Exception) {
            outputFile.delete()
            throw error
        } finally {
            try {
                outputStream?.close()
            } finally {
                decoder.clear()
            }
        }

        if (removeLoopExtension) removeFirstNetscapeLoopExtension(outputFile)
        if (!outputFile.isFile || outputFile.length() == 0L) {
            throw IllegalStateException("فایل GIF خروجی ساخته نشد.")
        }
    }

    private fun removeFirstNetscapeLoopExtension(file: File) {
        val extension = byteArrayOf(0x21, 0xFF.toByte(), 0x0B) +
            "NETSCAPE2.0".toByteArray(StandardCharsets.US_ASCII) +
            byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00)
        RandomAccessFile(file, "rw").use { random ->
            if (random.length() < GIF_HEADER_AND_SCREEN_BYTES + NETSCAPE_EXTENSION_BYTES) return
            random.seek(GIF_HEADER_AND_SCREEN_BYTES)
            val actual = ByteArray(extension.size)
            random.readFully(actual)
            if (!actual.contentEquals(extension)) return

            var readPosition = GIF_HEADER_AND_SCREEN_BYTES + NETSCAPE_EXTENSION_BYTES
            var writePosition = GIF_HEADER_AND_SCREEN_BYTES
            val buffer = ByteArray(64 * 1024)
            val end = random.length()
            while (readPosition < end) {
                random.seek(readPosition)
                val wanted = minOf(buffer.size.toLong(), end - readPosition).toInt()
                val count = random.read(buffer, 0, wanted)
                if (count <= 0) break
                random.seek(writePosition)
                random.write(buffer, 0, count)
                readPosition += count
                writePosition += count
            }
            random.setLength(end - NETSCAPE_EXTENSION_BYTES)
        }
    }
}
