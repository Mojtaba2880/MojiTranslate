package com.mojtaba.mojigifcolorizer

import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.floor

/** Edge-aware chroma upsampling guided by the original full-resolution luminance. */
internal object EdgeAwareChroma {
    fun sample(
        values: FloatBuffer, offset: Int, size: Int, x: Float, y: Float,
        guideLuma: Float, modelLuma: FloatArray, rangeThreshold: Float = 22f
    ): Float {
        require(modelLuma.size >= size * size)
        val x0 = floor(x).toInt().coerceIn(0, size - 1)
        val y0 = floor(y).toInt().coerceIn(0, size - 1)
        val x1 = (x0 + 1).coerceAtMost(size - 1)
        val y1 = (y0 + 1).coerceAtMost(size - 1)
        val dx = (x - x0).coerceIn(0f, 1f)
        val dy = (y - y0).coerceIn(0f, 1f)
        val i00 = y0 * size + x0
        val i10 = y0 * size + x1
        val i01 = y1 * size + x0
        val i11 = y1 * size + x1
        val w00 = (1f - dx) * (1f - dy) * rangeWeight(guideLuma, modelLuma[i00], rangeThreshold)
        val w10 = dx * (1f - dy) * rangeWeight(guideLuma, modelLuma[i10], rangeThreshold)
        val w01 = (1f - dx) * dy * rangeWeight(guideLuma, modelLuma[i01], rangeThreshold)
        val w11 = dx * dy * rangeWeight(guideLuma, modelLuma[i11], rangeThreshold)
        val total = w00 + w10 + w01 + w11
        if (total <= 0.00001f) {
            val top = values.get(offset + i00) * (1f - dx) + values.get(offset + i10) * dx
            val bottom = values.get(offset + i01) * (1f - dx) + values.get(offset + i11) * dx
            return top * (1f - dy) + bottom * dy
        }
        return (values.get(offset + i00) * w00 + values.get(offset + i10) * w10 +
            values.get(offset + i01) * w01 + values.get(offset + i11) * w11) / total
    }

    private fun rangeWeight(a: Float, b: Float, threshold: Float): Float =
        (1f - abs(a - b) / threshold).coerceAtLeast(0f)
}
