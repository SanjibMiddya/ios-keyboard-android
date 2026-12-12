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

/**
 * Authentic Google Rambler-style bottom-bar aurora effect:
 *  - Opening (0..650ms): 4-color Google aurora (Blue, Red, Yellow, Green) blooms softly outward from center.
 *  - Listening: Crossfades smoothly into a dreamy icy-blue / periwinkle / soft lavender mist that drifts
 *    organically and swells/brightens smoothly in sync with live microphone RMS levels.
 *  - Closing (0..420ms): Brief soft chromatic shimmer that contracts and fades out smoothly to GONE.
 * Driven by Choreographer (postInvalidateOnAnimation) for native 120Hz fluidity and Robolectric test safety.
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
    private var targetRms = 0f
    private var smoothRms = 0f

    private val googleColors = intArrayOf(
        Color.parseColor("#4285F4"), // Blue
        Color.parseColor("#EA4335"), // Red / Coral
        Color.parseColor("#FBBC04"), // Yellow
        Color.parseColor("#34A853")  // Green
    )

    private val listenColors = intArrayOf(
        Color.parseColor("#7CACF8"), // Icy Google Blue
        Color.parseColor("#A8B4FF"), // Periwinkle
        Color.parseColor("#C5B4FF"), // Soft Lavender
        Color.parseColor("#8AB4F8")  // Sky Blue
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
            targetRms = 0.22f
            smoothRms = 0.10f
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

    fun setRmsLevel(rmsdB: Float) {
        if (phase != Phase.OPENING && phase != Phase.LISTENING) return
        val norm = ((rmsdB + 1.5f) / 12.5f).coerceIn(0f, 1f)
        targetRms = if (norm > targetRms) norm else targetRms * 0.85f + norm * 0.15f
    }

    override fun onDraw(canvas: Canvas) {
        if (phase == Phase.IDLE || width <= 0 || height <= 0) return
        val now = SystemClock.uptimeMillis()
        val dtSec = ((now - lastFrameMs).coerceIn(1L, 64L)) / 1000f
        lastFrameMs = now

        val animTimeSec = (now % 100_000L) / 1000f
        val smoothStep = (dtSec * 14f).coerceIn(0.05f, 0.45f)
        smoothRms += (targetRms - smoothRms) * smoothStep
        targetRms *= (1f - (dtSec * 2.8f).coerceIn(0.01f, 0.25f))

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
                spread = 0.25f + 0.75f * eased
                chromaMix = (1f - ((p - 0.35f) / 0.65f).coerceIn(0f, 1f))
            }
            Phase.LISTENING -> {
                masterAlpha = 1f
                spread = 1f
                chromaMix = (smoothRms * 0.22f).coerceIn(0f, 0.25f)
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

        val breath = 0.12f + 0.08f * sin((animTimeSec * 2.4f).toDouble()).toFloat()
        val energy = (breath + smoothRms * 0.88f).coerceIn(0.08f, 1.15f)

        val centerX = w * 0.5f
        val baseY = h * 0.94f
        val span = w * 0.34f * spread

        val offsets = floatArrayOf(-0.92f, -0.32f, 0.32f, 0.92f)
        val speeds = floatArrayOf(1.15f, -1.45f, 1.30f, -1.05f)
        val phases = floatArrayOf(0.0f, 1.4f, 2.9f, 4.3f)

        for (i in 0 until 4) {
            val driftX = sin((animTimeSec * speeds[i] + phases[i]).toDouble()).toFloat() * (14f * density)
            val driftY = cos((animTimeSec * (speeds[i] * 0.8f) + phases[i]).toDouble()).toFloat() * (4f * density)
            val cx = centerX + offsets[i] * span + driftX
            val cy = baseY + driftY

            val rx = (w * 0.24f + w * 0.08f * energy) * (0.7f + 0.3f * spread)
            val ry = (26f * density + 30f * density * energy) * (0.65f + 0.35f * spread)
            if (rx <= 1f || ry <= 1f) continue

            val color = blendColor(listenColors[i], googleColors[i], chromaMix)
            val peakAlpha = ((135f + 85f * energy) * masterAlpha).toInt().coerceIn(0, 220)
            val midAlpha = (peakAlpha * 0.48f).toInt().coerceIn(0, 255)

            canvas.save()
            val scaleY = (ry / rx).coerceIn(0.15f, 1.2f)
            canvas.translate(cx, cy)
            canvas.scale(1f, scaleY)
            paint.shader = RadialGradient(
                0f, 0f, rx,
                intArrayOf(setAlpha(color, peakAlpha), setAlpha(color, midAlpha), setAlpha(color, 0)),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(0f, 0f, rx, paint)
            canvas.restore()
        }

        val coreRx = (w * 0.26f + w * 0.08f * energy) * spread
        val coreRy = (12f * density + 12f * density * energy) * spread
        if (coreRx > 1f && coreRy > 1f) {
            val coreColor = blendColor(Color.parseColor("#E8F0FE"), Color.WHITE, 0.45f)
            val coreAlpha = ((95f + 90f * energy) * masterAlpha).toInt().coerceIn(0, 195)
            canvas.save()
            val scaleY = (coreRy / coreRx).coerceIn(0.1f, 1f)
            canvas.translate(centerX, h * 0.96f)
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
        private const val OPEN_DURATION_MS = 650L
        private const val CLOSE_DURATION_MS = 420L
    }
}
