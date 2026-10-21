package com.robesma.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.robesma.app.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A small, dependency-free voice visualiser.
 *
 * The view draws a softly glowing waveform whose height follows the microphone
 * RMS level reported by [android.speech.SpeechRecognizer]. It is deliberately
 * decorative: the real tap target and accessible label stay on the "Konuş"
 * button below it.
 */
class VoiceWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class State { IDLE, LISTENING, PROCESSING }

    private val density = resources.displayMetrics.density
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val primaryColor = ContextCompat.getColor(context, R.color.md_primary)
    private val secondaryColor = ContextCompat.getColor(context, R.color.md_secondary)
    private val tertiaryColor = ContextCompat.getColor(context, R.color.md_tertiary)

    private var barGradient: LinearGradient? = null
    private var glowGradient: RadialGradient? = null

    private var state = State.IDLE
    private var phase = 0f
    private var level = 0f
    private var targetLevel = 0f
    private var lastLevelAt = 0L
    private var animator: ValueAnimator? = null

    init {
        barPaint.style = Paint.Style.FILL
        glowPaint.style = Paint.Style.FILL
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setState(newState: State) {
        if (state == newState) return
        state = newState
        targetLevel = when (newState) {
            State.IDLE -> 0.12f
            State.LISTENING -> 0f
            State.PROCESSING -> 0.30f
        }
        if (isAttachedToWindow && windowVisibility == VISIBLE) restartAnimator()
    }

    /** [rmsDb] is the value from [android.speech.RecognitionListener.onRmsChanged]. */
    fun setAmplitude(rmsDb: Float) {
        if (state != State.LISTENING) return
        targetLevel = normalizedAmplitude(rmsDb)
        lastLevelAt = SystemClock.uptimeMillis()
    }

    companion object {
        /** Maps the recogniser's RMS dB range (-2..10) to a 0..1 level. */
        fun normalizedAmplitude(rmsDb: Float): Float =
            ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animator == null && windowVisibility == VISIBLE) restartAnimator()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            if (animator == null) restartAnimator()
        } else {
            animator?.cancel()
            animator = null
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val cx = w / 2f
        val cy = h / 2f
        barGradient = LinearGradient(
            0f,
            0f,
            w.toFloat(),
            0f,
            intArrayOf(
                ColorUtils.setAlphaComponent(primaryColor, 185),
                ColorUtils.setAlphaComponent(secondaryColor, 255),
                ColorUtils.setAlphaComponent(tertiaryColor, 185),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        glowGradient = RadialGradient(
            cx,
            cy,
            h * 0.72f,
            intArrayOf(
                ColorUtils.setAlphaComponent(primaryColor, 62),
                ColorUtils.setAlphaComponent(secondaryColor, 22),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val cx = width / 2f
        val cy = height / 2f

        glowPaint.shader = glowGradient
        canvas.drawCircle(cx, cy, height * 0.55f, glowPaint)

        val barCount = 31
        val usableWidth = width * 0.88f
        val step = usableWidth / (barCount - 1).toFloat()
        val barWidth = (step * 0.34f).coerceAtLeast(2.2f * density)
        val maxHeight = height * 0.42f
        val animatedPhase = if (state == State.LISTENING) phase * 1.65f else phase

        barPaint.shader = barGradient
        for (i in 0 until barCount) {
            val x = cx - usableWidth / 2f + i * step
            val distance = abs(i - (barCount - 1) / 2f) / ((barCount - 1) / 2f)
            val envelope = (1f - distance).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
            val wave = sin(animatedPhase * 2.1f + i * 0.52f) * 0.5f + 0.5f
            val breathing = 0.08f + 0.025f * (sin(phase * 1.4f + i * 0.18f) * 0.5f + 0.5f)
            val heightFactor = breathing + level * (0.22f + 0.62f * wave)
            val barHeight = (maxHeight * envelope * heightFactor).coerceAtLeast(2.5f * density)
            val top = cy - barHeight / 2f
            barPaint.alpha = (115 + 140 * envelope).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(
                x - barWidth / 2f,
                top,
                x + barWidth / 2f,
                top + barHeight,
                barWidth / 2f,
                barWidth / 2f,
                barPaint,
            )
        }

        if (state == State.PROCESSING) {
            arcPaint.color = ColorUtils.setAlphaComponent(primaryColor, 205)
            val radius = height * 0.37f
            val startAngle = (phase * 180f / PI.toFloat()) - 90f
            canvas.drawArc(
                cx - radius,
                cy - radius,
                cx + radius,
                cy + radius,
                startAngle,
                78f,
                false,
                arcPaint,
            )
        }
    }

    private fun restartAnimator() {
        animator?.cancel()
        val duration = if (state == State.LISTENING) 880L else 2_200L
        animator = ValueAnimator.ofFloat(0f, (2f * PI).toFloat()).apply {
            this.duration = duration
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { animation ->
                phase = animation.animatedValue as Float
                when (state) {
                    State.IDLE ->
                        targetLevel = 0.10f + 0.04f * (sin(phase * 1.4f) * 0.5f + 0.5f)

                    State.PROCESSING -> targetLevel = 0.28f + 0.05f * cos(phase * 2f)

                    State.LISTENING -> {
                        // If the recogniser stops sending RMS updates (for
                        // example during a pause), let the bars settle down.
                        if (SystemClock.uptimeMillis() - lastLevelAt > 420) {
                            targetLevel *= 0.90f
                        }
                    }
                }
                level += (targetLevel - level) * 0.16f
                invalidate()
            }
            start()
        }
    }
}
