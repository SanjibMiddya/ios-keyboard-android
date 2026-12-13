package org.iosclone.keyboard.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Authentic Google Rambler-style bottom-bar aurora effect with lively voice reactivity:
 *  - Opening (0..620ms): 4-color Google aurora blooms outward from bottom center.
 *  - Listening: Icy-blue / periwinkle / lavender mist that visibly surges upward, ripples faster,
 *    and flashes soft Google chroma highlights in sync with live microphone RMS + speech cadence.
 *  - Closing (0..400ms): Soft chromatic shimmer that contracts and fades out smoothly to GONE.
 */
class RamblerGlowOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private enum class Phase { IDLE, OPENING, LISTENING, CLOSING }

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private var phase = Phase.IDLE
    private var phaseStartMs = 0L
    private var lastFrameMs = 0L
    private var wavePhase = 0f
    private var targetRms = 0f
    private var smoothRms = 0f

    private val googleColors = intArrayOf(
        Color.parseColor("#4285F4"), // Blue
        Color.parseColor("#EA4335"), // Red / Coral
        Color.parseColor("#FBBC04"), // Yellow
        Color.parseColor("#34A853")  // Green
    )

    private val listenColors = intArrayOf(
        Color.parseColor("#6EA8FE"), // Icy Google Blue
        Color.parseColor("#9DA8FF"), // Periwinkle
        Color.parseColor("#C2A6FF"), // Soft Lavender
        Color.parseColor("#7CE0FF")  // Aqua Cyan
    )

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    fun setActive(isActive: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (isActive) {
            if (phase == Phase.OPENING || phase == Phase.LISTENING) return
            phase = Phase.OPENING
            phaseStartMs = now
            lastFrameMs = now
            targetRms = 0.35f
            smoothRms = 0.15f
            visibility = VISIBLE
            bringToFront()
            postInvalidateOnAnimation()
        } else {
            if (phase == Phase.IDLE || phase == Phase.CLOSING) return
            phase = Phase.CLOSING
            phaseStartMs = now
            lastFrameMs = now
            postInvalidateOnAnimation()
        }
    }

    /** Live microphone volume in dB (SpeechRecognizer typically emits -2f..9f). */
    fun setRmsLevel(rmsdB: Float) {
        if (phase != Phase.OPENING && phase != Phase.LISTENING) return
        val linear = ((rmsdB + 1.0f) / 7.5f).coerceIn(0f, 1f)
        val boosted = sqrt(linear)
        targetRms = if (boosted > targetRms) boosted else targetRms * 0.72f + boosted * 0.28f
        postInvalidateOnAnimation()
    }

    /** Called when partial/final speech arrives so the aurora visibly pulses even if RMS is throttled. */
    fun pulseSpeech() {
        if (phase != Phase.OPENING && phase != Phase.LISTENING) return
        targetRms = maxOf(targetRms, 0.72f)
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        if (phase == Phase.IDLE || width <= 0 || height <= 0) return
        val now = SystemClock.uptimeMillis()
        val dtSec = ((now - lastFrameMs).coerceIn(1L, 64L)) / 1000f
        lastFrameMs = now

        // Fast attack on voice spikes, smooth organic release on silence
        val attackRate = if (targetRms > smoothRms) 22f else 6.5f
        val step = (dtSec * attackRate).coerceIn(0.05f, 0.75f)
        smoothRms += (targetRms - smoothRms) * step
        targetRms *= (1f - (dtSec * 1.9f).coerceIn(0.01f, 0.18f))

        // Wave motion speeds up dynamically when speaking
        wavePhase += dtSec * (1.8f + smoothRms * 5.2f)

        val elapsed = (now - phaseStartMs).coerceAtLeast(0L).toFloat()
        when (phase) {
            Phase.OPENING -> {
                if (elapsed >= OPEN_DURATION_MS) {
                    phase = Phase.LISTENING
                    phaseStartMs = now
                }
            }
            Phase.CLOSING -> {
                if (elapsed >= CLOSE_DURATION_MS) {
                    phase = Phase.IDLE
                    visibility = GONE
                    return
                }
            }
            else -> {}
        }

        val w = width.toFloat()
        val h = height.toFloat()

        val masterAlpha: Float
        val spread: Float
        val chromaMix: Float

        when (phase) {
            Phase.OPENING -> {
                val p = (elapsed / OPEN_DURATION_MS).coerceIn(0f, 1f)
                val eased = easeOutCubic(p)
                masterAlpha = eased
                spread = 0.22f + 0.78f * eased
                chromaMix = (1f - ((p - 0.35f) / 0.65f).coerceIn(0f, 1f))
            }
            Phase.LISTENING -> {
                masterAlpha = 1f
                spread = 1f
                // Voice spikes smoothly infuse Google 4-color aurora highlights into the icy mist
                chromaMix = (smoothRms * 0.62f).coerceIn(0.05f, 0.70f)
            }
            Phase.CLOSING -> {
                val p = (elapsed / CLOSE_DURATION_MS).coerceIn(0f, 1f)
                val fade = 1f - easeInOutQuad(p)
                masterAlpha = fade
                spread = 1f - 0.55f * p
                chromaMix = (sin(p * Math.PI).toFloat() * 0.85f).coerceIn(0f, 1f)
            }
            Phase.IDLE -> return
        }

        val breath = 0.14f + 0.08f * sin(wavePhase.toDouble()).toFloat()
        val energy = (breath + smoothRms * 1.15f).coerceIn(0.10f, 1.40f)

        val centerX = w * 0.5f
        val baseY = h * 0.96f
        val span = w * (0.33f + 0.06f * smoothRms) * spread

        val offsets = floatArrayOf(-0.92f, -0.32f, 0.32f, 0.92f)
        val speeds = floatArrayOf(1.15f, -1.55f, 1.35f, -1.10f)
        val phases = floatArrayOf(0.0f, 1.4f, 2.9f, 4.3f)

        for (i in 0 until 4) {
            val wobble = sin((wavePhase * speeds[i] + phases[i]).toDouble()).toFloat()
            val wobbleY = cos((wavePhase * (speeds[i] * 0.9f) + phases[i]).toDouble()).toFloat()
            val driftX = wobble * ((14f + 16f * smoothRms) * density)
            val driftY = wobbleY * ((4f + 8f * smoothRms) * density)
            val cx = centerX + offsets[i] * span + driftX
            val cy = baseY - (6f * density * smoothRms) + driftY

            // Dramatic upward voice swell on speech while staying feathered and soft
            val rx = (w * 0.24f + w * 0.11f * energy) * (0.7f + 0.3f * spread)
            val ry = (24f * density + 48f * density * energy) * (0.65f + 0.35f * spread)
            if (rx <= 1f || ry <= 1f) continue

            val color = blendColor(listenColors[i], googleColors[i], chromaMix)
            val peakAlpha = ((115f + 115f * energy) * masterAlpha).toInt().coerceIn(0, 238)
            val midAlpha = (peakAlpha * 0.50f).toInt().coerceIn(0, 255)

            canvas.save()
            val scaleY = (ry / rx).coerceIn(0.15f, 1.3f)
            canvas.translate(cx, cy)
            canvas.scale(1f, scaleY)
            paint.shader = RadialGradient(
                0f, 0f, rx,
                intArrayOf(setAlpha(color, peakAlpha), setAlpha(color, midAlpha), setAlpha(color, 0)),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(0f, 0f, rx, paint)
            canvas.restore()
        }

        // Luminous reactive white-blue core highlight at the very bottom center
        val coreRx = (w * 0.24f + w * 0.14f * energy) * spread
        val coreRy = (10f * density + 20f * density * energy) * spread
        if (coreRx > 1f && coreRy > 1f) {
            val coreColor = blendColor(Color.parseColor("#E8F0FE"), Color.WHITE, 0.55f)
            val coreAlpha = ((80f + 125f * energy) * masterAlpha).toInt().coerceIn(0, 225)
            canvas.save()
            val scaleY = (coreRy / coreRx).coerceIn(0.1f, 1f)
            canvas.translate(centerX, h * 0.97f)
            canvas.scale(1f, scaleY)
            paint.shader = RadialGradient(
                0f, 0f, coreRx,
                intArrayOf(setAlpha(coreColor, coreAlpha), setAlpha(coreColor, coreAlpha / 3), setAlpha(coreColor, 0)),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(0f, 0f, coreRx, paint)
            canvas.restore()
        }

        if (phase != Phase.IDLE) {
            postInvalidateOnAnimation()
        }
    }

    override fun onDetachedFromWindow() {
        phase = Phase.IDLE
        visibility = GONE
        super.onDetachedFromWindow()
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t
        return 1f - inv * inv * inv
    }

    private fun easeInOutQuad(t: Float): Float =
        if (t < 0.5f) 2f * t * t else 1f - (-2f * t + 2f).let { it * it } / 2f

    private fun setAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun blendColor(c1: Int, c2: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        val inv = 1f - r
        return Color.rgb(
            (Color.red(c1) * inv + Color.red(c2) * r).toInt(),
            (Color.green(c1) * inv + Color.green(c2) * r).toInt(),
            (Color.blue(c1) * inv + Color.blue(c2) * r).toInt()
        )
    }

    companion object {
        private const val OPEN_DURATION_MS = 620L
        private const val CLOSE_DURATION_MS = 400L
    }
}
