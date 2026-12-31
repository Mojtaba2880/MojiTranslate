package com.mojtaba.mojigifcolorizer

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal object ModelDownloader {
    const val EXPECTED_BYTES = 16_039_257L
    private const val MODEL_SHA256 =
        "911fb777328fcfbeeb89cc25dca70092cf2de4686ede1edd44a8ccebc89ea341"
    private const val MODEL_URL =
        "https://huggingface.co/User-2468/mini-unet-colorizer/resolve/1a9eb8a/colorizer.onnx"
    private const val MAX_RETRIES = 5
    private const val CONNECT_TIMEOUT_MS = 45_000
    private const val READ_TIMEOUT_MS = 120_000

    private class HttpStatusException(val statusCode: Int, message: String) : IOException(message)
    private class ChecksumMismatchException :
        IOException("SHA-256 فایل دانلودشده با مدل رسمی مطابقت ندارد.")

    fun modelFile(context: Context): File =
        File(File(context.applicationContext.filesDir, "models"), "mini_colorizer_v3.onnx")

    private fun partialFile(context: Context): File =
        File(modelFile(context).parentFile, "mini_colorizer_v3.onnx.part")

    private fun etagFile(context: Context): File =
        File(modelFile(context).parentFile, "mini_colorizer_v3.onnx.etag")

    fun isReady(context: Context): Boolean {
        val file = modelFile(context)
        return file.isFile && file.length() == EXPECTED_BYTES
    }

    fun downloadedBytes(context: Context): Long =
        partialFile(context).takeIf { it.isFile }?.length()?.coerceIn(0L, EXPECTED_BYTES) ?: 0L

    fun downloadedPercent(context: Context): Int =
        ((downloadedBytes(context) * 100L) / EXPECTED_BYTES).toInt().coerceIn(0, 99)

    @Throws(Exception::class)
    fun ensureModelFile(context: Context, onProgress: (Int) -> Unit): File {
        val target = modelFile(context)
        if (isReady(context)) {
            onProgress(100)
            return target
        }

        val parent = target.parentFile ?: error("Model directory is unavailable.")
        if (!parent.exists() && !parent.mkdirs()) error("ساخت پوشه مدل ناموفق بود.")

        val temporary = partialFile(context)
        val etag = etagFile(context)
        File(parent, "mini_colorizer_v3.onnx.download").delete()

        if (temporary.length() > EXPECTED_BYTES) {
            temporary.delete()
            etag.delete()
        }

        var retryCount = 0
        var checksumRetries = 0
        onProgress(downloadedPercent(context))

        while (true) {
            if (Thread.currentThread().isInterrupted) {
                throw InterruptedException("دانلود مدل لغو شد؛ فایل ناقص برای ادامه نگه داشته شد.")
            }

            var connection: HttpURLConnection? = null
            try {
                val requestedOffset = temporary.length()
                connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "MojiGifColorizer/1.0")
                    setRequestProperty("Accept-Encoding", "identity")
                    setRequestProperty("Cache-Control", "no-cache")
                    if (requestedOffset > 0L) {
                        setRequestProperty("Range", "bytes=$requestedOffset-")
                        etag.takeIf { it.isFile }?.readText()?.trim()
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { setRequestProperty("If-Range", it) }
                    }
                }

                val response = connection.responseCode
                if (response == 416) {
                    if (temporary.length() == EXPECTED_BYTES) {
                        verifyAndInstall(temporary, etag, target)
                        onProgress(100)
                        return target
                    }
                    temporary.delete()
                    etag.delete()
                    throw IOException("سرور محدوده ادامه دانلود را نپذیرفت؛ دریافت از ابتدا آغاز می‌شود.")
                }

                if (response !in 200..299) {
                    throw HttpStatusException(response, "سرور دانلود مدل پاسخ HTTP " + response + " داد.")
                }

                val contentRange = connection.getHeaderField("Content-Range")
                val append = ModelDownloadPolicy.canAppend(
                    requestedOffset, response, contentRange, EXPECTED_BYTES
                )

                if (response == 206 && !append &&
                    !ModelDownloadPolicy.rangeStartsAtZero(response, contentRange, EXPECTED_BYTES)
                ) {
                    temporary.delete()
                    etag.delete()
                    throw IOException("پاسخ محدوده‌ای سرور معتبر نبود؛ دانلود از ابتدا تکرار می‌شود.")
                }

                if (ModelDownloadPolicy.shouldRestartFromBeginning(requestedOffset, response)) {
                    temporary.delete()
                    etag.delete()
                }

                val responseEtag = connection.getHeaderField("ETag")?.trim()
                if (!responseEtag.isNullOrEmpty()) etag.writeText(responseEtag)

                val offsetForThisResponse = if (append) requestedOffset else 0L
                BufferedInputStream(connection.inputStream).use { input ->
                    BufferedOutputStream(FileOutputStream(temporary, append)).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = offsetForThisResponse
                        while (true) {
                            if (Thread.currentThread().isInterrupted) {
                                throw InterruptedException("دانلود مدل لغو شد؛ فایل ناقص نگه داشته شد.")
                            }
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            downloaded += count
                            onProgress(((downloaded * 100L) / EXPECTED_BYTES).toInt().coerceIn(0, 99))
                        }
                        output.flush()
                    }
                }

                val actualBytes = temporary.length()
                if (actualBytes < EXPECTED_BYTES) {
                    throw EOFException(
                        "ارتباط پیش از تکمیل مدل قطع شد؛ " + actualBytes +
                            " از " + EXPECTED_BYTES + " بایت دریافت شده است."
                    )
                }
                if (actualBytes > EXPECTED_BYTES) {
                    temporary.delete()
                    etag.delete()
                    throw IOException("حجم فایل دریافتی از اندازه مدل رسمی بیشتر است.")
                }

                verifyAndInstall(temporary, etag, target)
                onProgress(100)
                return target
            } catch (error: ChecksumMismatchException) {
                connection?.disconnect()
                connection = null
                temporary.delete()
                etag.delete()
                if (checksumRetries >= 1) throw error
                checksumRetries++
                retryCount = 0
                onProgress(0)
                sleepBeforeRetry(0)
            } catch (error: HttpStatusException) {
                connection?.disconnect()
                connection = null
                if (!isRetryable(error.statusCode) || retryCount >= MAX_RETRIES) {
                    throw IOException(
                        "دانلود مدل متوقف شد (HTTP " + error.statusCode +
                            "). فایل ناقص حفظ شده است.",
                        error
                    )
                }
                onProgress(downloadedPercent(context))
                sleepBeforeRetry(retryCount)
                retryCount++
            } catch (error: IOException) {
                connection?.disconnect()
                connection = null
                if (retryCount >= MAX_RETRIES) {
                    throw IOException(
                        "اتصال چند بار قطع شد. " + downloadedPercent(context) +
                            "٪ فایل نگه داشته شده؛ با فشردن دوباره دکمه دانلود از همان‌جا ادامه می‌یابد. " +
                            (error.message ?: "خطای شبکه"),
                        error
                    )
                }
                onProgress(downloadedPercent(context))
                sleepBeforeRetry(retryCount)
                retryCount++
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun isRetryable(statusCode: Int): Boolean =
        statusCode == 408 || statusCode == 425 || statusCode == 429 ||
            statusCode == 500 || statusCode == 502 || statusCode == 503 || statusCode == 504

    private fun sleepBeforeRetry(retryIndex: Int) {
        Thread.sleep(ModelDownloadPolicy.retryDelayMs(retryIndex))
    }

    private fun verifyAndInstall(temporary: File, etag: File, target: File) {
        if (temporary.length() != EXPECTED_BYTES) {
            throw EOFException("حجم فایل مدل کامل نیست: " + temporary.length() + " بایت.")
        }
        val actualHash = sha256(temporary)
        if (!actualHash.equals(MODEL_SHA256, ignoreCase = true)) throw ChecksumMismatchException()
        if (target.exists() && !target.delete()) throw IOException("جایگزینی فایل مدل قبلی ناموفق بود.")
        if (!temporary.renameTo(target)) throw IOException("ثبت نهایی فایل مدل ناموفق بود.")
        etag.delete()
        File(target.parentFile, "ddcolor_paper_tiny.onnx").delete()
        File(target.parentFile, "ddcolor_paper_tiny.onnx.part").delete()
        File(target.parentFile, "ddcolor_paper_tiny.onnx.etag").delete()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                if (Thread.currentThread().isInterrupted) {
                    throw InterruptedException("بررسی SHA-256 لغو شد.")
                }
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun deleteModel(context: Context): Boolean {
        val target = modelFile(context)
        val temporary = partialFile(context)
        val etag = etagFile(context)
        val oldTemporary = File(target.parentFile, target.name + ".download")
        val removedModel = !target.exists() || target.delete()
        temporary.delete()
        etag.delete()
        oldTemporary.delete()
        File(target.parentFile, "ddcolor_paper_tiny.onnx").delete()
        File(target.parentFile, "ddcolor_paper_tiny.onnx.part").delete()
        File(target.parentFile, "ddcolor_paper_tiny.onnx.etag").delete()
        return removedModel
    }
}
