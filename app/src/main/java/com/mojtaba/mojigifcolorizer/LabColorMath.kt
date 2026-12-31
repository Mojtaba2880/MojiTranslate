package com.mojtaba.mojigifcolorizer

import kotlin.math.pow

internal object LabColorMath {
    private const val XN = 0.95047
    private const val YN = 1.0
    private const val ZN = 1.08883
    private const val DELTA = 6.0 / 29.0

    fun rgbToLabL(red: Int, green: Int, blue: Int): Float {
        val r = srgbToLinear(red.coerceIn(0, 255) / 255.0)
        val g = srgbToLinear(green.coerceIn(0, 255) / 255.0)
        val b = srgbToLinear(blue.coerceIn(0, 255) / 255.0)
        val y = (0.2126729 * r + 0.7151522 * g + 0.0721750 * b) / YN
        return (116.0 * labCurve(y) - 16.0).toFloat().coerceIn(0f, 100f)
    }

    fun labToArgb(lightness: Float, a: Float, b: Float): Int {
        val fy = (lightness.coerceIn(0f, 100f).toDouble() + 16.0) / 116.0
        val fx = fy + a.toDouble() / 500.0
        val fz = fy - b.toDouble() / 200.0

        val x = XN * inverseLabCurve(fx)
        val y = YN * inverseLabCurve(fy)
        val z = ZN * inverseLabCurve(fz)

        val rLinear = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z
        val gLinear = -0.9692660 * x + 1.8760108 * y + 0.0415560 * z
        val bLinear = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z

        val red = linearToSrgb(rLinear)
        val green = linearToSrgb(gLinear)
        val blue = linearToSrgb(bLinear)
        return (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
    }

    private fun srgbToLinear(value: Double): Double =
        if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)

    private fun linearToSrgb(value: Double): Int {
        val v = value.coerceIn(0.0, 1.0)
        val encoded = if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1.0 / 2.4) - 0.055
        return (encoded * 255.0 + 0.5).toInt().coerceIn(0, 255)
    }

    private fun labCurve(value: Double): Double =
        if (value > DELTA * DELTA * DELTA) value.pow(1.0 / 3.0)
        else value / (3.0 * DELTA * DELTA) + 4.0 / 29.0

    private fun inverseLabCurve(value: Double): Double =
        if (value > DELTA) value * value * value
        else 3.0 * DELTA * DELTA * (value - 4.0 / 29.0)
}
