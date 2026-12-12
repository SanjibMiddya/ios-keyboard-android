package org.iosclone.keyboard.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * Authentic Google Rambler-style bottom-bar aurora effect:
 *  - Opening (0..650ms): 4-color Google aurora (Blue, Red, Yellow, Green) blooms softly outward from center.
 *  - Listening: Crossfades smoothly into a dreamy icy-blue / periwinkle / soft lavender mist that drifts
 *    organically and swells/brightens smoothly in sync with live microphone RMS levels.
 *  - Closing (0..420ms): Brief soft chromatic shimmer that contracts and fades out smoothly to GONE.
 * 100% GPU hardware-accelerated using feathered RadialGradient lobes (zero hard borders).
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
    private var animTimeSec = 0f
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

    private val ticker = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val now = SystemClock.uptimeMillis()
            animTimeSec = (now % 100_000L) / 1000f
            smoothRms += (targetRms - smoothRms) * 0.24f
            // Gentle decay if RMS callbacks pause briefly
            targetRms *= 0.94f

            when (phase) {
                Phase.OPENING -> {
                    if (now - phaseStartMs >= OPEN_DURATION_MS) {
                        phase = Phase.LISTENING
                        phaseStartMs = now
                    }
                }
                Phase.CLOSING -> {
                    if (now - phaseStartMs >= CLOSE_DURATION_MS) {
                        phase = Phase.IDLE
                        visibility = GONE
                        cancel()
                        return@addUpdateListener
                    }
                }
                else -> {}
            }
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
        val now = SystemClock.uptimeMillis()
        if (isActive) {
            if (phase == Phase.OPENING || phase == Phase.LISTENING) return
            phase = Phase.OPENING
            phaseStartMs = now
            targetRms = 0.2f
            smoothRms = 0.1f
            visibility = VISIBLE
            bringToFront()
            if (!ticker.isStarted) ticker.start()
            invalidate()
        } else {
            if (phase == Phase.IDLE || phase == Phase.CLOSING) return
            phase = Phase.CLOSING
            phaseStartMs = now
            if (!ticker.isStarted) ticker.start()
            invalidate()
        }
    }

    fun setRmsLevel(rmsdB: Float) {
        if (phase != Phase.OPENING && phase != Phase.LISTENING) return
        // SpeechRecognizer rmsdB typically spans -2f..11f
        val norm = ((rmsdB + 1.5f) / 12.5f).coerceIn(0f, 1f)
        if (norm > targetRms) {
            targetRms = norm
        } else {
            targetRms = targetRms * 0.85f + norm * 0.15f
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (phase == Phase.IDLE || width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val now = SystemClock.uptimeMillis()
        val elapsed = (now - phaseStartMs).coerceAtLeast(0L).toFloat()

        val masterAlpha: Float
        val spread: Float
        val chromaMix: Float // 1f = 4-color Google bloom, 0f = calm icy-blue/lavender listening mist

        when (phase) {
            Phase.OPENING -> {
                val p = (elapsed / OPEN_DURATION_MS).coerceIn(0f, 1f)
                val eased = easeOutCubic(p)
                masterAlpha = eased
                spread = 0.25f + 0.75f * eased
                // Vibrant 4-color bloom during first 55%, then smoothly melts into icy blue/lavender
                chromaMix = (1f - ((p - 0.35f) / 0.65f).coerceIn(0f, 1f))
            }
            Phase.LISTENING -> {
                masterAlpha = 1f
                spread = 1f
                // Subtle hint of color when voice spikes loudly, calm icy-blue/lavender otherwise
                chromaMix = (smoothRms * 0.22f).coerceIn(0f, 0.25f)
            }
            Phase.CLOSING -> {
                val p = (elapsed / CLOSE_DURATION_MS).coerceIn(0f, 1f)
                val fade = 1f - easeInOutQuad(p)
                masterAlpha = fade
                spread = 1f - 0.55f * p
                // Brief subtle chromatic shimmer on close like original Rambler
                chromaMix = (sin(p * Math.PI).toFloat() * 0.85f).coerceIn(0f, 1f)
            }
            Phase.IDLE -> return
        }

        // Organic idle breath + live voice RMS expansion
        val breath = 0.12f + 0.08f * sin((animTimeSec * 2.4f).toDouble()).toFloat()
        val energy = (breath + smoothRms * 0.88f).coerceIn(0.08f, 1.15f)

        // Anchor lobes along the bottom bar center (leaving space for crisp X and Tick buttons on far edges)
        val centerX = w * 0.5f
        val baseY = h * 0.94f
        val span = w * 0.34f * spread

        // 4 overlapping soft radial aurora clouds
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

            val cCenter = setAlpha(color, peakAlpha)
            val cMid = setAlpha(color, midAlpha)
            val cEdge = setAlpha(color, 0)

            canvas.save()
            // Scale Y to turn circular RadialGradient into a wide, low, soft horizontal aurora plume
            val scaleY = (ry / rx).coerceIn(0.15f, 1.2f)
            canvas.translate(cx, cy)
            canvas.scale(1f, scaleY)
            paint.shader = RadialGradient(
                0f, 0f, rx,
                intArrayOf(cCenter, cMid, cEdge),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(0f, 0f, rx, paint)
            canvas.restore()
        }

        // Soft bright luminous core mist in the center bottom (signature Rambler highlight)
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
    }

    override fun onDetachedFromWindow() {
        ticker.cancel()
        phase = Phase.IDLE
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
