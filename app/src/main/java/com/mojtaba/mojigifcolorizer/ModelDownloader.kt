package com.mojtaba.mojigifcolorizer

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal object ModelDownloader {
    const val EXPECTED_BYTES = 121_324_284L
    private const val MODEL_SHA256 = "324c626acebe624c3f10fcdf1ca85f3c1ba9e896f1457b2ad5072237e34b5c87"
    private const val MODEL_URL =
        "https://huggingface.co/ipsilondev/ddcolor-onnx/resolve/main/ddcolor_paper_tiny.onnx"

    fun modelFile(context: Context): File =
        File(File(context.applicationContext.filesDir, "models"), "ddcolor_paper_tiny.onnx")

    fun isReady(context: Context): Boolean {
        val file = modelFile(context)
        return file.isFile && file.length() == EXPECTED_BYTES
    }

    @Throws(Exception::class)
    fun ensureModelFile(context: Context, onProgress: (Int) -> Unit): File {
        val target = modelFile(context)
        if (isReady(context)) {
            onProgress(100)
            return target
        }

        val parent = target.parentFile ?: error("Model directory is unavailable.")
        if (!parent.exists() && !parent.mkdirs()) error("ساخت پوشه مدل ناموفق بود.")
        val temporary = File(parent, target.name + ".download")
        temporary.delete()

        var connection: HttpURLConnection? = null
        try {
            connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "MojiGifColorizer/1.0")
            }
            val response = connection.responseCode
            if (response !in 200..299) {
                throw java.io.IOException("Model download returned HTTP " + response + ".")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            val reportedLength = connection.contentLengthLong
            BufferedInputStream(connection.inputStream).use { input ->
                BufferedOutputStream(FileOutputStream(temporary)).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) {
                            throw InterruptedException("Model download cancelled.")
                        }
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        downloaded += count
                        val denominator = if (reportedLength > 0) reportedLength else EXPECTED_BYTES
                        onProgress(((downloaded * 100L) / denominator).toInt().coerceIn(0, 99))
                    }
                }
            }

            if (downloaded != EXPECTED_BYTES) {
                throw java.io.IOException("حجم مدل کامل نیست: " + downloaded + " bytes.")
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualHash.equals(MODEL_SHA256, ignoreCase = true)) {
                throw java.io.IOException("صحت فایل مدل با SHA-256 تأیید نشد.")
            }

            if (target.exists() && !target.delete()) {
                throw java.io.IOException("جایگزینی فایل مدل قبلی ناموفق بود.")
            }
            if (!temporary.renameTo(target)) {
                throw java.io.IOException("ثبت نهایی فایل مدل ناموفق بود.")
            }
            onProgress(100)
            return target
        } catch (error: Exception) {
            temporary.delete()
            throw error
        } finally {
            connection?.disconnect()
        }
    }

    fun deleteModel(context: Context): Boolean {
        val file = modelFile(context)
        val temporary = File(file.parentFile, file.name + ".download")
        val removedModel = !file.exists() || file.delete()
        temporary.delete()
        return removedModel
    }
}
