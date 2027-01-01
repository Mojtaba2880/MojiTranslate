package com.mojtaba.mojigifcolorizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GifProcessingPolicyTest {
    @Test
    fun grayscaleFramesAreAcceptedAndColoredFramesAreRejected() {
        val grayscale = intArrayOf(
            0xFF000000.toInt(), 0xFF404040.toInt(), 0xFF808080.toInt(),
            0xFFC0C0C0.toInt(), 0xFFFFFFFF.toInt()
        )
        val colored = intArrayOf(
            0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt()
        )
        assertTrue(GifProcessingPolicy.isGrayscale(grayscale))
        assertFalse(GifProcessingPolicy.isGrayscale(colored))
    }

    @Test
    fun exactFrameReuseRequiresEveryPixelToMatch() {
        val first = intArrayOf(0xFF101010.toInt(), 0xFF202020.toInt())
        val identical = intArrayOf(0xFF101010.toInt(), 0xFF202020.toInt())
        val changed = intArrayOf(0xFF101010.toInt(), 0xFF202021.toInt())
        val firstFingerprint = GifProcessingPolicy.frameFingerprint(first)
        val sameFingerprint = GifProcessingPolicy.frameFingerprint(identical)
        val changedFingerprint = GifProcessingPolicy.frameFingerprint(changed)
        assertTrue(GifProcessingPolicy.areFingerprintsEqual(firstFingerprint, sameFingerprint))
        assertFalse(GifProcessingPolicy.areFingerprintsEqual(firstFingerprint, changedFingerprint))
        assertFalse(GifProcessingPolicy.areFingerprintsEqual(null, sameFingerprint))
    }

    @Test
    fun frameDelayIsKeptWithinGifSafeLimits() {
        assertEquals(20, GifProcessingPolicy.normalizedDelay(0))
        assertEquals(80, GifProcessingPolicy.normalizedDelay(80))
        assertEquals(10_000, GifProcessingPolicy.normalizedDelay(15_000))
    }
}
