package com.anubhab.helmetlink

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.DecelerateInterpolator

class BatteryIcon(context: Context, private val outline: Int, private val fill: Int) : View(context) {
    private val red = Color.parseColor("#E5484D")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var animatedLevel = 0f
    private val animator = ValueAnimator().apply {
        duration = 350
        interpolator = DecelerateInterpolator()
        addUpdateListener {
            animatedLevel = it.animatedValue as Float
            postInvalidateOnAnimation()
        }
    }

    var level = -1
        set(value) {
            if (field == value) return
            field = value
            animator.cancel()
            animator.setFloatValues(animatedLevel, value.coerceIn(0, 100).toFloat())
            animator.start()
        }
    var vertical = false
        set(value) {
            field = value
            invalidate()
        }

    override fun onDetachedFromWindow() {
        animator.cancel()
        animatedLevel = level.coerceIn(0, 100).toFloat()
        super.onDetachedFromWindow()
    }

    // Red at 18% and below, normal from 22%, mixed in between.
    private fun fillColor(): Int {
        val t = ((animatedLevel - 18f) / 4f).coerceIn(0f, 1f)
        fun mix(a: Int, b: Int) = (a + (b - a) * t).toInt()
        return Color.rgb(mix(Color.red(red), Color.red(fill)),
            mix(Color.green(red), Color.green(fill)), mix(Color.blue(red), Color.blue(fill)))
    }

    private fun rounded(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float) {
        box.set(l, t, r, b)
        c.drawRoundRect(box, radius, radius, paint)
    }

    override fun onDraw(canvas: Canvas) {
        var w = width.toFloat()
        var h = height.toFloat()
        canvas.save()
        if (vertical) {   // same drawing turned upright: cap on top, fills upward
            canvas.translate(0f, h)
            canvas.rotate(-90f)
            w = h.also { h = w }
        }
        val line = h * 0.08f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = line
        paint.color = outline
        rounded(canvas, line, line, w * 0.9f, h - line, h * 0.25f)
        paint.style = Paint.Style.FILL
        rounded(canvas, w * 0.93f, h * 0.32f, w, h * 0.68f, line)
        if (animatedLevel > 0f) {
            paint.color = fillColor()
            val left = line * 2.5f
            val right = left + (w * 0.9f - line * 1.5f - left) * animatedLevel / 100f
            rounded(canvas, left, line * 2.5f, right, h - line * 2.5f, h * 0.14f)
        }
        canvas.restore()
    }
}
