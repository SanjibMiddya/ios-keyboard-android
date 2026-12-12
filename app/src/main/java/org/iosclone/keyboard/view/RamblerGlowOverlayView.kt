package org.iosclone.keyboard.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Google Rambler-style animated multi-color glowing border & bottom bar aura.
 * Visible only while voice dictation is active; zero cost and View.GONE when idle.
 */
class RamblerGlowOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val bottomGlowRect = RectF()
    private val shaderMatrix = Matrix()
    private var sweepGradient: SweepGradient? = null

    private var angle = 0f
    private var targetRms = 0f
    private var smoothRms = 0f
    private var active = false

    private val colors = intArrayOf(
        Color.parseColor("#4285F4"), // Google Blue
        Color.parseColor("#9B72CB"), // Gemini Purple
        Color.parseColor("#D96570"), // Coral / Pink
        Color.parseColor("#F4B400"), // Warm Yellow
        Color.parseColor("#34A853"), // Green
        Color.parseColor("#4285F4")  // Wrap back to Blue
    )

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
    }

    private val outerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 10f * density
        alpha = 140
        maskFilter = BlurMaskFilter(12f * density, BlurMaskFilter.Blur.NORMAL)
    }

    private val bottomBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        alpha = 115
        maskFilter = BlurMaskFilter(18f * density, BlurMaskFilter.Blur.NORMAL)
    }

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2800L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            angle = anim.animatedValue as Float
            smoothRms += (targetRms - smoothRms) * 0.2f
            invalidate()
        }
    }

    init {
        isClickable = false
        isFocusable = false
        visibility = GONE
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        if (isActive) {
            visibility = VISIBLE
            if (!animator.isStarted) animator.start()
        } else {
            animator.cancel()
            targetRms = 0f
            smoothRms = 0f
            visibility = GONE
        }
    }

    fun setRmsLevel(rmsdB: Float) {
        if (!active) return
        // Normalize typical SpeechRecognizer rmsdB (-2..12) to 0..1
        targetRms = ((rmsdB + 2f) / 14f).coerceIn(0f, 1f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            sweepGradient = SweepGradient(w / 2f, h / 2f, colors, null)
            borderPaint.shader = sweepGradient
            outerGlowPaint.shader = sweepGradient
            bottomBarPaint.shader = sweepGradient
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!active || width <= 0 || height <= 0) return
        val gradient = sweepGradient ?: return

        shaderMatrix.reset()
        shaderMatrix.setRotate(angle, width / 2f, height / 2f)
        gradient.setLocalMatrix(shaderMatrix)

        val pulse = 1f + smoothRms * 0.85f
        val pad = 3f * density
        val radius = 20f * density
        rect.set(pad, pad, width - pad, height - pad)

        outerGlowPaint.strokeWidth = (9f * density) * pulse
        outerGlowPaint.alpha = (110 + (smoothRms * 95).toInt()).coerceIn(90, 220)
        canvas.drawRoundRect(rect, radius, radius, outerGlowPaint)

        borderPaint.strokeWidth = (2.8f * density) * (0.9f + smoothRms * 0.4f)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        // Soft bottom-bar Rambler aura
        val barHeight = (14f * density) * pulse
        bottomGlowRect.set(
            width * 0.08f,
            height - barHeight - (4f * density),
            width * 0.92f,
            height - (2f * density)
        )
        bottomBarPaint.alpha = (90 + (smoothRms * 110).toInt()).coerceIn(80, 210)
        canvas.drawRoundRect(bottomGlowRect, barHeight, barHeight, bottomBarPaint)
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }
}
