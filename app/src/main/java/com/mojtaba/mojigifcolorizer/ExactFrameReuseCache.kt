package com.mojtaba.mojigifcolorizer

import android.graphics.Bitmap
import java.io.Closeable

/**
 * Reuses the previous processed bitmap only when every source pixel is identical.
 * This preserves exact visual correctness while skipping repeated neural inference
 * for animation frames that are byte-for-byte visually unchanged.
 */
internal class ExactFrameReuseCache : Closeable {
    private var width = 0
    private var height = 0
    private var currentPixels = IntArray(0)
    private var previousPixels: IntArray? = null
    private var cachedOutput: Bitmap? = null

    fun find(source: Bitmap): Bitmap? {
        ensureSize(source.width, source.height)
        source.getPixels(currentPixels, 0, width, 0, 0, width, height)
        val previous = previousPixels ?: return null
        return if (GifProcessingPolicy.areIdenticalFrames(previous, currentPixels)) cachedOutput else null
    }

    fun sourcePixels(): IntArray = currentPixels

    fun remember(output: Bitmap) {
        previousPixels = currentPixels.copyOf()
        cachedOutput?.takeIf { it !== output && !it.isRecycled }?.recycle()
        cachedOutput = output
    }

    private fun ensureSize(newWidth: Int, newHeight: Int) {
        if (width == newWidth && height == newHeight) return
        cachedOutput?.takeIf { !it.isRecycled }?.recycle()
        width = newWidth
        height = newHeight
        currentPixels = IntArray(Math.multiplyExact(width, height))
        previousPixels = null
        cachedOutput = null
    }

    override fun close() {
        cachedOutput?.takeIf { !it.isRecycled }?.recycle()
        cachedOutput = null
        previousPixels = null
        currentPixels = IntArray(0)
        width = 0
        height = 0
    }
}
