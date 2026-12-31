package com.mojtaba.mojigifcolorizer

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LabColorMathTest {
    @Test
    fun neutralLabRoundTripKeepsGrayscaleValues() {
        val values = listOf(0, 12, 32, 64, 96, 128, 160, 192, 224, 255)
        values.forEach { value ->
            val lightness = LabColorMath.rgbToLabL(value, value, value)
            val rgb = LabColorMath.labToArgb(lightness, 0f, 0f)
            val red = (rgb ushr 16) and 0xFF
            val green = (rgb ushr 8) and 0xFF
            val blue = rgb and 0xFF
            assertTrue("red round trip for " + value + ": " + red, abs(red - value) <= 2)
            assertTrue("green round trip for " + value + ": " + green, abs(green - value) <= 2)
            assertTrue("blue round trip for " + value + ": " + blue, abs(blue - value) <= 2)
        }
    }

    @Test
    fun lightnessLookupProducesNeutralGrayConsistentWithLabConversion() {
        for (lightness in 0..10_000 step 37) {
            val value = lightness / 100f
            val fromLookup = LabColorMath.lightnessToGrayByte(value)
            val fromLab = LabColorMath.labToArgb(value, 0f, 0f)
            val fromLabRed = (fromLab ushr 16) and 0xFF
            assertTrue("L*=" + value + " lookup=" + fromLookup + " lab=" + fromLabRed,
                abs(fromLookup - fromLabRed) <= 1)
        }
    }
}
