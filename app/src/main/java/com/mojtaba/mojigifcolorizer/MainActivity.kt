package com.mojtaba.mojigifcolorizer

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var selectedGif: File? = null
    @Volatile private var outputGif: File? = null
    @Volatile private var modelReady = false
    @Volatile private var busy = false

    private lateinit var preview: GifPreviewView
    private lateinit var fileInfo: TextView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var chooseButton: Button
    private lateinit var downloadButton: Button
    private lateinit var processButton: Button
    private lateinit var saveButton: Button
    private lateinit var deleteModelButton: Button

    private val openGif = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readSelectedGif(uri)
    }

    private val createGif = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/gif")
    ) { uri ->
        if (uri != null) saveOutputGif(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(245, 247, 251)
        window.navigationBarColor = Color.rgb(245, 247, 251)
        window.decorView.systemUiVisibility =
            window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        modelReady = ModelDownloader.isReady(applicationContext)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(22), dp(18), dp(28))
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }

        content.addView(TextView(this).apply {
            text = "Moji GIF Colorizer"
            textSize = 27f
            setTextColor(Color.rgb(25, 36, 58))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(8))
        })
        content.addView(TextView(this).apply {
            text = "رنگ‌آمیزی هوشمند GIFهای سیاه‌وسفید با پردازش روی خود گوشی"
            textSize = 15f
            setTextColor(Color.rgb(75, 86, 108))
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(4), dp(18))
        })

        preview = GifPreviewView(this)
        content.addView(preview, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(210)
        ))

        fileInfo = label("هنوز فایلی انتخاب نشده است.")
        content.addView(fileInfo)

        chooseButton = actionButton("انتخاب GIF از گوشی") {
            if (!busy) openGif.launch(arrayOf("image/gif", "image/*"))
        }
        content.addView(chooseButton)

        content.addView(label(
            "مدل هوش مصنوعی DDColor-Tiny حدود ۱۱۶ مگابایت است. فقط یک‌بار دانلود می‌شود؛ بعد از آن رنگ‌آمیزی بدون ارسال فایل به سرور انجام می‌شود."
        ))

        downloadButton = actionButton(
            if (modelReady) "مدل هوش مصنوعی آماده است"
            else downloadButtonTitle()
        ) { downloadModel() }
        content.addView(downloadButton)

        processButton = actionButton("شروع رنگی‌سازی GIF") { processGif() }
        content.addView(processButton)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = ModelDownloader.downloadedPercent(applicationContext)
        }
        content.addView(progress, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
        ).apply {
            topMargin = dp(10)
            bottomMargin = dp(8)
        })

        status = label(
            if (ModelDownloader.downloadedBytes(applicationContext) > 0L && !modelReady) {
                "دانلود قبلی کامل نشده است؛ با زدن دکمه، دریافت از همان درصد ادامه پیدا می‌کند."
            } else {
                "برای شروع، یک GIF سیاه‌وسفید انتخاب کن."
            }
        )
        content.addView(status)

        saveButton = actionButton("ذخیره / دانلود GIF رنگی") {
            outputGif?.takeIf { it.isFile }?.let {
                createGif.launch("MojiGifColorizer-colorized.gif")
            }
        }
        content.addView(saveButton)

        deleteModelButton = actionButton("حذف مدل دانلودشده و آزادسازی فضا") {
            deleteModel()
        }
        content.addView(deleteModelButton)

        content.addView(label(
            "رنگ‌ها پیش‌بینی هوش مصنوعی هستند و لزوماً رنگ تاریخی واقعی نیستند. وضوح پیکسلی اصلی حفظ می‌شود و شارپ‌سازی ملایم روی روشنایی اعمال می‌شود. GIF در هر فریم حداکثر ۲۵۶ رنگ دارد؛ بخش‌های شفاف روی سفید قرار می‌گیرند."
        ))
        content.addView(label(
            "برای جلوگیری از فشار حافظه، حجم فایل ورودی حداکثر ۸۰ مگابایت و ابعاد هر فریم حداکثر ۴٬۱۹۴٬۳۰۴ پیکسل است. پردازش GIFهای طولانی ممکن است روی Galaxy M33 زمان‌بر باشد؛ هنگام پردازش برنامه را باز نگه دار."
        ))
        content.addView(label(
            "تصویر فقط روی گوشی پردازش می‌شود. اینترنت فقط برای دریافت اولیه مدل لازم است."
        ))

        setContentView(scroll)
        updateButtons()
    }

    private fun readSelectedGif(uri: Uri) {
        setBusy(true)
        status.text = "در حال دریافت و بررسی GIF…"
        worker.execute {
            var copied: File? = null
            try {
                copied = File(cacheDir, "selected-" + System.currentTimeMillis() + ".gif")
                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalArgumentException("خواندن فایل انتخاب‌شده ممکن نیست.")
                input.use { source ->
                    FileOutputStream(copied).use { target ->
                        val buffer = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            if (Thread.currentThread().isInterrupted) {
                                throw InterruptedException("خواندن فایل لغو شد.")
                            }
                            val count = source.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_INPUT_BYTES) {
                                throw IllegalArgumentException("حجم GIF باید کمتر از ۸۰ مگابایت باشد.")
                            }
                            target.write(buffer, 0, count)
                        }
                    }
                }

                val bytes = copied.readBytes()
                val info = GifColorizationEngine.inspect(bytes)
                if (!info.isGrayscale) {
                    throw IllegalArgumentException("در یک یا چند فریم رنگ تشخیص داده شد؛ لطفاً GIF سیاه‌وسفید انتخاب کن.")
                }

                val old = selectedGif
                selectedGif = copied
                outputGif?.delete()
                outputGif = null
                old?.delete()
                runOnUiThread {
                    preview.show(copied)
                    fileInfo.text = "فایل شناسایی شد: " + info.width + "×" + info.height +
                        " پیکسل | " + info.frameCount + " فریم | " +
                        String.format(Locale.US, "%.1f", info.totalDurationMs / 1000.0) + " ثانیه"
                    status.text = "GIF متحرک و سیاه‌وسفید با موفقیت شناسایی شد."
                    progress.progress = 0
                    setBusy(false)
                }
            } catch (error: Exception) {
                copied?.delete()
                runOnUiThread {
                    status.text = error.message ?: "خواندن GIF ناموفق بود."
                    setBusy(false)
                }
            }
        }
    }

    private fun downloadModel() {
        if (busy || modelReady) return
        setBusy(true)
        val startingPercent = ModelDownloader.downloadedPercent(applicationContext)
        progress.progress = startingPercent
        status.text = if (startingPercent > 0) {
            "ادامه دانلود مدل از " + startingPercent + "٪؛ قطع ارتباط باعث از دست رفتن فایل قبلی نمی‌شود…"
        } else {
            "در حال دریافت مدل هوش مصنوعی…"
        }
        worker.execute {
            try {
                ModelDownloader.ensureModelFile(applicationContext) { value ->
                    runOnUiThread {
                        progress.progress = value
                        status.text = "دریافت مدل هوش مصنوعی: " + value + "٪"
                    }
                }
                runOnUiThread {
                    modelReady = true
                    status.text = "مدل دانلود شد و اندازه و SHA-256 آن تأیید شد."
                    progress.progress = 100
                    setBusy(false)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    val remainingPercent = ModelDownloader.downloadedPercent(applicationContext)
                    progress.progress = remainingPercent
                    status.text = if (remainingPercent > 0) {
                        "اتصال قطع شد؛ " + remainingPercent +
                            "٪ فایل حفظ شده است. دوباره دکمه دانلود را بزن تا از همان‌جا ادامه یابد. " +
                            (error.message ?: "")
                    } else {
                        error.message ?: "دریافت مدل ناموفق بود؛ اتصال اینترنت را بررسی کن."
                    }
                    setBusy(false)
                }
            }
        }
    }

    private fun processGif() {
        val source = selectedGif ?: return
        if (busy || !modelReady) return
        setBusy(true)
        progress.max = 100
        progress.progress = 0
        status.text = "در حال آماده‌سازی رنگ‌آمیزی…"

        worker.execute {
            try {
                val input = source.readBytes()
                val target = File(cacheDir, "moji-colorized.gif")
                val model = ModelDownloader.modelFile(applicationContext)
                DdColorizer(model).use { colorizer ->
                    GifColorizationEngine.process(input, target, colorizer) { complete, total ->
                        runOnUiThread {
                            progress.max = total
                            progress.progress = complete
                            status.text = "رنگ‌آمیزی فریم " + complete + " از " + total
                        }
                    }
                }
                outputGif = target
                runOnUiThread {
                    preview.show(target)
                    status.text = "تمام فریم‌ها رنگ‌آمیزی شدند؛ GIF خروجی آماده ذخیره است."
                    progress.progress = progress.max
                    setBusy(false)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = error.message ?: "رنگ‌آمیزی GIF ناموفق بود."
                    setBusy(false)
                }
            }
        }
    }

    private fun saveOutputGif(destination: Uri) {
        val source = outputGif?.takeIf { it.isFile } ?: return
        setBusy(true)
        status.text = "در حال ذخیره GIF رنگی…"
        worker.execute {
            try {
                val output = contentResolver.openOutputStream(destination)
                    ?: throw IllegalStateException("ساخت فایل مقصد ممکن نیست.")
                output.use { sink ->
                    source.inputStream().use { input -> input.copyTo(sink) }
                }
                runOnUiThread {
                    status.text = "GIF رنگی در محل انتخاب‌شده ذخیره شد."
                    setBusy(false)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = error.message ?: "ذخیره فایل ناموفق بود."
                    setBusy(false)
                }
            }
        }
    }

    private fun deleteModel() {
        if (busy || !modelReady) return
        val deleted = ModelDownloader.deleteModel(applicationContext)
        modelReady = false
        status.text = if (deleted) "مدل حذف شد و فضای ذخیره‌سازی آزاد شد."
        else "حذف مدل انجام نشد."
        updateButtons()
    }

    private fun downloadButtonTitle(): String {
        val percent = ModelDownloader.downloadedPercent(applicationContext)
        return if (percent > 0) "ادامه دانلود مدل (" + percent + "٪)"
        else "دانلود مدل هوش مصنوعی (حدود ۱۱۶ مگابایت)"
    }

    private fun setBusy(value: Boolean) {
        busy = value
        if (value) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateButtons()
    }

    private fun updateButtons() {
        if (!::chooseButton.isInitialized) return
        chooseButton.isEnabled = !busy
        downloadButton.isEnabled = !busy && !modelReady
        downloadButton.text = if (modelReady) "مدل هوش مصنوعی آماده است"
        else "دانلود مدل هوش مصنوعی (حدود ۱۱۶ مگابایت)"
        processButton.isEnabled = !busy && modelReady && selectedGif?.isFile == true
        saveButton.isEnabled = !busy && outputGif?.isFile == true
        deleteModelButton.isEnabled = !busy && modelReady
    }

    private fun label(textValue: String): TextView = TextView(this).apply {
        text = textValue
        textSize = 14f
        setTextColor(Color.rgb(65, 75, 96))
        setPadding(dp(4), dp(10), dp(4), dp(10))
    }

    private fun actionButton(title: String, action: () -> Unit): Button =
        Button(this).apply {
            text = title
            isAllCaps = false
            textSize = 15f
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(5)
                bottomMargin = dp(5)
            }
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val MAX_INPUT_BYTES = 80L * 1024L * 1024L
    }
}
