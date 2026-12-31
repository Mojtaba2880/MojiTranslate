package com.mojtaba.mojigifcolorizer

import kotlin.math.pow
import kotlin.math.roundToInt

internal object LabColorMath {
    private const val XN = 0.95047
    private const val YN = 1.0
    private const val ZN = 1.08883
    private const val DELTA = 6.0 / 29.0
    private const val LUT_SIZE = 65_536

    private val srgbToLinearLut = DoubleArray(256) { channel ->
        val value = channel / 255.0
        if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }
    private val labCurveLut = DoubleArray(LUT_SIZE) { index ->
        labCurve(index.toDouble() / (LUT_SIZE - 1))
    }
    private val linearToSrgbLut = IntArray(LUT_SIZE) { index ->
        encodeLinear(index.toDouble() / (LUT_SIZE - 1))
    }
    private val lightnessToGrayLut = IntArray(10_001) { index ->
        val fy = (index / 100.0 + 16.0) / 116.0
        linearToSrgb(inverseLabCurve(fy))
    }

    fun rgbToLabL(red: Int, green: Int, blue: Int): Float {
        val r = srgbToLinearLut[red.coerceIn(0, 255)]
        val g = srgbToLinearLut[green.coerceIn(0, 255)]
        val b = srgbToLinearLut[blue.coerceIn(0, 255)]
        val y = (0.2126729 * r + 0.7151522 * g + 0.0721750 * b) / YN
        val index = (y.coerceIn(0.0, 1.0) * (LUT_SIZE - 1)).roundToInt()
        return (116.0 * labCurveLut[index] - 16.0).toFloat().coerceIn(0f, 100f)
    }

    fun lightnessToGrayByte(lightness: Float): Int =
        lightnessToGrayLut[(lightness.coerceIn(0f, 100f) * 100f).roundToInt()]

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

    private fun linearToSrgb(value: Double): Int {
        val index = (value.coerceIn(0.0, 1.0) * (LUT_SIZE - 1)).roundToInt()
        return linearToSrgbLut[index]
    }

    private fun encodeLinear(value: Double): Int {
        val encoded = if (value <= 0.0031308) 12.92 * value
        else 1.055 * value.pow(1.0 / 2.4) - 0.055
        return (encoded * 255.0 + 0.5).toInt().coerceIn(0, 255)
    }

    private fun labCurve(value: Double): Double =
        if (value > DELTA * DELTA * DELTA) value.pow(1.0 / 3.0)
        else value / (3.0 * DELTA * DELTA) + 4.0 / 29.0

    private fun inverseLabCurve(value: Double): Double =
        if (value > DELTA) value * value * value
        else 3.0 * DELTA * DELTA * (value - 4.0 / 29.0)
}
