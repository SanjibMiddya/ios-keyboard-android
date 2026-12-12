package org.iosclone.keyboard.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin

/**
 * 100% GPU hardware-accelerated Google Rambler-style animated glowing border & bottom bar aura.
 * Uses multi-pass layered strokes and alpha-feathered bands (no software layer / BlurMaskFilter)
 * so it renders reliably on Android 14/15/16 & HyperOS translucent IME windows.
 * Visible ONLY while voice dictation is active; View.GONE with zero cost when idle.
 */
class RamblerGlowOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val bandRect = RectF()
    private val shaderMatrix = Matrix()
    private val bottomMatrix = Matrix()
    private var sweepGradient: SweepGradient? = null
    private var bottomGradient: LinearGradient? = null

    private var angle = 0f
    private var targetRms = 0f
    private var smoothRms = 0f
    private var active = false

    private val colors = intArrayOf(
        Color.parseColor("#4285F4"), // Google Blue
        Color.parseColor("#9B72CB"), // Gemini Purple
        Color.parseColor("#D96570"), // Coral Pink
        Color.parseColor("#F4B400"), // Warm Yellow
        Color.parseColor("#34A853"), // Green
        Color.parseColor("#4285F4")  // Wrap to Blue
    )

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2400L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            angle = anim.animatedValue as Float
            smoothRms += (targetRms - smoothRms) * 0.22f
            invalidate()
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    fun setActive(isActive: Boolean) {
        if (active == isActive) {
            if (isActive && !animator.isStarted) animator.start()
            return
        }
        active = isActive
        if (isActive) {
            visibility = VISIBLE
            bringToFront()
            if (!animator.isStarted) animator.start()
            invalidate()
        } else {
            animator.cancel()
            targetRms = 0f
            smoothRms = 0f
            visibility = GONE
        }
    }

    fun setRmsLevel(rmsdB: Float) {
        if (!active) return
        targetRms = ((rmsdB + 2f) / 14f).coerceIn(0f, 1f)
    }

    private fun ensureShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        sweepGradient = SweepGradient(w / 2f, h / 2f, colors, null)
        bottomGradient = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            colors, null, Shader.TileMode.MIRROR
        )
        strokePaint.shader = sweepGradient
        fillPaint.shader = bottomGradient
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        ensureShaders(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        if (!active || width <= 0 || height <= 0) return
        if (sweepGradient == null || bottomGradient == null) {
            ensureShaders(width, height)
        }
        val sweep = sweepGradient ?: return
        val bottom = bottomGradient ?: return

        shaderMatrix.reset()
        shaderMatrix.setRotate(angle, width / 2f, height / 2f)
        sweep.setLocalMatrix(shaderMatrix)

        val shiftX = (angle / 360f) * width * 2f
        bottomMatrix.reset()
        bottomMatrix.setTranslate(shiftX, 0f)
        bottom.setLocalMatrix(bottomMatrix)

        // Smooth ambient breathing + live voice RMS pulse
        val breathe = 0.25f + 0.15f * sin(Math.toRadians((angle * 2f).toDouble())).toFloat()
        val energy = (breathe + smoothRms * 0.75f).coerceIn(0.15f, 1.15f)

        val radius = 22f * density

        // 1. Layered GPU-accelerated glowing border around keyboard
        val glowWidths = floatArrayOf(18f, 12f, 7f, 3.2f)
        val glowAlphas = intArrayOf(34, 62, 110, 235)
        for (i in glowWidths.indices) {
            val sw = glowWidths[i] * density * (0.85f + energy * 0.35f)
            val inset = (sw / 2f).coerceAtLeast(2f * density)
            rect.set(inset, inset, width - inset, height - inset)
            strokePaint.strokeWidth = sw
            strokePaint.alpha = (glowAlphas[i] * (0.75f + energy * 0.3f)).toInt().coerceIn(18, 255)
            canvas.drawRoundRect(rect, radius, radius, strokePaint)
        }

        // 2. Vivid Rambler bottom-bar aura (feathered multi-band glow at bottom edge)
        val baseGlowH = (44f * density) * (0.8f + energy * 0.45f)
        val bandFractions = floatArrayOf(1.0f, 0.72f, 0.48f, 0.28f, 0.14f)
        val bandAlphas = intArrayOf(24, 42, 68, 105, 165)
        for (i in bandFractions.indices) {
            val bh = baseGlowH * bandFractions[i]
            val horizPad = width * (0.01f + i * 0.012f)
            bandRect.set(
                horizPad,
                height - bh,
                width - horizPad,
                height.toFloat()
            )
            fillPaint.alpha = (bandAlphas[i] * (0.8f + energy * 0.35f)).toInt().coerceIn(14, 230)
            canvas.drawRoundRect(bandRect, bh * 0.6f, bh * 0.6f, fillPaint)
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }
}
