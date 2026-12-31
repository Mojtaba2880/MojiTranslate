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

internal class DdColorizer(
    modelFile: java.io.File,
    private val onStage: (String) -> Unit = {}
) : Closeable {
    private val environment = OrtEnvironment.getEnvironment()
    private val sessionOptions: OrtSession.SessionOptions
    private val session: OrtSession
    private val executionBackend: String
    private val inputName: String
    private val outputName: String

    private var cachedWidth = 0
    private var cachedHeight = 0
    private var sourcePixels = IntArray(0)
    private var luminance = FloatArray(0)
    private var enhancedLuminance = FloatArray(0)
    private var outputPixels = IntArray(0)
    private val inputBuffer: FloatBuffer = java.nio.ByteBuffer.allocateDirect(
        MODEL_SIZE * MODEL_SIZE * 3 * Float.SIZE_BYTES
    ).order(ByteOrder.nativeOrder()).asFloatBuffer()

    init {
        // XNNPACK is the recommended optimized CPU EP for non-quantized mobile models.
        // Keep a clean CPU-only fallback in case this device/runtime cannot initialize it.
        val threadCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val optimizedOptions = OrtSession.SessionOptions().apply {
            // XNNPACK owns the compute-heavy operator thread pool. Avoid competing
            // with a second multi-threaded ORT pool on the same mobile CPU.
            setIntraOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            addConfigEntry("session.intra_op.allow_spinning", "0")
        }
        val optimizedSession = try {
            optimizedOptions.addXnnpack(mapOf("intra_op_num_threads" to threadCount.toString()))
            environment.createSession(modelFile.absolutePath, optimizedOptions)
        } catch (_: Exception) {
            runCatching { optimizedOptions.close() }
            null
        }
        if (optimizedSession != null) {
            sessionOptions = optimizedOptions
            session = optimizedSession
            executionBackend = "XNNPACK"
        } else {
            val cpuOptions = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(threadCount)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            sessionOptions = cpuOptions
            session = environment.createSession(modelFile.absolutePath, cpuOptions)
            executionBackend = "CPU"
        }
        onStage("موتور پردازش آماده شد؛ اولویت اجرا: " + executionBackend + "؛ در صورت پشتیبانی‌نشدن بعضی عملیات، CPU جایگزین می‌شود.")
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
        ensureFrameBuffers(width, height)

        var phaseStarted = System.nanoTime()
        onStage("در حال آماده‌سازی ورودی مدل برای فریم…")
        source.getPixels(sourcePixels, 0, width, 0, 0, width, height)
        for (index in sourcePixels.indices) {
            val pixel = sourcePixels[index]
            val alpha = (pixel ushr 24) and 0xFF
            val red = compositeOnWhite((pixel ushr 16) and 0xFF, alpha)
            val green = compositeOnWhite((pixel ushr 8) and 0xFF, alpha)
            val blue = compositeOnWhite(pixel and 0xFF, alpha)
            luminance[index] = LabColorMath.rgbToLabL(red, green, blue)
        }

        val inputSize = MODEL_SIZE * MODEL_SIZE
        inputBuffer.clear()
        for (y in 0 until MODEL_SIZE) {
            val sourceY = resizeCoordinate(y, MODEL_SIZE, height)
            for (x in 0 until MODEL_SIZE) {
                val sourceX = resizeCoordinate(x, MODEL_SIZE, width)
                val light = sample(luminance, width, height, sourceX, sourceY)
                val gray = LabColorMath.lightnessToGrayByte(light) / 255f
                val index = y * MODEL_SIZE + x
                inputBuffer.put(index, gray)
                inputBuffer.put(inputSize + index, gray)
                inputBuffer.put(inputSize * 2 + index, gray)
            }
        }
        inputBuffer.rewind()
        onStage("آماده‌سازی ورودی مدل تمام شد؛ " + elapsedSeconds(phaseStarted) +
            " ثانیه. در حال اجرای شبکه عصبی با " + executionBackend + "…")
        phaseStarted = System.nanoTime()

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
            onStage("اجرای شبکه عصبی تمام شد؛ " + elapsedSeconds(phaseStarted) +
                " ثانیه. در حال بازسازی رنگ تصویر…")
            val output = result.get(0) as? OnnxTensor
                ?: throw IllegalStateException("مدل خروجی رنگ معتبر تولید نکرد.")
            val chroma = output.floatBuffer
                ?: throw IllegalStateException("نوع داده خروجی مدل معتبر نیست.")
            require(chroma.capacity() >= inputSize * 2) {
                "داده رنگ خروجی مدل ناقص است."
            }

            sharpenLuminance(luminance, enhancedLuminance, width, height)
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

    private fun elapsedSeconds(startedAtNanos: Long): String =
        String.format(java.util.Locale.US, "%.2f", (System.nanoTime() - startedAtNanos) / 1_000_000_000.0)

    private fun ensureFrameBuffers(width: Int, height: Int) {
        if (cachedWidth == width && cachedHeight == height) return
        val size = Math.multiplyExact(width, height)
        sourcePixels = IntArray(size)
        luminance = FloatArray(size)
        enhancedLuminance = FloatArray(size)
        outputPixels = IntArray(size)
        cachedWidth = width
        cachedHeight = height
    }

    private fun sharpenLuminance(input: FloatArray, output: FloatArray, width: Int, height: Int) {
        System.arraycopy(input, 0, output, 0, input.size)
        if (width < 3 || height < 3) return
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
