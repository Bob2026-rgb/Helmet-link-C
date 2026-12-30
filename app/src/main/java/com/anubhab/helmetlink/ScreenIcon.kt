package com.anubhab.helmetlink

import android.content.Context
import android.graphics.*
import android.view.View

// Blank phone = screen stays on. Phone with a clock = normal timeout.
class ScreenIcon(context: Context, color: Int) : View(context) {
    var alwaysOn = false
        set(value) {
            field = value
            invalidate()
        }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.strokeWidth = w * 0.06f
        canvas.drawRoundRect(w * 0.22f, h * 0.06f, w * 0.78f, h * 0.94f, w * 0.12f, w * 0.12f, paint)
        if (alwaysOn) return
        canvas.drawCircle(w / 2, h / 2, w * 0.17f, paint)
        canvas.drawLine(w / 2, h / 2, w / 2, h * 0.40f, paint)
        canvas.drawLine(w / 2, h / 2, w * 0.58f, h / 2, paint)
    }
}
