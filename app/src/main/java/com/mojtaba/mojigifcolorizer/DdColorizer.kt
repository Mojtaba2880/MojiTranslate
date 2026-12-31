package com.mojtaba.mojigifcolorizer

import android.graphics.Bitmap
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.Closeable
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.floor

internal class DdColorizer(modelFile: java.io.File) : Closeable {
    private val environment = OrtEnvironment.getEnvironment()
    private val sessionOptions = OrtSession.SessionOptions()
    private val session: OrtSession
    private val inputName: String
    private val outputName: String

    init {
        sessionOptions.setIntraOpNumThreads(2)
        session = environment.createSession(modelFile.absolutePath, sessionOptions)
        inputName = session.inputNames.firstOrNull()
            ?: throw IllegalStateException("مدل ورودی ندارد.")
        outputName = session.outputNames.firstOrNull()
            ?: throw IllegalStateException("مدل خروجی ندارد.")

        val inputShape = (session.inputInfo[inputName]?.info as? TensorInfo)?.shape
            ?: throw IllegalStateException("ساختار ورودی مدل در دسترس نیست.")
        require(inputShape.contentEquals(longArrayOf(1, 3, MODEL_SIZE.toLong(), MODEL_SIZE.toLong()))) {
            "ساختار ورودی مدل با پردازشگر سازگار نیست."
        }
        val outputShape = (session.outputInfo[outputName]?.info as? TensorInfo)?.shape
            ?: throw IllegalStateException("ساختار خروجی مدل در دسترس نیست.")
        require(outputShape.contentEquals(longArrayOf(1, 2, MODEL_SIZE.toLong(), MODEL_SIZE.toLong()))) {
            "ساختار خروجی مدل با پردازشگر سازگار نیست."
        }
    }

    fun colorize(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        require(GifProcessingPolicy.isSafeFrameSize(width, height)) {
            "ابعاد فریم برای حافظه گوشی بیش از حد بزرگ است."
        }

        val sourcePixels = IntArray(width * height)
        source.getPixels(sourcePixels, 0, width, 0, 0, width, height)
        val luminance = FloatArray(sourcePixels.size)

        for (index in sourcePixels.indices) {
            val pixel = sourcePixels[index]
            val alpha = (pixel ushr 24) and 0xFF
            val red = compositeOnWhite((pixel ushr 16) and 0xFF, alpha)
            val green = compositeOnWhite((pixel ushr 8) and 0xFF, alpha)
            val blue = compositeOnWhite(pixel and 0xFF, alpha)
            luminance[index] = LabColorMath.rgbToLabL(red, green, blue)
        }

        val inputSize = MODEL_SIZE * MODEL_SIZE
        val inputBuffer = java.nio.ByteBuffer.allocateDirect(
            inputSize * 3 * Float.SIZE_BYTES
        ).order(ByteOrder.nativeOrder()).asFloatBuffer()

        for (y in 0 until MODEL_SIZE) {
            val sourceY = resizeCoordinate(y, MODEL_SIZE, height)
            for (x in 0 until MODEL_SIZE) {
                val sourceX = resizeCoordinate(x, MODEL_SIZE, width)
                val light = sample(luminance, width, height, sourceX, sourceY)
                val gray = LabColorMath.labToArgb(light, 0f, 0f)
                val index = y * MODEL_SIZE + x
                inputBuffer.put(index, ((gray ushr 16) and 0xFF) / 255f)
                inputBuffer.put(inputSize + index, ((gray ushr 8) and 0xFF) / 255f)
                inputBuffer.put(inputSize * 2 + index, (gray and 0xFF) / 255f)
            }
        }

        val tensor = OnnxTensor.createTensor(
            environment,
            inputBuffer,
            longArrayOf(1, 3, MODEL_SIZE.toLong(), MODEL_SIZE.toLong())
        )
        val result = try {
            session.run(mapOf(inputName to tensor))
        } finally {
            tensor.close()
        }

        try {
            val output = result.get(0) as? OnnxTensor
                ?: throw IllegalStateException("مدل خروجی رنگ معتبر تولید نکرد.")
            val chroma = output.floatBuffer
                ?: throw IllegalStateException("نوع داده خروجی مدل معتبر نیست.")
            require(chroma.capacity() >= inputSize * 2) {
                "داده رنگ خروجی مدل ناقص است."
            }

            val enhancedLuminance = sharpenLuminance(luminance, width, height)
            val outputPixels = IntArray(width * height)
            for (y in 0 until height) {
                val modelY = resizeCoordinate(y, height, MODEL_SIZE)
                for (x in 0 until width) {
                    val modelX = resizeCoordinate(x, width, MODEL_SIZE)
                    val a = sample(chroma, 0, MODEL_SIZE, modelX, modelY)
                    val b = sample(chroma, inputSize, MODEL_SIZE, modelX, modelY)
                    outputPixels[y * width + x] =
                        LabColorMath.labToArgb(enhancedLuminance[y * width + x], a, b)
                }
            }
            return Bitmap.createBitmap(outputPixels, width, height, Bitmap.Config.ARGB_8888)
        } finally {
            result.close()
        }
    }

    private fun sharpenLuminance(input: FloatArray, width: Int, height: Int): FloatArray {
        if (width < 3 || height < 3) return input
        val output = input.copyOf()
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val index = y * width + x
                val neighbors = input[index - 1] + input[index + 1] +
                    input[index - width] + input[index + width]
                val average = neighbors * 0.25f
                output[index] = (input[index] + 0.14f * (input[index] - average))
                    .coerceIn(0f, 100f)
            }
        }
        return output
    }

    private fun compositeOnWhite(channel: Int, alpha: Int): Int =
        (channel * alpha + 255 * (255 - alpha) + 127) / 255

    private fun resizeCoordinate(destination: Int, destinationSize: Int, sourceSize: Int): Float {
        if (sourceSize <= 1 || destinationSize <= 1) return 0f
        return (((destination + 0.5f) * sourceSize) / destinationSize - 0.5f)
            .coerceIn(0f, (sourceSize - 1).toFloat())
    }

    private fun sample(
        source: FloatArray,
        width: Int,
        height: Int,
        x: Float,
        y: Float
    ): Float {
        val x0 = floor(x).toInt().coerceIn(0, width - 1)
        val y0 = floor(y).toInt().coerceIn(0, height - 1)
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val dx = x - x0
        val dy = y - y0
        val top = source[y0 * width + x0] * (1f - dx) +
            source[y0 * width + x1] * dx
        val bottom = source[y1 * width + x0] * (1f - dx) +
            source[y1 * width + x1] * dx
        return top * (1f - dy) + bottom * dy
    }

    private fun sample(
        source: FloatBuffer,
        channelOffset: Int,
        size: Int,
        x: Float,
        y: Float
    ): Float {
        val x0 = floor(x).toInt().coerceIn(0, size - 1)
        val y0 = floor(y).toInt().coerceIn(0, size - 1)
        val x1 = (x0 + 1).coerceAtMost(size - 1)
        val y1 = (y0 + 1).coerceAtMost(size - 1)
        val dx = x - x0
        val dy = y - y0
        val top = source.get(channelOffset + y0 * size + x0) * (1f - dx) +
            source.get(channelOffset + y0 * size + x1) * dx
        val bottom = source.get(channelOffset + y1 * size + x0) * (1f - dx) +
            source.get(channelOffset + y1 * size + x1) * dx
        return top * (1f - dy) + bottom * dy
    }

    override fun close() {
        session.close()
        sessionOptions.close()
    }

    companion object {
        private const val MODEL_SIZE = 512
    }
}
