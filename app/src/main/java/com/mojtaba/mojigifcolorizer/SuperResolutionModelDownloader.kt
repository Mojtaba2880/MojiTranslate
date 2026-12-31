package com.mojtaba.mojigifcolorizer

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads the pinned Real-ESRGAN x2plus ONNX model.
 * The checksum is verified before the model is made available to inference.
 */
internal object SuperResolutionModelDownloader {
    private const val MODEL_URL =
        "https://huggingface.co/skillsafe-ai/realesrgan-x2plus/resolve/8166b63/model.onnx"
    private const val SHA256 =
        "7eb5e9eb507df603c0c04b49b23c86a362e0a01575bfbbac891d970f9c331888"

    fun modelFile(context: Context): File =
        File(File(context.applicationContext.filesDir, "models"), "realesrgan_x2plus.onnx")

    fun isReady(context: Context): Boolean {
        val file = modelFile(context)
        val marker = File(file.parentFile, file.name + ".verified")
        return file.isFile && file.length() >= 50L * 1024L * 1024L &&
            marker.isFile && marker.readText().trim() == SHA256
    }

    fun ensureModelFile(context: Context, onProgress: (Int) -> Unit): File {
        val target = modelFile(context)
        val parent = target.parentFile ?: error("Model directory is unavailable.")
        if (!parent.exists() && !parent.mkdirs()) error("ساخت پوشه مدل ارتقای وضوح ناموفق بود.")
        if (isReady(context) && sha256(target) == SHA256) {
            onProgress(100)
            return target
        }

        val temporary = File(parent, target.name + ".part")
        temporary.delete()
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 45_000
            readTimeout = 180_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "MojiGifColorizer/1.3")
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) error("سرور مدل ارتقای وضوح پاسخ HTTP $status داد.")
            val length = connection.contentLengthLong
            BufferedInputStream(connection.inputStream).use { input ->
                BufferedOutputStream(FileOutputStream(temporary)).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var received = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) {
                            throw InterruptedException("دانلود مدل ارتقای وضوح لغو شد.")
                        }
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        received += count
                        if (length > 0L) onProgress((received * 100L / length).toInt().coerceIn(0, 99))
                    }
                    output.flush()
                }
            }
        } catch (error: Exception) {
            temporary.delete()
            throw error
        } finally {
            connection.disconnect()
        }

        if (!temporary.isFile || sha256(temporary) != SHA256) {
            temporary.delete()
            throw IllegalStateException("اعتبارسنجی SHA-256 مدل Real-ESRGAN ناموفق بود؛ مدل نصب نشد.")
        }
        if (target.exists() && !target.delete()) {
            temporary.delete()
            throw IllegalStateException("جایگزینی مدل قبلی ارتقای وضوح ناموفق بود.")
        }
        if (!temporary.renameTo(target)) {
            temporary.delete()
            throw IllegalStateException("ثبت مدل ارتقای وضوح ناموفق بود.")
        }
        File(parent, target.name + ".verified").writeText(SHA256)
        onProgress(100)
        return target
    }

    fun deleteModel(context: Context): Boolean {
        val target = modelFile(context)
        val partial = File(target.parentFile, target.name + ".part")
        val marker = File(target.parentFile, target.name + ".verified")
        val deleted = !target.exists() || target.delete()
        partial.delete()
        marker.delete()
        return deleted
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
