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

/** Mini Photo Colorizer v3: float32 Lab L [1,1,256,256] -> unscaled Lab ab [1,2,256,256]. */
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
    private var outputPixels = IntArray(0)
    private var enhancedLuma = FloatArray(0)
    private val modelLuminance = FloatArray(MODEL_SIZE * MODEL_SIZE)
    private val inputBuffer: FloatBuffer = java.nio.ByteBuffer.allocateDirect(
        MODEL_SIZE * MODEL_SIZE * Float.SIZE_BYTES
    ).order(ByteOrder.nativeOrder()).asFloatBuffer()

    init {
        val threadCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val optimizedOptions = OrtSession.SessionOptions().apply {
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
        inputName = session.inputNames.firstOrNull() ?: error("مدل ورودی ندارد.")
        outputName = session.outputNames.firstOrNull() ?: error("مدل خروجی ندارد.")
        val inputShape = (session.inputInfo[inputName]?.info as? TensorInfo)?.shape
            ?: error("ساختار ورودی مدل در دسترس نیست.")
        require(inputShape.contentEquals(longArrayOf(1, 1, 256, 256))) {
            "ساختار ورودی مدل جدید با برنامه سازگار نیست."
        }
        val outputShape = (session.outputInfo[outputName]?.info as? TensorInfo)?.shape
            ?: error("ساختار خروجی مدل در دسترس نیست.")
        require(outputShape.contentEquals(longArrayOf(1, 2, 256, 256))) {
            "ساختار خروجی مدل جدید با برنامه سازگار نیست."
        }
        onStage("مدل سبک Mini Colorizer آماده شد؛ موتور اجرا: $executionBackend")
    }

    fun colorize(source: Bitmap, preparedPixels: IntArray? = null): Bitmap {
        val width = source.width
        val height = source.height
        require(GifProcessingPolicy.isSafeFrameSize(width, height)) {
            "ابعاد فریم برای حافظه گوشی بیش از حد بزرگ است."
        }
        ensureFrameBuffers(width, height)
        var started = System.nanoTime()
        onStage("در حال آماده‌سازی ورودی مدل سبک برای فریم…")
        val framePixels = if (preparedPixels != null) {
            preparedPixels
        } else {
            if (sourcePixels.size != width * height) sourcePixels = IntArray(width * height)
            source.getPixels(sourcePixels, 0, width, 0, 0, width, height)
            sourcePixels
        }
        require(framePixels.size == width * height) { "بافر پیکسل فریم با ابعاد تصویر سازگار نیست." }
        for (i in framePixels.indices) {
            val pixel = framePixels[i]
            val alpha = (pixel ushr 24) and 0xFF
            val red = compositeOnWhite((pixel ushr 16) and 0xFF, alpha)
            val green = compositeOnWhite((pixel ushr 8) and 0xFF, alpha)
            val blue = compositeOnWhite(pixel and 0xFF, alpha)
            luminance[i] = LabColorMath.rgbToLabL(red, green, blue)
        }
        inputBuffer.clear()
        for (y in 0 until MODEL_SIZE) {
            val sy = resizeCoordinate(y, MODEL_SIZE, height)
            for (x in 0 until MODEL_SIZE) {
                val sx = resizeCoordinate(x, MODEL_SIZE, width)
                val modelL = sample(luminance, width, height, sx, sy)
                val modelIndex = y * MODEL_SIZE + x
                modelLuminance[modelIndex] = modelL
                inputBuffer.put(modelIndex, modelL / 50f - 1f)
            }
        }
        inputBuffer.rewind()
        onStage("آماده‌سازی ورودی: " + elapsedSeconds(started) + " ثانیه؛ اجرای شبکه عصبی سبک…")
        started = System.nanoTime()
        val tensor = OnnxTensor.createTensor(environment, inputBuffer, longArrayOf(1, 1, 256, 256))
        val result = try {
            session.run(mapOf(inputName to tensor))
        } finally {
            tensor.close()
        }
        try {
            onStage("اجرای شبکه عصبی: " + elapsedSeconds(started) +
                " ثانیه؛ در حال بازسازی رنگ با حفظ روشنایی اصلی…")
            val output = result.get(0) as? OnnxTensor ?: error("مدل خروجی رنگ معتبر تولید نکرد.")
            val chroma = output.floatBuffer ?: error("نوع داده خروجی مدل معتبر نیست.")
            val plane = MODEL_SIZE * MODEL_SIZE
            require(chroma.capacity() >= plane * 2) { "داده رنگ خروجی مدل ناقص است." }
            for (y in 0 until height) {
                val my = resizeCoordinate(y, height, MODEL_SIZE)
                for (x in 0 until width) {
                    val mx = resizeCoordinate(x, width, MODEL_SIZE)
                    val index = y * width + x
                    val guideL = luminance[index]
                    val a = EdgeAwareChroma.sample(chroma, 0, MODEL_SIZE, mx, my, guideL, modelLuminance)
                    val b = EdgeAwareChroma.sample(chroma, plane, MODEL_SIZE, mx, my, guideL, modelLuminance)
                    outputPixels[index] = LabColorMath.labToArgb(luminance[index], a, b)
                }
            }
            enhanceDetailAndClarity(width, height)
            return Bitmap.createBitmap(outputPixels, width, height, Bitmap.Config.ARGB_8888)
        } finally {
            result.close()
        }
    }

    private fun elapsedSeconds(start: Long): String =
        String.format(java.util.Locale.US, "%.2f", (System.nanoTime() - start) / 1_000_000_000.0)

    private fun ensureFrameBuffers(width: Int, height: Int) {
        if (cachedWidth == width && cachedHeight == height) return
        val size = Math.multiplyExact(width, height)
        luminance = FloatArray(size)
        outputPixels = IntArray(size)
        enhancedLuma = FloatArray(size)
        cachedWidth = width
        cachedHeight = height
    }

    /**
     * Conservative, frame-local detail enhancement after AI colorization.
     * It sharpens luminance only, preserving the model's predicted hue/chroma.
     * This cannot reconstruct details absent from the source.
     */
    private fun enhanceDetailAndClarity(width: Int, height: Int) {
        val size = width * height
        for (i in 0 until size) {
            val p = outputPixels[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            enhancedLuma[i] = 0.2126f * r + 0.7152f * g + 0.0722f * b
        }
        for (y in 0 until height) {
            val ym = (y - 1).coerceAtLeast(0)
            val yp = (y + 1).coerceAtMost(height - 1)
            for (x in 0 until width) {
                val xm = (x - 1).coerceAtLeast(0)
                val xp = (x + 1).coerceAtMost(width - 1)
                val i = y * width + x
                val center = enhancedLuma[i]
                val blur = (
                    enhancedLuma[ym * width + xm] +
                    2f * enhancedLuma[ym * width + x] +
                    enhancedLuma[ym * width + xp] +
                    2f * enhancedLuma[y * width + xm] +
                    4f * center +
                    2f * enhancedLuma[y * width + xp] +
                    enhancedLuma[yp * width + xm] +
                    2f * enhancedLuma[yp * width + x] +
                    enhancedLuma[yp * width + xp]
                ) / 16f
                val detail = (center - blur).coerceIn(-28f, 28f)
                val target = (center + detail * 0.42f).coerceIn(0f, 255f)
                val gain = if (center > 1f) (target / center).coerceIn(0.72f, 1.35f) else 1f
                val p = outputPixels[i]
                val r = (((p ushr 16) and 0xFF) * gain).toInt().coerceIn(0, 255)
                val g = (((p ushr 8) and 0xFF) * gain).toInt().coerceIn(0, 255)
                val b = ((p and 0xFF) * gain).toInt().coerceIn(0, 255)
                outputPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun compositeOnWhite(channel: Int, alpha: Int): Int =
        (channel * alpha + 255 * (255 - alpha) + 127) / 255

    private fun resizeCoordinate(dst: Int, dstSize: Int, srcSize: Int): Float {
        if (srcSize <= 1 || dstSize <= 1) return 0f
        return (((dst + 0.5f) * srcSize) / dstSize - 0.5f).coerceIn(0f, (srcSize - 1).toFloat())
    }

    private fun sample(src: FloatArray, width: Int, height: Int, x: Float, y: Float): Float {
        val x0=floor(x).toInt().coerceIn(0,width-1); val y0=floor(y).toInt().coerceIn(0,height-1)
        val x1=(x0+1).coerceAtMost(width-1); val y1=(y0+1).coerceAtMost(height-1)
        val dx=x-x0; val dy=y-y0
        val top=src[y0*width+x0]*(1f-dx)+src[y0*width+x1]*dx
        val bottom=src[y1*width+x0]*(1f-dx)+src[y1*width+x1]*dx
        return top*(1f-dy)+bottom*dy
    }

    private fun sample(src: FloatBuffer, offset: Int, size: Int, x: Float, y: Float): Float {
        val x0=floor(x).toInt().coerceIn(0,size-1); val y0=floor(y).toInt().coerceIn(0,size-1)
        val x1=(x0+1).coerceAtMost(size-1); val y1=(y0+1).coerceAtMost(size-1)
        val dx=x-x0; val dy=y-y0
        val top=src.get(offset+y0*size+x0)*(1f-dx)+src.get(offset+y0*size+x1)*dx
        val bottom=src.get(offset+y1*size+x0)*(1f-dx)+src.get(offset+y1*size+x1)*dx
        return top*(1f-dy)+bottom*dy
    }

    override fun close() { session.close(); sessionOptions.close() }
    companion object { private const val MODEL_SIZE = 256 }
}
