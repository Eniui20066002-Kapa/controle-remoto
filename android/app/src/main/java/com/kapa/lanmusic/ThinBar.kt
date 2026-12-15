package com.kapa.lanmusic

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Barra fina e quadrada de carregamento.
 * progress < 0: trecho laranja que desliza (sem saber quanto falta).
 * progress 0..1: preenchimento real.
 */
class ThinBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val track = Paint().apply { color = 0xFF444444.toInt() }
    private val fill = Paint().apply { color = 0xFFFF9900.toInt() }
    private var phase = 0f

    /** -1 = indeterminada. */
    var progress: Float = -1f
        set(value) {
            val v = if (value < 0f) -1f else minOf(value, 1f)
            if (field != v) {
                field = v
                sync()
                invalidate()
            }
        }

    /** Cor do preenchimento. */
    fun setBarColor(color: Int) {
        fill.color = color
        invalidate()
    }

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1100
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    private fun sync() {
        if (isShown && progress < 0f) {
            if (!anim.isStarted) anim.start()
        } else {
            anim.cancel()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sync()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        sync()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, track)
        if (progress >= 0f) {
            canvas.drawRect(0f, 0f, w * progress, h, fill)
        } else {
            val seg = w * 0.3f
            val x = -seg + (w + seg) * phase
            canvas.drawRect(maxOf(0f, x), 0f, minOf(w, x + seg), h, fill)
        }
    }
}
