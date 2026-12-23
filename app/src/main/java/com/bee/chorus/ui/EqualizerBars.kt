package com.bee.chorus.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin

/**
 * Three accent bars that pulse while the row's track is actually playing and freeze
 * mid-pulse the moment it pauses — the "this one is live" cue that replaces the row's
 * artwork (the mini player keeps the art visible, so nothing is lost). Drawn in code:
 * no asset, no dependency (thin-stack invariant).
 */
class EqualizerBars @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Current bar heights as a fraction of the view height; frozen in place on pause. */
    private val bars = FloatArray(BAR_COUNT) { 0.35f + 0.25f * it }

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            for (i in 0 until BAR_COUNT) {
                // Staggered sines over one loop; phase 0..1 spans one full cycle.
                val t = it.animatedValue as Float
                bars[i] =
                    (0.5f + 0.42f * sin(2f * Math.PI.toFloat() * (t + i / BAR_COUNT.toFloat())))
                        .coerceIn(0.18f, 1f)
            }
            invalidate()
        }
    }

    /** True while the shared player is rolling; false pauses (freezes) the bars. */
    var active: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            // cancel() keeps the last frame, so pausing freezes mid-motion.
            if (value && isAttachedToWindow) animator.start() else animator.cancel()
        }

    fun setColor(color: Int) {
        paint.color = color
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (active) animator.start()
    }

    override fun onDetachedFromWindow() {
        // Rows recycle: never let an animator run on a detached view.
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val slot = width / BAR_COUNT.toFloat()
        val barWidth = slot * 0.45f
        for (i in 0 until BAR_COUNT) {
            val cx = slot * (i + 0.5f)
            val h = height * bars[i]
            canvas.drawRect(cx - barWidth / 2f, (height - h) / 2f, cx + barWidth / 2f, (height + h) / 2f, paint)
        }
    }

    private companion object {
        const val BAR_COUNT = 3
    }
}
