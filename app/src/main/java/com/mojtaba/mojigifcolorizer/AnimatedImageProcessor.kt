package com.mojtaba.mojigifcolorizer

import android.graphics.Bitmap
import com.squareup.gifencoder.GifEncoder
import com.squareup.gifencoder.ImageOptions
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

internal object AnimatedImageProcessor {
    fun process(
        inputFile: File,
        outputFile: File,
        outputFormat: AnimationFormat,
        colorizer: DdColorizer,
        upscaler: RealEsrganUpscaler?,
        onStage: (message: String) -> Unit = {},
        onFrameStarted: (current: Int, total: Int) -> Unit = { _, _ -> },
        onProgress: (completed: Int, total: Int) -> Unit
    ) {
        onStage("در حال باز کردن فایل و آماده‌سازی رمزگشای فریم‌ها…")
        val reader = AnimationFrameReaders.open(inputFile)
        val sourceLoopCount = reader.loopCount
        val scale = if (upscaler == null) 1 else 2
        val outputSize = try {
            val width = Math.multiplyExact(reader.width, scale)
            val height = Math.multiplyExact(reader.height, scale)
            require(GifProcessingPolicy.isSafeFrameSize(width, height)) {
                "ابعاد خروجی دوبرابرشده برای حافظه گوشی بیش از حد مجاز است."
            }
            width to height
        } catch (error: Exception) {
            reader.close()
            throw error
        }
        val expectedWidth = outputSize.first
        val expectedHeight = outputSize.second
        val expectedFrameCount = reader.frameCount
        var gifWriter: GifFrameWriter? = null
        var webpWriter: AnimatedWebPWriter? = null
        var encodedDurationMs = 0L
        var success = false

        try {
            onStage("رمزگشایی فریم‌ها آماده شد؛ در حال ساخت فایل خروجی…")
            when (outputFormat) {
                AnimationFormat.GIF -> gifWriter = GifFrameWriter(
                    outputFile, expectedWidth, expectedHeight,
                    if (sourceLoopCount < 0) 0 else sourceLoopCount
                )
                AnimationFormat.WEBP -> webpWriter = AnimatedWebPWriter(
                    outputFile, expectedWidth, expectedHeight, sourceLoopCount
                )
            }

            // Exact duplicate frames reuse the previous fully processed bitmap. This
            // skips both neural models for unchanged frames while retaining every frame
            // and its original duration in the output animation.
            val frameReuseCache = ExactFrameReuseCache()
            try {
                repeat(reader.frameCount) { index ->
                    if (Thread.currentThread().isInterrupted) {
                        throw InterruptedException("پردازش انیمیشن لغو شد.")
                    }
                    onFrameStarted(index + 1, reader.frameCount)
                    val sourceFrame = reader.nextFrame()
                    encodedDurationMs += sourceFrame.durationMs.toLong()
                    try {
                        val reused = frameReuseCache.find(sourceFrame.bitmap)
                        val processed = if (reused != null) {
                            onStage("فریم ${index + 1}: تصویر دقیقاً با فریم قبلی یکسان است؛ استفادهٔ مجدد از نتیجهٔ پردازش‌شده…")
                            reused
                        } else {
                            val colorized = colorizer.colorize(
                                sourceFrame.bitmap,
                                frameReuseCache.sourcePixels()
                            )
                            if (upscaler == null) {
                                frameReuseCache.remember(colorized)
                                colorized
                            } else {
                                try {
                                    onStage("فریم ${index + 1}: رنگ‌آمیزی کامل شد؛ اجرای ارتقای وضوح هوش مصنوعی ۲×…")
                                    val upscaled = upscaler.upscale(colorized) { completedTiles, totalTiles ->
                                        onStage(
                                            "فریم ${index + 1}: ارتقای وضوح هوش مصنوعی ۲×؛ " +
                                                "قطعه ${completedTiles} از ${totalTiles} تکمیل شد."
                                        )
                                    }
                                    frameReuseCache.remember(upscaled)
                                    upscaled
                                } finally {
                                    colorized.recycle()
                                }
                            }
                        }
                        when (outputFormat) {
                            AnimationFormat.GIF -> gifWriter?.addFrame(processed, sourceFrame.durationMs)
                            AnimationFormat.WEBP -> webpWriter?.addFrame(processed, sourceFrame.durationMs)
                        }
                    } finally {
                        sourceFrame.release()
                    }
                    onProgress(index + 1, reader.frameCount)
                }
            } finally {
                frameReuseCache.close()
            }

            when (outputFormat) {
                AnimationFormat.GIF -> gifWriter?.finish()
                AnimationFormat.WEBP -> webpWriter?.finish()
            }
            success = true
        } catch (error: Exception) {
            outputFile.delete()
            throw error
        } finally {
            runCatching { gifWriter?.close() }
            runCatching { webpWriter?.close() }
            reader.close()
            if (!success) outputFile.delete()
        }

        if (outputFormat == AnimationFormat.GIF && sourceLoopCount < 0) {
            removeFirstNetscapeLoopExtension(outputFile)
        }
        if (!outputFile.isFile || outputFile.length() == 0L) {
            outputFile.delete()
            throw IllegalStateException("فایل خروجی انیمیشن ساخته نشد.")
        }
        // Re-open and decode every output frame for both formats. A successful encoder
        // return alone does not prove that the saved animation is complete and readable.
        val verificationReader = AnimationFrameReaders.open(outputFile)
        var verifiedDurationMs = 0L
        try {
            if (verificationReader.width != expectedWidth ||
                verificationReader.height != expectedHeight ||
                verificationReader.frameCount != expectedFrameCount
            ) {
                throw IllegalStateException("ابعاد یا تعداد فریم‌های خروجی با ورودی مطابقت ندارد.")
            }
            repeat(verificationReader.frameCount) { index ->
                val verifiedFrame = verificationReader.nextFrame()
                verifiedDurationMs += verifiedFrame.durationMs.toLong()
                try {
                    if (verifiedFrame.bitmap.width != expectedWidth ||
                        verifiedFrame.bitmap.height != expectedHeight
                    ) {
                        throw IllegalStateException("ابعاد فریم " + (index + 1) + " خروجی معتبر نیست.")
                    }
                } finally {
                    verifiedFrame.release()
                }
            }
            if (verifiedDurationMs != encodedDurationMs) {
                throw IllegalStateException("مدت‌زمان نمایش فریم‌های خروجی با ورودی مطابقت ندارد.")
            }
        } finally {
            verificationReader.close()
        }
    }

    private class GifFrameWriter(
        target: File,
        width: Int,
        height: Int,
        loopCount: Int
    ) : AutoCloseable {
        private val output = BufferedOutputStream(FileOutputStream(target))
        private val encoder = GifEncoder(output, width, height, loopCount)
        private var finished = false

        fun addFrame(bitmap: Bitmap, durationMs: Int) {
            check(!finished)
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val rows = Array(bitmap.height) { y ->
                IntArray(bitmap.width) { x -> pixels[y * bitmap.width + x] and 0x00FFFFFF }
            }
            val options = ImageOptions().setDelay(durationMs.toLong(), TimeUnit.MILLISECONDS)
            encoder.addImage(rows, options)
        }

        fun finish() {
            if (finished) return
            encoder.finishEncoding()
            output.flush()
            finished = true
        }

        override fun close() { output.close() }
    }

    private fun removeFirstNetscapeLoopExtension(file: File) {
        val headerAndScreenBytes = 13L
        val extensionBytes = 19L
        val extension = byteArrayOf(0x21, 0xFF.toByte(), 0x0B) +
            "NETSCAPE2.0".toByteArray(StandardCharsets.US_ASCII) +
            byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00)

        RandomAccessFile(file, "rw").use { random ->
            if (random.length() < headerAndScreenBytes + extensionBytes) return
            random.seek(headerAndScreenBytes)
            val actual = ByteArray(extension.size)
            random.readFully(actual)
            if (!actual.contentEquals(extension)) return
            var readPosition = headerAndScreenBytes + extensionBytes
            var writePosition = headerAndScreenBytes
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
            random.setLength(end - extensionBytes)
        }
    }
}
