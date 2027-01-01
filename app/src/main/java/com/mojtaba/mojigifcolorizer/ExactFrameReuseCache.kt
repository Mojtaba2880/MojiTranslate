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
    private var previousFingerprint: ByteArray? = null
    private var cachedOutput: Bitmap? = null
    private var currentFingerprint = ByteArray(0)

    fun find(source: Bitmap): Bitmap? {
        ensureSize(source.width, source.height)
        source.getPixels(currentPixels, 0, width, 0, 0, width, height)
        val fingerprint = GifProcessingPolicy.frameFingerprint(currentPixels)
        return if (GifProcessingPolicy.areFingerprintsEqual(previousFingerprint, fingerprint)) {
            cachedOutput
        } else {
            currentFingerprint = fingerprint
            null
        }
    }

    fun sourcePixels(): IntArray = currentPixels

    fun remember(output: Bitmap) {
        previousFingerprint = currentFingerprint.copyOf()
        cachedOutput?.takeIf { it !== output && !it.isRecycled }?.recycle()
        cachedOutput = output
    }

    private fun ensureSize(newWidth: Int, newHeight: Int) {
        if (width == newWidth && height == newHeight) return
        cachedOutput?.takeIf { !it.isRecycled }?.recycle()
        width = newWidth
        height = newHeight
        currentPixels = IntArray(Math.multiplyExact(width, height))
        previousFingerprint = null
        cachedOutput = null
    }

    override fun close() {
        cachedOutput?.takeIf { !it.isRecycled }?.recycle()
        cachedOutput = null
        previousFingerprint = null
        currentPixels = IntArray(0)
        width = 0
        height = 0
    }
}
