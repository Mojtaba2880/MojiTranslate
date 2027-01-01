package com.mojtaba.mojigifcolorizer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.github.penfeizhou.animation.webp.WebPDrawable
import java.io.File

internal class GifPreviewView(context: Context) : View(context), Drawable.Callback {
    private val uiHandler = Handler(Looper.getMainLooper())
    private var movie: Movie? = null
    private var webpDrawable: WebPDrawable? = null
    private var startedAt = 0L
    private var webpLeft = 0f
    private var webpTop = 0f

    init { setBackgroundColor(Color.rgb(27, 31, 42)) }

    fun show(file: File?, format: AnimationFormat) {
        webpDrawable?.stop()
        webpDrawable?.callback = null
        webpDrawable = null
        movie = null
        if (file != null && file.isFile) {
            when (format) {
                AnimationFormat.GIF -> {
                    movie = Movie.decodeFile(file.absolutePath)
                    startedAt = SystemClock.uptimeMillis()
                }
                AnimationFormat.WEBP -> {
                    val drawable = WebPDrawable.fromFile(file.absolutePath)
                    drawable.callback = this
                    webpDrawable = drawable
                    updateWebPBounds()
                    drawable.start()
                }
            }
        }
        invalidate()
    }

    private fun updateWebPBounds() {
        val drawable = webpDrawable ?: return
        val intrinsicWidth = drawable.intrinsicWidth.coerceAtLeast(1)
        val intrinsicHeight = drawable.intrinsicHeight.coerceAtLeast(1)
        val viewWidth = width.coerceAtLeast(1)
        val viewHeight = height.coerceAtLeast(1)
        val scale = minOf(
            viewWidth.toFloat() / intrinsicWidth,
            viewHeight.toFloat() / intrinsicHeight
        )
        val targetWidth = (intrinsicWidth * scale).toInt().coerceAtLeast(1)
        val targetHeight = (intrinsicHeight * scale).toInt().coerceAtLeast(1)
        webpLeft = (viewWidth - targetWidth) / 2f
        webpTop = (viewHeight - targetHeight) / 2f
        drawable.setBounds(0, 0, targetWidth, targetHeight)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (webpDrawable != null) updateWebPBounds()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val currentMovie = movie
        if (currentMovie != null) {
            val movieWidth = currentMovie.width().coerceAtLeast(1)
            val movieHeight = currentMovie.height().coerceAtLeast(1)
            val duration = currentMovie.duration().coerceAtLeast(1)
            currentMovie.setTime(((SystemClock.uptimeMillis() - startedAt) % duration).toInt())
            val scale = minOf(width.toFloat() / movieWidth, height.toFloat() / movieHeight)
            val left = (width - movieWidth * scale) / 2f
            val top = (height - movieHeight * scale) / 2f
            val save = canvas.save()
            canvas.translate(left, top)
            canvas.scale(scale, scale)
            currentMovie.draw(canvas, 0f, 0f)
            canvas.restoreToCount(save)
            postInvalidateDelayed(35L)
            return
        }

        val drawable = webpDrawable ?: return
        val save = canvas.save()
        canvas.translate(webpLeft, webpTop)
        drawable.draw(canvas)
        canvas.restoreToCount(save)
    }

    override fun invalidateDrawable(who: Drawable) {
        if (who === webpDrawable) invalidate() else super.invalidateDrawable(who)
    }

    override fun scheduleDrawable(who: Drawable, what: Runnable, whenMillis: Long) {
        if (who === webpDrawable) uiHandler.postAtTime(what, who, whenMillis)
    }

    override fun unscheduleDrawable(who: Drawable, what: Runnable) {
        if (who === webpDrawable) uiHandler.removeCallbacks(what, who)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        webpDrawable?.start()
    }

    override fun onDetachedFromWindow() {
        webpDrawable?.stop()
        super.onDetachedFromWindow()
    }
}
