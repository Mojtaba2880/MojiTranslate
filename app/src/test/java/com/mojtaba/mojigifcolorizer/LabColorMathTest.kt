package com.mojtaba.mojigifcolorizer

import org.junit.Assert.assertTrue
import org.junit.Test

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
            assertTrue("red round trip for " + value + ": " + red, kotlin.math.abs(red - value) <= 2)
            assertTrue("green round trip for " + value + ": " + green, kotlin.math.abs(green - value) <= 2)
            assertTrue("blue round trip for " + value + ": " + blue, kotlin.math.abs(blue - value) <= 2)
        }
    }
}
