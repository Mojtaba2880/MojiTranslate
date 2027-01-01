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
    @Volatile private var superResolutionReady = false
    @Volatile private var upscaleEnabled = false
    @Volatile private var selectedMetadata: AnimationMetadata? = null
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
    private lateinit var modeButton: Button
    private lateinit var diagnosticButton: Button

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

    private val createDiagnostic = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri -> if (uri != null) saveDiagnosticReport(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(245, 247, 251)
        window.navigationBarColor = Color.rgb(245, 247, 251)
        window.decorView.systemUiVisibility =
            window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        modelReady = ModelDownloader.isReady(applicationContext)
        superResolutionReady = SuperResolutionModelDownloader.isReady(applicationContext)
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
            "دو مدل روی گوشی دانلود می‌شوند: Mini Colorizer v3 برای رنگ‌آمیزی (حدود ۱۶ مگابایت) و Real-ESRGAN x2plus برای ارتقای واقعی وضوح (حدود ۶۴ مگابایت). پس از دانلود، هر دو مدل کاملاً آفلاین اجرا می‌شوند."
        ))

        downloadButton = actionButton(
            if (modelReady && superResolutionReady) "هر دو مدل هوش مصنوعی آماده‌اند" else downloadButtonTitle()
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

        modeButton = actionButton(processingModeLabel()) {
            if (!busy) {
                upscaleEnabled = !upscaleEnabled
                modeButton.text = processingModeLabel()
                processButton.text = processButtonLabel()
                updateButtons()
            }
        }
        content.addView(modeButton)

        processButton = actionButton("شروع رنگ‌آمیزی و ارتقای وضوح ۲×") { processAnimation() }
        content.addView(processButton)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = if (modelReady && superResolutionReady) 100 else 0
        }
        content.addView(progress, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
        ).apply {
            topMargin = dp(10)
            bottomMargin = dp(8)
        })

        status = label(
            if (!modelReady) {
                "برای شروع، مدل رنگ‌آمیزی باید دانلود و تأیید شود؛ مدل ارتقای وضوح فقط برای حالت کیفیت بالاتر لازم است."
            } else if (!superResolutionReady) {
                "حالت سریع آماده است؛ برای ارتقای وضوح AI دوبرابر، مدل دوم را نیز دانلود کن."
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

        diagnosticButton = actionButton("ذخیره گزارش عیب‌یابی برای ارسال") {
            if (!busy) createDiagnostic.launch("MojiGifColorizer-diagnostics.txt")
        }
        content.addView(diagnosticButton)

        deleteModelButton = actionButton("حذف هر دو مدل دانلودشده و آزادسازی فضا") {
            deleteModel()
        }
        content.addView(deleteModelButton)

        content.addView(label(
            "رنگ‌ها پیش‌بینی هوش مصنوعی هستند و لزوماً رنگ تاریخی واقعی نیستند. مدل Real-ESRGAN هر فریم را با ضریب ۲× در عرض و ارتفاع ارتقا می‌دهد؛ تعداد فریم‌ها و زمان نمایش آن‌ها حفظ می‌شود. در GIF محدودیت ۲۵۶ رنگ هر فریم وجود دارد؛ خروجی WebP با فشرده‌سازی بااتلاف ساخته می‌شود."
        ))
        content.addView(label(
            "برای جلوگیری از فشار حافظه، حجم فایل ورودی حداکثر ۸۰ مگابایت است و پس از ارتقای ۲×، ابعاد هر فریم خروجی نباید از ۴٬۱۹۴٬۳۰۴ پیکسل بیشتر شود. هنگام پردازش برنامه را باز نگه دار."
        ))
        content.addView(label(
            "حالت سریع فقط مدل رنگ‌آمیزی را اجرا می‌کند و بسیار سبک‌تر است؛ حالت کیفیت بالاتر علاوه بر آن، ارتقای وضوح AI دوبرابر را برای تک‌تک فریم‌ها اجرا می‌کند و زمان بیشتری می‌برد. پردازش فعلاً کاملاً روی گوشی انجام می‌شود."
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
                selectedMetadata = metadata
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
        if (busy || (modelReady && superResolutionReady)) return
        setBusy(true)
        progress.max = 100
        progress.progress = 0
        status.text = "در حال بررسی و دریافت مدل‌های هوش مصنوعی…"
        worker.execute {
            try {
                if (!modelReady) {
                    ModelDownloader.ensureModelFile(applicationContext) { value ->
                        runOnUiThread {
                            progress.progress = value / 5
                            status.text = "دریافت مدل رنگ‌آمیزی: $value٪"
                        }
                    }
                    modelReady = true
                }
                if (!superResolutionReady) {
                    SuperResolutionModelDownloader.ensureModelFile(applicationContext) { value ->
                        runOnUiThread {
                            progress.progress = 20 + value * 80 / 100
                            status.text = "دریافت و بررسی مدل ارتقای وضوح Real-ESRGAN: $value٪"
                        }
                    }
                    superResolutionReady = true
                } else {
                    // Re-check the pinned model hash; keep processing disabled if verification fails.
                    superResolutionReady = false
                    SuperResolutionModelDownloader.ensureModelFile(applicationContext) { }
                    superResolutionReady = true
                }
                runOnUiThread {
                    status.text = "هر دو مدل دانلود و اعتبارسنجی شدند؛ پردازش بعدی کاملاً آفلاین است."
                    progress.progress = 100
                    setBusy(false)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = error.message ?: "دریافت یا اعتبارسنجی مدل‌های هوش مصنوعی ناموفق بود."
                    setBusy(false)
                }
            }
        }
    }

    private fun processAnimation() {
        val source = selectedAnimation ?: return
        if (busy || !modelReady || (upscaleEnabled && !superResolutionReady)) return
        val chosenOutputFormat = outputFormat
        val chosenUpscale = upscaleEnabled
        val metadata = selectedMetadata ?: AnimationFrameReaders.inspect(source)
        DiagnosticLog.start(
            cacheDir,
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown",
            metadata,
            if (chosenUpscale) "COLORIZE_PLUS_AI_2X" else "FAST_COLORIZE_ONLY"
        )
        setBusy(true)
        outputAnimation?.delete()
        outputAnimation = null
        progress.max = 100
        progress.progress = 0
        status.text = "در حال راه‌اندازی موتور هوش مصنوعی و بارگذاری مدل…"
        DiagnosticLog.event(cacheDir, "PROCESS_INIT output=" + chosenOutputFormat.title +
            " upscale2x=" + chosenUpscale)

        worker.execute {
            try {
                val target = File(cacheDir, "moji-colorized." + chosenOutputFormat.extension)
                target.delete()
                DdColorizer(ModelDownloader.modelFile(applicationContext)) { message ->
                    DiagnosticLog.event(cacheDir, "COLORIZER " + message)
                    runOnUiThread { status.text = message }
                }.use { colorizer ->
                    val upscaler = if (chosenUpscale) {
                        RealEsrganUpscaler(SuperResolutionModelDownloader.modelFile(applicationContext))
                    } else null
                    try {
                        runOnUiThread {
                            status.text = if (chosenUpscale) {
                                "مدل‌ها آماده‌اند؛ پردازش با ارتقای وضوح ۲× آغاز شد…"
                            } else {
                                "حالت سریع فعال است؛ رنگ‌آمیزی بدون ارتقای وضوح ۲× آغاز شد…"
                            }
                        }
                        var frameStartedAt = 0L
                        AnimatedImageProcessor.process(
                            source,
                            target,
                            chosenOutputFormat,
                            colorizer,
                            upscaler,
                            onStage = { message ->
                                DiagnosticLog.event(cacheDir, "STAGE " + message)
                                runOnUiThread { status.text = message }
                            },
                            onFrameStarted = { current, total ->
                                frameStartedAt = System.nanoTime()
                                DiagnosticLog.event(cacheDir, "FRAME_START " + current + "/" + total)
                                runOnUiThread {
                                    progress.max = total
                                    progress.progress = current - 1
                                    status.text = "در حال رنگ‌آمیزی فریم " + current + " از " + total +
                                        if (chosenUpscale) " و ارتقای وضوح ۲×…" else "…"
                                }
                            },
                            onProgress = { complete, total ->
                                val frameMs = (System.nanoTime() - frameStartedAt) / 1_000_000L
                                DiagnosticLog.event(cacheDir, "FRAME_DONE " + complete + "/" + total +
                                    " elapsedMs=" + frameMs)
                                runOnUiThread {
                                    progress.max = total
                                    progress.progress = complete
                                    status.text = "فریم " + complete + " از " + total +
                                        if (chosenUpscale) " رنگی و با وضوح ۲× ذخیره شد." else " رنگ‌آمیزی و ذخیره شد."
                                }
                            }
                        )
                    } finally {
                        upscaler?.close()
                    }
                }
                DiagnosticLog.event(cacheDir, "PROCESS_SUCCESS outputBytes=" + target.length())
                outputAnimation = target
                runOnUiThread {
                    preview.show(target, chosenOutputFormat)
                    status.text = if (chosenUpscale) {
                        "تمام فریم‌ها رنگ‌آمیزی و با هوش مصنوعی ۲× ارتقای وضوح شدند؛ خروجی " +
                            chosenOutputFormat.title + " آماده ذخیره است."
                    } else {
                        "رنگ‌آمیزی تمام فریم‌ها کامل شد؛ خروجی " + chosenOutputFormat.title +
                            " با وضوح اصلی آماده ذخیره است."
                    }
                    progress.progress = progress.max
                    setBusy(false)
                }
            } catch (error: OutOfMemoryError) {
                DiagnosticLog.failure(cacheDir, error)
                runOnUiThread {
                    status.text = "حافظه کافی برای پردازش این انیمیشن وجود ندارد. برنامه را ببند و دوباره باز کن؛ اگر تکرار شد، فایل سبک‌تری انتخاب کن."
                    setBusy(false)
                }
            } catch (error: LinkageError) {
                DiagnosticLog.failure(cacheDir, error)
                runOnUiThread {
                    status.text = "کتابخانه بومی موتور هوش مصنوعی بارگذاری نشد: " +
                        (error.message ?: error.javaClass.simpleName)
                    setBusy(false)
                }
            } catch (error: Exception) {
                DiagnosticLog.failure(cacheDir, error)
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

    private fun saveDiagnosticReport(destination: Uri) {
        val report = DiagnosticLog.reportFile(cacheDir)
        if (!report.isFile) {
            status.text = "هنوز گزارشی ثبت نشده است؛ ابتدا یک پردازش انجام بده."
            return
        }
        setBusy(true)
        worker.execute {
            try {
                contentResolver.openOutputStream(destination)?.use { sink ->
                    report.inputStream().use { input -> input.copyTo(sink) }
                } ?: throw IllegalStateException("ساخت فایل گزارش ممکن نیست.")
                runOnUiThread {
                    status.text = "گزارش عیب‌یابی ذخیره شد؛ می‌توانی همان فایل متنی را برای بررسی ارسال کنی."
                    setBusy(false)
                }
            } catch (error: Exception) {
                DiagnosticLog.failure(cacheDir, error)
                runOnUiThread {
                    status.text = error.message ?: "ذخیره گزارش ناموفق بود."
                    setBusy(false)
                }
            }
        }
    }

    private fun deleteModel() {
        if (busy) return
        val colorModelDeleted = ModelDownloader.deleteModel(applicationContext)
        val srModelDeleted = SuperResolutionModelDownloader.deleteModel(applicationContext)
        modelReady = false
        superResolutionReady = false
        status.text = if (colorModelDeleted && srModelDeleted) {
            "هر دو مدل حذف شدند و فضای ذخیره‌سازی آزاد شد."
        } else {
            "حذف یکی از مدل‌ها ناموفق بود."
        }
        updateButtons()
    }

    private fun downloadButtonTitle(): String = when {
        modelReady && !superResolutionReady ->
            "دانلود مدل ارتقای وضوح Real-ESRGAN (حدود ۶۴ مگابایت)"
        !modelReady && superResolutionReady ->
            "دانلود مدل رنگ‌آمیزی Mini Colorizer (حدود ۱۶ مگابایت)"
        else -> "دانلود دو مدل هوش مصنوعی (حدود ۸۰ مگابایت)"
    }

    private fun outputFormatLabel(): String =
        "فرمت خروجی: " + outputFormat.title + " (برای تغییر لمس کن)"

    private fun processingModeLabel(): String =
        if (upscaleEnabled) "حالت فعلی: کیفیت بالاتر (رنگ‌آمیزی + ارتقای AI دوبرابر)؛ لمس برای سرعت بیشتر"
        else "حالت فعلی: سریع‌تر (فقط رنگ‌آمیزی)؛ لمس برای ارتقای AI دوبرابر"

    private fun processButtonLabel(): String =
        if (upscaleEnabled) "شروع رنگ‌آمیزی + ارتقای وضوح AI دوبرابر"
        else "شروع رنگ‌آمیزی سریع"

    private fun setBusy(value: Boolean) {
        busy = value
        if (value) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateButtons()
    }

    private fun updateButtons() {
        if (!::chooseButton.isInitialized) return
        chooseButton.isEnabled = !busy
        downloadButton.isEnabled = !busy && !(modelReady && superResolutionReady)
        downloadButton.text = if (modelReady && superResolutionReady) "هر دو مدل هوش مصنوعی آماده‌اند"
        else downloadButtonTitle()
        formatButton.isEnabled = !busy
        formatButton.text = outputFormatLabel()
        modeButton.text = processingModeLabel()
        processButton.text = processButtonLabel()
        processButton.isEnabled = !busy && modelReady && (!upscaleEnabled || superResolutionReady) &&
            selectedAnimation?.isFile == true && selectedInputFormat != null
        modeButton.isEnabled = !busy
        diagnosticButton.isEnabled = !busy
        saveButton.isEnabled = !busy && outputAnimation?.isFile == true
        deleteModelButton.isEnabled = !busy && (modelReady || superResolutionReady)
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
