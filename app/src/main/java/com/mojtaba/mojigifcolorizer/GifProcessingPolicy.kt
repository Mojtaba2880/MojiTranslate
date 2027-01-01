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

    fun areIdenticalFrames(previous: IntArray?, current: IntArray): Boolean =
        previous != null && previous.size == current.size && previous.contentEquals(current)

    fun normalizedDelay(delayMs: Int): Int = delayMs.coerceIn(20, 10_000)

    fun isSafeFrameSize(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && width.toLong() * height.toLong() <= 4_194_304L
}
