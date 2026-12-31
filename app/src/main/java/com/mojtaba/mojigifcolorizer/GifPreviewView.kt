package com.mojtaba.mojigifcolorizer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.os.SystemClock
import android.view.View
import java.io.File

internal class GifPreviewView(context: Context) : View(context) {
    private var movie: Movie? = null
    private var startedAt = 0L

    init {
        setBackgroundColor(Color.rgb(27, 31, 42))
    }

    fun show(file: File?) {
        movie = file?.takeIf { it.isFile }?.let { Movie.decodeFile(it.absolutePath) }
        startedAt = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val current = movie ?: return
        val movieWidth = current.width().coerceAtLeast(1)
        val movieHeight = current.height().coerceAtLeast(1)
        val duration = current.duration().coerceAtLeast(1)
        current.setTime(((SystemClock.uptimeMillis() - startedAt) % duration).toInt())

        val scale = minOf(width.toFloat() / movieWidth, height.toFloat() / movieHeight)
        val left = (width - movieWidth * scale) / 2f
        val top = (height - movieHeight * scale) / 2f
        val save = canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        current.draw(canvas, 0f, 0f)
        canvas.restoreToCount(save)
        postInvalidateDelayed(35L)
    }
}
