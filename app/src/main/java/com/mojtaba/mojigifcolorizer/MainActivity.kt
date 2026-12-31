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
    @Volatile private var selectedAnimation: File? = null
    @Volatile private var outputAnimation: File? = null
    @Volatile private var selectedInputFormat: AnimationFormat? = null
    @Volatile private var outputFormat = AnimationFormat.GIF
    @Volatile private var modelReady = false
    @Volatile private var busy = false

    private lateinit var preview: GifPreviewView
    private lateinit var fileInfo: TextView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var chooseButton: Button
    private lateinit var downloadButton: Button
    private lateinit var formatButton: Button
    private lateinit var processButton: Button
    private lateinit var saveButton: Button
    private lateinit var deleteModelButton: Button

    private val openAnimation =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) readSelectedAnimation(uri)
        }

    private val createGif = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/gif")
    ) { uri -> if (uri != null) saveOutputAnimation(uri) }

    private val createWebP = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/webp")
    ) { uri -> if (uri != null) saveOutputAnimation(uri) }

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
            text = "Moji GIF / WebP Colorizer"
            textSize = 25f
            setTextColor(Color.rgb(25, 36, 58))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(8))
        })
        content.addView(TextView(this).apply {
            text = "رنگ‌آمیزی هوشمند انیمیشن‌های سیاه‌وسفید با پردازش روی خود گوشی"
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

        chooseButton = actionButton("انتخاب GIF یا WebP متحرک از گوشی") {
            if (!busy) openAnimation.launch(arrayOf("image/gif", "image/webp", "image/*"))
        }
        content.addView(chooseButton)

        content.addView(label(
            "مدل سبک Mini Colorizer v3 حدود ۱۶ مگابایت است. فقط یک‌بار دانلود می‌شود؛ بعد از آن رنگ‌آمیزی بدون ارسال فایل به سرور انجام می‌شود."
        ))

        downloadButton = actionButton(
            if (modelReady) "مدل سبک هوش مصنوعی آماده است" else downloadButtonTitle()
        ) { downloadModel() }
        content.addView(downloadButton)

        formatButton = actionButton(outputFormatLabel()) {
            if (!busy) {
                outputFormat = if (outputFormat == AnimationFormat.GIF) {
                    AnimationFormat.WEBP
                } else {
                    AnimationFormat.GIF
                }
                outputAnimation?.delete()
                outputAnimation = null
                updateButtons()
            }
        }
        content.addView(formatButton)

        processButton = actionButton("شروع رنگ‌آمیزی") { processAnimation() }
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
                "برای شروع، یک GIF یا WebP متحرک سیاه‌وسفید انتخاب کن."
            }
        )
        content.addView(status)

        saveButton = actionButton("ذخیره / دانلود انیمیشن رنگی") {
            if (outputAnimation?.isFile == true) {
                if (outputFormat == AnimationFormat.GIF) createGif.launch("MojiColorized.gif")
                else createWebP.launch("MojiColorized.webp")
            }
        }
        content.addView(saveButton)

        deleteModelButton = actionButton("حذف مدل دانلودشده و آزادسازی فضا") {
            deleteModel()
        }
        content.addView(deleteModelButton)

        content.addView(label(
            "رنگ‌ها پیش‌بینی هوش مصنوعی هستند و لزوماً رنگ تاریخی واقعی نیستند. وضوح پیکسلی و زمان نمایش فریم‌ها حفظ می‌شود. در GIF محدودیت ۲۵۶ رنگ هر فریم وجود دارد؛ خروجی WebP با فشرده‌سازی بااتلاف ساخته می‌شود."
        ))
        content.addView(label(
            "برای جلوگیری از فشار حافظه، حجم فایل ورودی حداکثر ۸۰ مگابایت و ابعاد هر فریم حداکثر ۴٬۱۹۴٬۳۰۴ پیکسل است. هنگام پردازش برنامه را باز نگه دار."
        ))
        content.addView(label(
            "تصویر فقط روی گوشی پردازش می‌شود. اینترنت فقط برای دریافت اولیه مدل لازم است."
        ))

        setContentView(scroll)
        updateButtons()
    }

    private fun readSelectedAnimation(uri: Uri) {
        setBusy(true)
        status.text = "در حال دریافت و بررسی انیمیشن…"
        worker.execute {
            var copied: File? = null
            try {
                val temporary = File(cacheDir, "selected-" + System.currentTimeMillis() + ".animation")
                copied = temporary
                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalArgumentException("خواندن فایل انتخاب‌شده ممکن نیست.")
                input.use { source ->
                    FileOutputStream(temporary).use { target ->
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
                                throw IllegalArgumentException("حجم فایل باید کمتر از ۸۰ مگابایت باشد.")
                            }
                            target.write(buffer, 0, count)
                        }
                    }
                }

                val metadata = AnimationFrameReaders.inspect(temporary)
                if (!metadata.isGrayscale) {
                    throw IllegalArgumentException(
                        "در یک یا چند فریم رنگ تشخیص داده شد؛ لطفاً انیمیشن سیاه‌وسفید انتخاب کن."
                    )
                }

                val old = selectedAnimation
                selectedAnimation = temporary
                selectedInputFormat = metadata.format
                outputAnimation?.delete()
                outputAnimation = null
                old?.delete()

                runOnUiThread {
                    preview.show(temporary, metadata.format)
                    fileInfo.text = "فایل شناسایی شد: " + metadata.format.title + " | " +
                        metadata.width + "×" + metadata.height + " پیکسل | " +
                        metadata.frameCount + " فریم | " +
                        String.format(Locale.US, "%.1f", metadata.totalDurationMs / 1000.0) +
                        " ثانیه"
                    status.text = "انیمیشن متحرک و سیاه‌وسفید با موفقیت شناسایی شد."
                    progress.progress = 0
                    setBusy(false)
                }
            } catch (error: Exception) {
                copied?.delete()
                runOnUiThread {
                    status.text = error.message ?: "خواندن انیمیشن ناموفق بود."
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
                    status.text = "مدل سبک دانلود شد و اندازه و SHA-256 آن تأیید شد."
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

    private fun processAnimation() {
        val source = selectedAnimation ?: return
        if (busy || !modelReady) return
        val chosenOutputFormat = outputFormat
        setBusy(true)
        outputAnimation?.delete()
        outputAnimation = null
        progress.max = 100
        progress.progress = 0
        status.text = "در حال راه‌اندازی موتور هوش مصنوعی و بارگذاری مدل…"

        worker.execute {
            try {
                val target = File(cacheDir, "moji-colorized." + chosenOutputFormat.extension)
                target.delete()
                DdColorizer(ModelDownloader.modelFile(applicationContext)) { message ->
                    runOnUiThread { status.text = message }
                }.use { colorizer ->
                    runOnUiThread {
                        status.text = "مدل آماده شد؛ در حال آماده‌سازی رمزگشای انیمیشن…"
                    }
                    AnimatedImageProcessor.process(
                        source,
                        target,
                        chosenOutputFormat,
                        colorizer,
                        onStage = { message ->
                            runOnUiThread { status.text = message }
                        },
                        onFrameStarted = { current, total ->
                            runOnUiThread {
                                progress.max = total
                                progress.progress = current - 1
                                status.text = "در حال رنگ‌آمیزی فریم " + current +
                                    " از " + total + "؛ پردازش این فریم ممکن است کمی طول بکشد…"
                            }
                        },
                        onProgress = { complete, total ->
                            runOnUiThread {
                                progress.max = total
                                progress.progress = complete
                                status.text = "فریم " + complete + " از " + total + " رنگ‌آمیزی شد."
                            }
                        }
                    )
                }
                outputAnimation = target
                runOnUiThread {
                    preview.show(target, chosenOutputFormat)
                    status.text = "تمام فریم‌ها رنگ‌آمیزی شدند؛ خروجی " +
                        chosenOutputFormat.title + " آماده ذخیره است."
                    progress.progress = progress.max
                    setBusy(false)
                }
            } catch (error: OutOfMemoryError) {
                runOnUiThread {
                    status.text = "حافظه کافی برای پردازش این انیمیشن وجود ندارد. برنامه را ببند و دوباره باز کن؛ اگر تکرار شد، فایل سبک‌تری انتخاب کن."
                    setBusy(false)
                }
            } catch (error: LinkageError) {
                runOnUiThread {
                    status.text = "کتابخانه بومی موتور هوش مصنوعی بارگذاری نشد: " +
                        (error.message ?: error.javaClass.simpleName)
                    setBusy(false)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = error.message ?: "رنگ‌آمیزی انیمیشن ناموفق بود."
                    setBusy(false)
                }
            }
        }
    }

    private fun saveOutputAnimation(destination: Uri) {
        val source = outputAnimation?.takeIf { it.isFile } ?: return
        setBusy(true)
        status.text = "در حال ذخیره انیمیشن رنگی…"
        worker.execute {
            try {
                val output = contentResolver.openOutputStream(destination)
                    ?: throw IllegalStateException("ساخت فایل مقصد ممکن نیست.")
                output.use { sink ->
                    source.inputStream().use { input -> input.copyTo(sink) }
                }
                runOnUiThread {
                    status.text = "انیمیشن رنگی در محل انتخاب‌شده ذخیره شد."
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
        else "دانلود مدل سبک هوش مصنوعی (حدود ۱۶ مگابایت)"
    }

    private fun outputFormatLabel(): String =
        "فرمت خروجی: " + outputFormat.title + " (برای تغییر لمس کن)"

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
        downloadButton.text = if (modelReady) "مدل سبک هوش مصنوعی آماده است"
        else downloadButtonTitle()
        formatButton.isEnabled = !busy
        formatButton.text = outputFormatLabel()
        processButton.isEnabled = !busy && modelReady &&
            selectedAnimation?.isFile == true && selectedInputFormat != null
        saveButton.isEnabled = !busy && outputAnimation?.isFile == true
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
