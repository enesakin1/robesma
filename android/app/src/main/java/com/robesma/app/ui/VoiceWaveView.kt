package com.robesma.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.sin

/**
 * Hand-drawn voice waveform: a row of rounded bars whose heights follow the
 * microphone level while listening and a gentle sine ripple while idle.
 *
 * This replaces the previous Lottie animation, whose playback could not be
 * driven by RMS levels in a predictable way. The view animates itself while
 * attached; callers only set the [Mode] and the current level.
 */
class VoiceWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class Mode { IDLE, LISTENING, PROCESSING }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = resolvePrimaryColor(context)
        alpha = IDLE_ALPHA
    }

    private var mode = Mode.IDLE
    private var targetLevel = 0f
    private var level = 0f
    private var barCount = 0

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val smoothing = when (mode) {
                Mode.LISTENING -> 0.35f
                Mode.PROCESSING -> 0.15f
                Mode.IDLE -> 0.08f
            }
            level += (targetLevel - level) * smoothing
            if (mode == Mode.IDLE) targetLevel = 0f
            paint.alpha = when (mode) {
                Mode.IDLE -> IDLE_ALPHA
                Mode.LISTENING -> 255
                Mode.PROCESSING -> 210
            }
            invalidate()
        }
    }

    fun setMode(newMode: Mode) {
        mode = newMode
        if (newMode == Mode.IDLE) targetLevel = 0f
        invalidate()
    }

    /** Current microphone level (already smoothed by the caller). */
    fun setLevel(newLevel: Float) {
        targetLevel = newLevel.coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isRunning) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val barPx = BARS_BAR_DP * resources.displayMetrics.density
        val gapPx = BARS_GAP_DP * resources.displayMetrics.density
        val step = barPx + gapPx
        barCount = if (step > 0f) {
            ((w - step) / step).toInt().coerceIn(9, 31)
        } else {
            0
        }
        if (barCount % 2 == 0 && barCount > 0) barCount -= 1
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (barCount <= 0 || width == 0 || height == 0) return

        val density = resources.displayMetrics.density
        val barW = BARS_BAR_DP * density
        val gap = BARS_GAP_DP * density
        val step = barW + gap
        val totalWidth = barCount * barW + (barCount - 1) * gap
        var x = (width - totalWidth) / 2f
        val centerY = height / 2f
        val maxBarH = height * 0.92f
        val minBarH = 6f * density
        val centerIndex = barCount / 2
        val now = SystemClock.uptimeMillis()
        val speed = when (mode) {
            Mode.IDLE -> 0.0022f
            Mode.LISTENING -> 0.005f
            Mode.PROCESSING -> 0.0028f
        }

        for (index in 0 until barCount) {
            val distance = abs(index - centerIndex).toFloat() / maxOf(1, centerIndex)
            val envelope = 1f - 0.45f * distance
            val wave = (0.5 + 0.5 * sin(now * speed.toDouble() + index * 0.6)).toFloat()
            val fraction = barFraction(level, wave, envelope)
            val barH = (maxBarH * fraction).coerceAtLeast(minBarH)
            val top = centerY - barH / 2f
            val radius = barW / 2f
            canvas.drawRoundRect(x, top, x + barW, top + barH, radius, radius, paint)
            x += step
        }
    }

    companion object {
        private const val IDLE_ALPHA = 140
        private const val BARS_BAR_DP = 7f
        private const val BARS_GAP_DP = 5f

        /**
         * Pure height fraction for one bar: a small idle ripple at level 0,
         * growing with the microphone level and the travelling wave.
         */
        fun barFraction(level: Float, wave: Float, envelope: Float): Float {
            val l = level.coerceIn(0f, 1f)
            val w = wave.coerceIn(0f, 1f)
            val e = envelope.coerceIn(0f, 1f)
            return ((0.30f + 0.70f * l) * (0.55f + 0.45f * w) * e).coerceIn(0f, 1f)
        }

        private fun resolvePrimaryColor(context: Context): Int {
            val typed = TypedValue()
            val resolved = context.theme.resolveAttribute(
                com.google.android.material.R.attr.colorPrimary,
                typed,
                true,
            )
            return if (resolved) typed.data else 0xFF0F4C63.toInt()
        }
    }
}
