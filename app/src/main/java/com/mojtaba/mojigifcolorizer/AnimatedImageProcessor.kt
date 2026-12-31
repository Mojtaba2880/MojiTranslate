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
        onStage: (message: String) -> Unit = {},
        onFrameStarted: (current: Int, total: Int) -> Unit = { _, _ -> },
        onProgress: (completed: Int, total: Int) -> Unit
    ) {
        onStage("در حال باز کردن فایل و آماده‌سازی رمزگشای فریم‌ها…")
        val reader = AnimationFrameReaders.open(inputFile)
        val sourceLoopCount = reader.loopCount
        val expectedWidth = reader.width
        val expectedHeight = reader.height
        val expectedFrameCount = reader.frameCount
        var gifWriter: GifFrameWriter? = null
        var webpWriter: AnimatedWebPWriter? = null
        var success = false

        try {
            onStage("رمزگشایی فریم‌ها آماده شد؛ در حال ساخت فایل خروجی…")
            when (outputFormat) {
                AnimationFormat.GIF -> gifWriter = GifFrameWriter(
                    outputFile, reader.width, reader.height,
                    if (sourceLoopCount < 0) 0 else sourceLoopCount
                )
                AnimationFormat.WEBP -> webpWriter = AnimatedWebPWriter(
                    outputFile, reader.width, reader.height, sourceLoopCount
                )
            }

            repeat(reader.frameCount) { index ->
                if (Thread.currentThread().isInterrupted) {
                    throw InterruptedException("پردازش انیمیشن لغو شد.")
                }
                onFrameStarted(index + 1, reader.frameCount)
                val sourceFrame = reader.nextFrame()
                try {
                    val pixels = IntArray(reader.width * reader.height)
                    sourceFrame.bitmap.getPixels(
                        pixels, 0, reader.width, 0, 0, reader.width, reader.height
                    )
                    if (!GifProcessingPolicy.isGrayscale(pixels)) {
                        throw IllegalArgumentException(
                            "فریم " + (index + 1) + " رنگی است؛ ورودی باید سیاه‌وسفید باشد."
                        )
                    }
                    val colorized = colorizer.colorize(sourceFrame.bitmap)
                    try {
                        when (outputFormat) {
                            AnimationFormat.GIF -> gifWriter?.addFrame(colorized, sourceFrame.durationMs)
                            AnimationFormat.WEBP -> webpWriter?.addFrame(colorized, sourceFrame.durationMs)
                        }
                    } finally {
                        colorized.recycle()
                    }
                } finally {
                    sourceFrame.release()
                }
                onProgress(index + 1, reader.frameCount)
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
        if (outputFormat == AnimationFormat.WEBP) {
            val verificationReader = AnimationFrameReaders.open(outputFile)
            try {
                if (verificationReader.width != expectedWidth ||
                    verificationReader.height != expectedHeight ||
                    verificationReader.frameCount != expectedFrameCount
                ) {
                    throw IllegalStateException("ابعاد یا تعداد فریم‌های WebP خروجی با ورودی مطابقت ندارد.")
                }
                val firstFrame = verificationReader.nextFrame()
                firstFrame.release()
            } finally {
                verificationReader.close()
            }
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

    private fun isAnimatedWebP(file: File): Boolean {
        val header = ByteArray(21)
        var read = 0
        file.inputStream().use { input ->
            while (read < header.size) {
                val count = input.read(header, read, header.size - read)
                if (count < 0) break
                read += count
            }
        }
        return read == header.size &&
            String(header, 0, 4, StandardCharsets.US_ASCII) == "RIFF" &&
            String(header, 8, 4, StandardCharsets.US_ASCII) == "WEBP" &&
            String(header, 12, 4, StandardCharsets.US_ASCII) == "VP8X" &&
            (header[20].toInt() and 0x02) != 0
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
