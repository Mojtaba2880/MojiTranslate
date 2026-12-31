package com.mojtaba.mojigifcolorizer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

class WebPContainerPolicyTest {
    @Test
    fun extractsOnlyImageChunksAndKeepsPadding() {
        val data = stillWebP(
            chunk("VP8X", ByteArray(10)) +
                chunk("ALPH", byteArrayOf(1, 2, 3)) +
                chunk("VP8 ", byteArrayOf(4, 5, 6, 7)) +
                chunk("EXIF", byteArrayOf(8, 9))
        )
        assertArrayEquals(
            chunk("ALPH", byteArrayOf(1, 2, 3)) + chunk("VP8 ", byteArrayOf(4, 5, 6, 7)),
            WebPContainerPolicy.extractStillImageChunks(data)
        )
    }

    @Test
    fun acceptsLosslessVp8LImageChunks() {
        val expected = chunk("VP8L", byteArrayOf(0x2F, 1, 2, 3, 4))
        assertArrayEquals(
            expected,
            WebPContainerPolicy.extractStillImageChunks(stillWebP(expected))
        )
    }

    @Test
    fun rejectsMalformedRiffLengths() {
        val valid = stillWebP(chunk("VP8 ", byteArrayOf(1, 2, 3, 4)))
        assertThrows(IllegalArgumentException::class.java) {
            WebPContainerPolicy.extractStillImageChunks(valid.copyOf(valid.size - 2))
        }
    }

    @Test
    fun frameHeaderStoresDimensionsDurationAndReplacementFlag() {
        val header = WebPContainerPolicy.frameHeader(320, 200, 100)
        assertEquals(16, header.size)
        assertArrayEquals(byteArrayOf(0, 0, 0), header.copyOfRange(0, 3))
        assertArrayEquals(byteArrayOf(0, 0, 0), header.copyOfRange(3, 6))
        assertArrayEquals(byteArrayOf(0x3F, 0x01, 0), header.copyOfRange(6, 9))
        assertArrayEquals(byteArrayOf(0xC7.toByte(), 0, 0), header.copyOfRange(9, 12))
        assertArrayEquals(byteArrayOf(100, 0, 0, 0x02), header.copyOfRange(12, 16))
    }

    @Test
    fun rejectsInvalidFrameDimensionsAndDurations() {
        assertThrows(IllegalArgumentException::class.java) {
            WebPContainerPolicy.frameHeader(0, 10, 100)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WebPContainerPolicy.frameHeader(10, 10, 0)
        }
    }

    private fun chunk(name: String, payload: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(name.toByteArray(StandardCharsets.US_ASCII))
        writeUInt32(output, payload.size)
        output.write(payload)
        if (payload.size % 2 == 1) output.write(0)
        return output.toByteArray()
    }

    private fun stillWebP(chunks: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        body.write("WEBP".toByteArray(StandardCharsets.US_ASCII))
        body.write(chunks)
        val output = ByteArrayOutputStream()
        output.write("RIFF".toByteArray(StandardCharsets.US_ASCII))
        writeUInt32(output, body.size())
        output.write(body.toByteArray())
        return output.toByteArray()
    }

    private fun writeUInt32(output: ByteArrayOutputStream, value: Int) {
        output.write(value and 0xFF)
        output.write((value ushr 8) and 0xFF)
        output.write((value ushr 16) and 0xFF)
        output.write((value ushr 24) and 0xFF)
    }
}
