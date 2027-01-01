package com.mojtaba.mojigifcolorizer

internal object GifProcessingPolicy {
    private const val GRAYSCALE_SPREAD_LIMIT = 7.0

    fun isGrayscale(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return false
        val stride = maxOf(1, pixels.size / 6000)
        var spreadSum = 0L
        var samples = 0
        var index = 0
        while (index < pixels.size) {
            val pixel = pixels[index]
            val red = (pixel ushr 16) and 0xFF
            val green = (pixel ushr 8) and 0xFF
            val blue = pixel and 0xFF
            spreadSum += maxOf(red, green, blue) - minOf(red, green, blue)
            samples++
            index += stride
        }
        return samples > 0 && spreadSum.toDouble() / samples <= GRAYSCALE_SPREAD_LIMIT
    }

    fun frameFingerprint(pixels: IntArray): ByteArray {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val chunk = java.nio.ByteBuffer.allocate(8192).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (pixel in pixels) {
            if (chunk.remaining() < Int.SIZE_BYTES) {
                digest.update(chunk.array(), 0, chunk.position())
                chunk.clear()
            }
            chunk.putInt(pixel)
        }
        if (chunk.position() > 0) digest.update(chunk.array(), 0, chunk.position())
        return digest.digest()
    }

    fun areFingerprintsEqual(previous: ByteArray?, current: ByteArray): Boolean =
        previous != null && java.security.MessageDigest.isEqual(previous, current)

    fun normalizedDelay(delayMs: Int): Int = delayMs.coerceIn(20, 10_000)

    fun isSafeFrameSize(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && width.toLong() * height.toLong() <= 4_194_304L
}
