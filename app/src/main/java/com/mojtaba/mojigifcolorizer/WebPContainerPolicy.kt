package com.mojtaba.mojigifcolorizer

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

internal object WebPContainerPolicy {
    fun extractStillImageChunks(data: ByteArray): ByteArray {
        require(data.size >= 20) { "داده WebP ثابت ناقص است." }
        require(ascii(data, 0, 4) == "RIFF" && ascii(data, 8, 4) == "WEBP") {
            "داده فریم WebP ساختار RIFF/WEBP معتبر ندارد."
        }
        val riffEndLong = uint32(data, 4) + 8L
        require(riffEndLong >= 12L && riffEndLong <= data.size.toLong()) {
            "اندازه RIFF در فریم WebP معتبر نیست."
        }
        val riffEnd = riffEndLong.toInt()
        var position = 12
        var hasImageData = false
        val chunks = ByteArrayOutputStream()

        while (position < riffEnd) {
            require(position + 8 <= riffEnd) { "سربرگ یک قطعه WebP ناقص است." }
            val id = ascii(data, position, 4)
            val payloadSize = uint32(data, position + 4)
            require(payloadSize <= Int.MAX_VALUE.toLong()) { "قطعه WebP بیش از حد بزرگ است." }
            val payloadEndLong = position.toLong() + 8L + payloadSize
            val paddedEndLong = payloadEndLong + (payloadSize and 1L)
            require(paddedEndLong <= riffEnd.toLong()) { "داده یک قطعه WebP ناقص است." }
            val paddedEnd = paddedEndLong.toInt()

            if (id == "ALPH" || id == "VP8 " || id == "VP8L") {
                chunks.write(data, position, paddedEnd - position)
            }
            if (id == "VP8 " || id == "VP8L") hasImageData = true
            position = paddedEnd
        }
        require(position == riffEnd && hasImageData) {
            "فریم WebP فاقد داده تصویری VP8 یا VP8L است."
        }
        return chunks.toByteArray()
    }

    fun frameHeader(width: Int, height: Int, durationMs: Int): ByteArray {
        require(width in 1..16_777_216 && height in 1..16_777_216) {
            "ابعاد فریم از محدوده قالب WebP بیشتر است."
        }
        require(durationMs in 1..16_777_215) { "مدت فریم برای قالب WebP معتبر نیست." }
        val output = ByteArrayOutputStream(16)
        writeUInt24(output, 0)
        writeUInt24(output, 0)
        writeUInt24(output, width - 1)
        writeUInt24(output, height - 1)
        writeUInt24(output, durationMs)
        output.write(0x02)
        return output.toByteArray()
    }

    private fun ascii(data: ByteArray, offset: Int, length: Int): String =
        String(data, offset, length, StandardCharsets.US_ASCII)

    private fun uint32(data: ByteArray, offset: Int): Long =
        (data[offset].toLong() and 0xFF) or
            ((data[offset + 1].toLong() and 0xFF) shl 8) or
            ((data[offset + 2].toLong() and 0xFF) shl 16) or
            ((data[offset + 3].toLong() and 0xFF) shl 24)

    private fun writeUInt24(output: ByteArrayOutputStream, value: Int) {
        output.write(value and 0xFF)
        output.write((value ushr 8) and 0xFF)
        output.write((value ushr 16) and 0xFF)
    }
}

internal class AnimatedWebPWriter(
    private val target: File,
    private val width: Int,
    private val height: Int,
    sourceLoopCount: Int
) : AutoCloseable {
    private val file = RandomAccessFile(target, "rw")
    private val loopCount = if (sourceLoopCount < 0) 1 else sourceLoopCount.coerceIn(0, 65_535)
    private var frameCount = 0
    private var finished = false

    init {
        require(width in 1..16_777_216 && height in 1..16_777_216) {
            "ابعاد تصویر برای خروجی WebP معتبر نیست."
        }
        target.parentFile?.let {
            if (!it.exists() && !it.mkdirs()) throw IllegalStateException("ساخت پوشه خروجی ناموفق بود.")
        }
        file.setLength(0)
        file.writeBytes("RIFF")
        writeUInt32(0)
        file.writeBytes("WEBP")
        writeChunkHeader("VP8X", 10)
        file.write(0x02)
        file.write(byteArrayOf(0, 0, 0))
        writeUInt24(width - 1)
        writeUInt24(height - 1)
        writeChunkHeader("ANIM", 6)
        writeUInt32(0xFFFFFFFF.toInt())
        writeUInt16(loopCount)
    }

    fun addFrame(bitmap: Bitmap, durationMs: Int) {
        check(!finished)
        require(bitmap.width == width && bitmap.height == height) {
            "ابعاد فریم رنگی با بوم انیمیشن یکسان نیست."
        }
        val compressed = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.WEBP, 90, compressed)) {
            throw IllegalStateException("فشرده‌سازی یک فریم WebP ناموفق بود.")
        }
        val imageChunks = WebPContainerPolicy.extractStillImageChunks(compressed.toByteArray())
        val header = WebPContainerPolicy.frameHeader(
            width, height, durationMs.coerceIn(1, 16_777_215)
        )
        val payloadSize = header.size.toLong() + imageChunks.size.toLong()
        require(payloadSize <= 0xFFFFFFFFL)
        writeChunkHeader("ANMF", payloadSize.toInt())
        file.write(header)
        file.write(imageChunks)
        if ((payloadSize and 1L) == 1L) file.write(0)
        frameCount++
    }

    fun finish() {
        check(!finished)
        require(frameCount >= 2) { "برای ساخت WebP متحرک حداقل دو فریم لازم است." }
        val riffSize = file.length() - 8L
        require(riffSize in 4L..0xFFFFFFFFL) { "حجم فایل WebP از محدوده قالب بیشتر است." }
        file.seek(4)
        writeUInt32(riffSize.toInt())
        file.fd.sync()
        finished = true
    }

    override fun close() {
        file.close()
        if (!finished) target.delete()
    }

    private fun writeChunkHeader(id: String, size: Int) {
        file.writeBytes(id)
        writeUInt32(size)
    }

    private fun writeUInt16(value: Int) {
        file.write(value and 0xFF)
        file.write((value ushr 8) and 0xFF)
    }

    private fun writeUInt24(value: Int) {
        require(value in 0..0xFFFFFF)
        file.write(value and 0xFF)
        file.write((value ushr 8) and 0xFF)
        file.write((value ushr 16) and 0xFF)
    }

    private fun writeUInt32(value: Int) {
        file.write(value and 0xFF)
        file.write((value ushr 8) and 0xFF)
        file.write((value ushr 16) and 0xFF)
        file.write((value ushr 24) and 0xFF)
    }
}
