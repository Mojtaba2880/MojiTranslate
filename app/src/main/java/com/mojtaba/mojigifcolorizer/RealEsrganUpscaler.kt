package com.mojtaba.mojigifcolorizer

import android.graphics.Bitmap
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.Closeable
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Tiled 2x Real-ESRGAN inference. Each tile includes a 16px context border;
 * only its center is copied, avoiding seams while keeping peak tensor memory low.
 */
internal class RealEsrganUpscaler(modelFile: java.io.File) : Closeable {
    private val environment = OrtEnvironment.getEnvironment()
    private val sessionOptions: OrtSession.SessionOptions
    private val session: OrtSession
    private val inputName: String
    private val outputName: String

    private val tileSize: Int
    private val coreSize: Int
    private val outputTile: Int
    private val inputBuffer: FloatBuffer

    init {
        val optimized = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            addConfigEntry("session.intra_op.allow_spinning", "0")
        }
        val xnnSession = try {
            optimized.addXnnpack(mapOf("intra_op_num_threads" to "2"))
            environment.createSession(modelFile.absolutePath, optimized)
        } catch (_: Exception) {
            runCatching { optimized.close() }
            null
        }
        if (xnnSession != null) {
            sessionOptions = optimized
            session = xnnSession
        } else {
            val cpu = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            sessionOptions = cpu
            session = environment.createSession(modelFile.absolutePath, cpu)
        }

        inputName = session.inputNames.firstOrNull() ?: error("مدل ارتقای وضوح ورودی ندارد.")
        outputName = session.outputNames.firstOrNull() ?: error("مدل ارتقای وضوح خروجی ندارد.")
        val inputShape = (session.inputInfo[inputName]?.info as? TensorInfo)?.shape
            ?: error("ساختار ورودی مدل ارتقای وضوح معتبر نیست.")
        val outputShape = (session.outputInfo[outputName]?.info as? TensorInfo)?.shape
            ?: error("ساختار خروجی مدل ارتقای وضوح معتبر نیست.")
        require(inputShape.size == 4 && inputShape[1] == 3L &&
            outputShape.size == 4 && outputShape[1] == 3L) {
            "ساختار RGB مدل Real-ESRGAN با برنامه سازگار نیست."
        }
        val declaredHeight = inputShape[2]
        val declaredWidth = inputShape[3]
        require(declaredHeight == declaredWidth || declaredHeight <= 0L || declaredWidth <= 0L) {
            "ورودی مدل Real-ESRGAN باید مربعی باشد."
        }
        // Larger tiles reduce inference calls when the exported graph supports dynamic shapes.
        tileSize = if (declaredHeight > 0L && declaredWidth > 0L) declaredHeight.toInt() else 256
        require(tileSize >= BORDER * 2 + 16) { "اندازه ورودی مدل Real-ESRGAN برای قطعه‌بندی کافی نیست." }
        outputTile = tileSize * SCALE
        if (outputShape[2] > 0L && outputShape[2] != outputTile.toLong()) {
            throw IllegalArgumentException("اندازه خروجی مدل Real-ESRGAN با مقیاس دوبرابر سازگار نیست.")
        }
        if (outputShape[3] > 0L && outputShape[3] != outputTile.toLong()) {
            throw IllegalArgumentException("اندازه خروجی مدل Real-ESRGAN با مقیاس دوبرابر سازگار نیست.")
        }
        coreSize = tileSize - BORDER * 2
        inputBuffer = java.nio.ByteBuffer.allocateDirect(tileSize * tileSize * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
    }

    fun upscale(
        source: Bitmap,
        onTileProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): Bitmap {
        val width = source.width
        val height = source.height
        val outputWidth = Math.multiplyExact(width, SCALE)
        val outputHeight = Math.multiplyExact(height, SCALE)
        require(GifProcessingPolicy.isSafeFrameSize(outputWidth, outputHeight)) {
            "برای ارتقای دوبرابری، ابعاد فریم ورودی بیش از حد مجاز حافظه گوشی است."
        }

        val sourcePixels = IntArray(width * height)
        source.getPixels(sourcePixels, 0, width, 0, 0, width, height)
        val outputPixels = IntArray(outputWidth * outputHeight)

        val totalTiles = ((width + coreSize - 1) / coreSize) * ((height + coreSize - 1) / coreSize)
        var completedTiles = 0
        var coreY = 0
        while (coreY < height) {
            val coreHeight = minOf(coreSize, height - coreY)
            var coreX = 0
            while (coreX < width) {
                if (Thread.currentThread().isInterrupted) {
                    throw InterruptedException("ارتقای وضوح انیمیشن لغو شد.")
                }
                val coreWidth = minOf(coreSize, width - coreX)
                fillInputTile(sourcePixels, width, height, coreX, coreY)
                inputBuffer.rewind()
                val tensor = OnnxTensor.createTensor(
                    environment, inputBuffer, longArrayOf(1, 3, tileSize.toLong(), tileSize.toLong())
                )
                val result = try {
                    session.run(mapOf(inputName to tensor))
                } finally {
                    tensor.close()
                }
                try {
                    val output = result.get(0) as? OnnxTensor
                        ?: error("مدل Real-ESRGAN خروجی معتبر تولید نکرد.")
                    val values = output.floatBuffer
                        ?: error("خروجی مدل Real-ESRGAN از نوع float نیست.")
                    val outputPlane = outputTile * outputTile
                    require(values.capacity() >= outputPlane * 3) {
                        "ابعاد خروجی مدل Real-ESRGAN با اندازه مورد انتظار سازگار نیست."
                    }
                    copyTileCenter(
                        values, outputPixels, outputWidth,
                        coreX, coreY, coreWidth, coreHeight
                    )
                    completedTiles++
                    onTileProgress(completedTiles, totalTiles)
                } finally {
                    result.close()
                }
                coreX += coreWidth
            }
            coreY += coreHeight
        }
        return Bitmap.createBitmap(outputPixels, outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
    }

    private fun fillInputTile(
        pixels: IntArray,
        width: Int,
        height: Int,
        coreX: Int,
        coreY: Int
    ) {
        val originX = coreX - BORDER
        val originY = coreY - BORDER
        val plane = tileSize * tileSize
        for (y in 0 until tileSize) {
            val sourceY = (originY + y).coerceIn(0, height - 1)
            for (x in 0 until tileSize) {
                val sourceX = (originX + x).coerceIn(0, width - 1)
                val pixel = pixels[sourceY * width + sourceX]
                val index = y * tileSize + x
                inputBuffer.put(index, ((pixel ushr 16) and 0xFF) / 255f)
                inputBuffer.put(plane + index, ((pixel ushr 8) and 0xFF) / 255f)
                inputBuffer.put(plane * 2 + index, (pixel and 0xFF) / 255f)
            }
        }
    }

    private fun copyTileCenter(
        values: FloatBuffer,
        destination: IntArray,
        outputWidth: Int,
        coreX: Int,
        coreY: Int,
        coreWidth: Int,
        coreHeight: Int
    ) {
        val plane = outputTile * outputTile
        val sourceOffset = BORDER * SCALE
        for (y in 0 until coreHeight * SCALE) {
            val sourceY = sourceOffset + y
            val destinationY = (coreY * SCALE + y) * outputWidth + coreX * SCALE
            for (x in 0 until coreWidth * SCALE) {
                val sourceIndex = sourceY * outputTile + sourceOffset + x
                val red = (values.get(sourceIndex).coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                val green = (values.get(plane + sourceIndex).coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                val blue = (values.get(plane * 2 + sourceIndex).coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                destination[destinationY + x] =
                    (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
    }

    override fun close() {
        session.close()
        sessionOptions.close()
    }

    private companion object {
        const val SCALE = 2
        const val BORDER = 16
    }
}
