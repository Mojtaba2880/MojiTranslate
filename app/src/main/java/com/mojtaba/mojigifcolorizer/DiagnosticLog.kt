package com.mojtaba.mojigifcolorizer

import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object DiagnosticLog {
    private const val FILE_NAME = "moji-diagnostics.txt"
    private const val MAX_BYTES = 1024L * 1024L
    private val lock = Any()
    private var startedAt = 0L

    fun start(directory: File, appVersion: String, input: AnimationMetadata, mode: String) {
        synchronized(lock) {
            startedAt = System.currentTimeMillis()
            val file = File(directory, FILE_NAME)
            file.writeText(
                "MojiGifColorizer diagnostic report\n" +
                    "Time: " + timestamp() + "\n" +
                    "App: " + appVersion + "\n" +
                    "Device: " + Build.MANUFACTURER + " " + Build.MODEL + "\n" +
                    "Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n" +
                    "Input: " + input.format.title + ", " + input.width + "x" + input.height + "\\n" +
                    "Frames: " + input.frameCount + "\n" +
                    "Duration: " + input.totalDurationMs + " ms\n" +
                    "Mode: " + mode + "\n" +
                    "Note: No image pixels, source filename, or personal files are included.\n" +
                    "---- events ----\n",
                Charsets.UTF_8
            )
            appendLocked(file, "PROCESS_START")
        }
    }

    fun event(directory: File, message: String) {
        synchronized(lock) {
            val file = File(directory, FILE_NAME)
            if (!file.exists()) file.writeText("MojiGifColorizer diagnostic report\n---- events ----\n")
            appendLocked(file, message)
        }
    }

    fun failure(directory: File, error: Throwable) {
        event(directory, "ERROR " + error.javaClass.name + ": " + (error.message ?: "no message"))
        error.cause?.let { event(directory, "CAUSE " + it.javaClass.name + ": " + (it.message ?: "no message")) }
    }

    fun reportFile(directory: File): File = File(directory, FILE_NAME)

    private fun appendLocked(file: File, message: String) {
        if (file.length() > MAX_BYTES) {
            file.writeText("Diagnostic log truncated after 1 MiB.\n")
        }
        file.appendText(timestamp() + " +" + (System.currentTimeMillis() - startedAt) +
            "ms | " + message.replace('\n', ' ') + "\n", Charsets.UTF_8)
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
}
