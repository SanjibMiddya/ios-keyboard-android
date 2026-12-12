package org.iosclone.keyboard.view

import org.iosclone.keyboard.i18n.tr

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import org.iosclone.keyboard.audio.AudioHapticFeedback
import org.iosclone.keyboard.audio.SoundType
import org.iosclone.keyboard.gesture.GesturePathMatcher
import org.iosclone.keyboard.gesture.GestureTrailRenderer
import org.iosclone.keyboard.layout.KeyDefinition
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.layout.KeyboardLayout
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.layout.OneHandedMode
import org.iosclone.keyboard.service.KeyboardActionListener
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.theme.AppearanceConfig
import org.iosclone.keyboard.theme.ColorMath
import org.iosclone.keyboard.theme.KeyIds
import org.iosclone.keyboard.theme.KeyImageCache
import org.iosclone.keyboard.theme.KeyStyle
import org.iosclone.keyboard.theme.KeyboardTheme
import org.iosclone.keyboard.theme.ThemeColors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The key area of the keyboard: draws the iOS 26/27 key pebbles straight onto the
 * canvas (no child views) and handles all touch input — taps, key repeat, the
 * space-bar trackpad, accent selection, glide typing and the globe/mic bar.
 *
 * Battery: nothing animates while idle. Drawing only happens on touch or state
 * changes, shaders and key images are cached, and no allocation happens per frame
 * except for the first draw after a layout or theme change.
 */
class IOSKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var actionListener: KeyboardActionListener? = null
    var audioHapticFeedback: AudioHapticFeedback? = null
    var preferences: KeyboardPreferences = KeyboardPreferences(context)

    private val themeResolver = KeyboardTheme(context)
    var currentTheme: ThemeColors = themeResolver.resolveTheme(preferences.themeMode)
        private set

    /** Per-key overrides (tint / image / glass) — ignored in stock mode. */
    var appearance: AppearanceConfig = AppearanceConfig()
        set(value) {
            field = value
            imageShaders.clear()
            invalidate()
        }

    /** Settings preview: taps pick a key instead of typing. */
    var previewMode: Boolean = false
    var onKeyPicked: ((KeyDefinition) -> Unit)? = null
    var highlightedKeyId: String? = null
        set(value) { field = value; invalidate() }

    /**
     * Layout Editor (preview only): hold a letter and drag it onto another; on release the
     * two are swapped by this callback. The dragged letter floats under the finger in a
     * glass bubble and the key it would land on is outlined.
     */
    var onKeySwap: ((KeyDefinition, KeyDefinition) -> Unit)? = null
    private var dragKey: KeyDefinition? = null
    private var dragTarget: KeyDefinition? = null
    private var dragX = 0f
    private var dragY = 0f
    private val dragGlass = GlassBubble(resources.displayMetrics.density)
    private val dragText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val dragRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dragDim = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dragRect = RectF()

    /** Tests: the letter being dragged and where it would land. */
    val dragForTest: Pair<String?, String?> get() = dragKey?.label to dragTarget?.label

    private fun dragEdit(event: MotionEvent): Boolean {
        val l = layout ?: return false
        fun letterAt(x: Float, y: Float) = l.findKeyAt(x, y)?.takeIf { it.keyType == KeyType.CHARACTER && it.label.isNotBlank() }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragKey = letterAt(event.x, event.y) ?: return false
                dragTarget = null; dragX = event.x; dragY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragKey == null) return false
                dragX = event.x; dragY = event.y
                val t = letterAt(event.x, event.y)?.takeIf { it !== dragKey }
                if (t !== dragTarget) { dragTarget = t; if (t != null) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val a = dragKey; val b = dragTarget
                dragKey = null; dragTarget = null
                parent?.requestDisallowInterceptTouchEvent(false)
                if (a != null && b != null) onKeySwap?.invoke(a, b)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { dragKey = null; dragTarget = null; invalidate() }
        }
        return true
    }

    override fun onDrawForeground(canvas: Canvas) {
        super.onDrawForeground(canvas)
        val k = dragKey ?: return
        val l = layout ?: return
        val d = density
        val t = currentTheme
        val radius = (l.rowHeight * 0.205f).coerceIn(6f * d, 11f * d)
        // The key it came from turns into an empty slot.
        dragDim.color = org.iosclone.keyboard.theme.ColorMath.withAlpha(t.keyboardBackground or 0xFF000000.toInt(), 0xD9)
        canvas.drawRoundRect(k.bounds, radius, radius, dragDim)
        dragTarget?.let { tk ->
            dragRing.color = t.accentBlue; dragRing.strokeWidth = 2.5f * d
            dragRect.set(tk.bounds); dragRect.inset(-1.5f * d, -1.5f * d)
            canvas.drawRoundRect(dragRect, radius + 1.5f * d, radius + 1.5f * d, dragRing)
        }
        // The letter, lifted into a glass bubble above the finger.
        val size = k.bounds.height() * 1.25f
        val cx = dragX.coerceIn(size / 2f, width - size / 2f)
        val cy = (dragY - k.bounds.height() * 0.95f).coerceAtLeast(size / 2f)
        dragRect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        dragGlass.draw(canvas, dragRect, t)
        dragText.color = t.textPrimary
        dragText.textSize = size * 0.5f
        dragText.typeface = Motion.keyTypeface
        val fm = dragText.fontMetrics
        canvas.drawText(k.label, cx, cy - (fm.ascent + fm.descent) / 2f, dragText)
    }

    /** Mic in the bar is drawn on a dark disc while dictation runs (iOS). */
    var dictationActive: Boolean = false
        set(value) { if (field != value) { field = value; invalidate() } }

    var bottomInset: Float = 0f

    fun setBottomInset(insetPx: Int) {
        val newInset = insetPx.toFloat()
        if (bottomInset != newInset) {
            bottomInset = newInset
            requestLayout()
            invalidate()
        }
    }

    var layout: KeyboardLayout? = null
        set(value) {
            field = value
            value?.rowGapDp = rowGapDp()
            if (width > 0 && height > 0) value?.measure(width.toFloat(), height.toFloat(), density, effectiveBottomInset())
            // Re-measure whenever anything that decides the keyboard's height changed
            // (rows, bar, Keyboard Height, Bottom Offset, screen size) — not only rows.
            if (sizeKey() != measuredSizeKey) requestLayout()
            invalidate()
        }

    /** Inputs of the last onMeasure; a different value means the height must change. */
    private var measuredSizeKey: String? = null

    private fun sizeKey(): String {
        val c = resources.configuration
        return "${layout?.rows?.size}|${layout?.barHeightDp}|${layout?.keysBottomPaddingDp}|${heightFactor()}|${preferences.originalKeySize}|" +
            "${preferences.bottomSpacingDp}|$bottomInset|${c.screenWidthDp}x${c.screenHeightDp}|${c.orientation}"
    }

    /** Call after size settings change so the next frame uses them. */
    fun refreshSize() {
        if (sizeKey() != measuredSizeKey) requestLayout()
        layout?.let { if (width > 0 && height > 0) it.measure(width.toFloat(), height.toFloat(), density, effectiveBottomInset()) }
        invalidate()
    }

    private val density get() = resources.displayMetrics.density

    // Paints
    private val keyBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }

    private val shadowRect = RectF()
    private val tmpRect = RectF()
    private val tagTypeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)

    // Caches
    private val iconCache = HashMap<String, Drawable>()
    private val iconTints = HashMap<String, Int>()
    private val glassShaders = HashMap<Long, Pair<Shader, Shader>>()
    private val imageShaders = HashMap<String, Pair<String, BitmapShader>>()

    // Popups (magnifier is drawn by the overlay above the prediction bar)
    var popupOverlay: KeyPopupOverlayView? = null
    private val magnifierPopup = KeyMagnifierPopup()

    // Glide typing
    private val gestureTrailRenderer = GestureTrailRenderer()
    private val gestureMatcher = GesturePathMatcher()
    private val gestureStrokePoints = mutableListOf<org.iosclone.keyboard.gesture.GesturePoint>()

    // Touch state
    private var pressedKey: KeyDefinition? = null
    /** Key the finger first landed on, and when (quick taps type this one). */
    private var downKey: KeyDefinition? = null
    private var downAt = 0L
    private var lastDrawnPressed: KeyDefinition? = null
    /** Keys still springing back / fading after release (fast typing has several). */
    private val released = java.util.IdentityHashMap<KeyDefinition, Long>()

    /** The iOS letter preview; Bounce, Glow and Classic Android replace it (it would cover the key). */
    private fun letterPreviewOn() = preferences.keyPopupsEnabled && (previewMode || preferences.keyPressAnimation == "ios")

    companion object {
        /** How far a key dips with the Bounce animation (subtle: 7%). */
        const val BOUNCE_DOWN = 0.93f
    }
    private val glowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val glowRect = RectF()

    /** Tests: the scale a key is drawn at right now (Bounce animation). */
    fun keyScaleForTest(key: KeyDefinition): Float {
        if (preferences.keyPressAnimation != "bounce") return 1f
        if (key === pressedKey) return BOUNCE_DOWN
        val since = Motion.progressMs(android.os.SystemClock.uptimeMillis() - (released[key] ?: return 1f))
        return if (since < 320) (1f - (1f - BOUNCE_DOWN) * kotlin.math.exp(-16f * since / 1000f) * kotlin.math.cos(26f * since / 1000f)) else 1f
    }
    private var isGliding = false
    private var downX = 0f
    private var downY = 0f

    // Key repeat
    private var backspaceRepeatCount = 0
    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            if (pressedKey?.keyType == KeyType.DELETE) {
                backspaceRepeatCount++
                actionListener?.onDelete()
                playFeedback(SoundType.DELETE)
                mainHandler.postDelayed(this, if (backspaceRepeatCount > 15) 35L else 70L)
            }
        }
    }

    /** Words selected by dragging left from ⌫ (-1 = not swiping). */
    private var deleteSwipeWords = -1

    // Space-bar trackpad
    var isTrackpadMode = false
        private set
    /** Trackpad with a second finger resting on the keys: the moving finger selects. */
    var isTrackpadSelecting = false
        private set
    private var trackpadLastX = 0f
    private var trackpadLastY = 0f
    private var trackpadDx = 0f
    private var trackpadDy = 0f

    // Accent bar (long-press)
    private var accentItems: List<String>? = null
    private var accentBaseIndex = 0
    private var accentSelected = 0
    private var accentStartX = 0f

    private val mainHandler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Runnable { onLongPress() }

    init {
        isFocusable = true
        isHapticFeedbackEnabled = true
        setBackgroundColor(Color.TRANSPARENT)
        for (name in listOf(
            "ic_shift", "ic_shift_filled", "ic_shift_caps", "ic_backspace", "ic_globe", "ic_dictation", "ic_translate", "ic_more_vert",
            "ic_emoji", "ic_return", "ic_chevron_right", "ic_more"
        )) {
            val id = context.resources.getIdentifier(name, "drawable", context.packageName)
            if (id != 0) ContextCompat.getDrawable(context, id)?.mutate()?.let { iconCache[name] = it }
        }
    }

    /** Drops pending long-press / key-repeat callbacks (called when the keyboard hides). */
    fun cancelPendingTouchWork() {
        mainHandler.removeCallbacksAndMessages(null)
        endAccentBar()
        if (isTrackpadMode) { isTrackpadMode = false; actionListener?.onTrackpadStateChanged(false) }
        pressedKey = null
        isGliding = false
        popupOverlay?.hideMagnifier()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    fun applyTheme(theme: ThemeColors) {
        currentTheme = theme
        iconTints.clear()
        glassShaders.clear()
        invalidate()
    }

    // ---------------------------------------------------------------- measuring

    private fun isWide() = resources.configuration.smallestScreenWidthDp >= 600
    private fun isShortLandscape() =
        resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
            resources.configuration.screenHeightDp < 500

    /** Gap between rows: shrinks with Keyboard Height so a lower keyboard keeps its keys tall. */
    private fun rowGapDp(): Float = when {
        isShortLandscape() -> 7f
        isWide() -> 9f
        else -> if (preferences.originalKeySize) 11f else 10f
    } * heightFactor().coerceIn(0.55f, 1f)

    /** Keyboard Height, or Landscape Height when the phone is sideways and one is set. */
    private fun heightFactor(): Float {
        val land = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val l = preferences.landscapeHeightFactor
        return if (land && l > 0f) l else preferences.keyboardHeightFactor
    }

    /** iOS key height for this device class, in dp. */
    private fun targetRowHeightDp(): Float {
        val hDp = resources.configuration.screenHeightDp
        return when {
            isShortLandscape() -> 34f
            isWide() -> if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) 50f else 54f
            hDp > 850 -> if (preferences.originalKeySize) 46f else 44f
            hDp > 740 -> if (preferences.originalKeySize) 44f else 43f
            else -> 41f
        }
    }

    private fun effectiveBottomInset(): Float = bottomInset + preferences.bottomSpacingDp * density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val l = layout
        val rows = l?.rows?.size ?: (if (preferences.showNumberRow) 5 else 4)
        val rowH = targetRowHeightDp() * density
        val gap = rowGapDp() * density
        val keysHeight = rows * rowH + (rows - 1) * gap + 8f * density + (l?.keysBottomPaddingDp ?: 6f) * density
        val bar = (l?.barHeightDp ?: 46f) * density
        val h = keysHeight * heightFactor() + bar + effectiveBottomInset()
        setMeasuredDimension(width, h.roundToInt())
        measuredSizeKey = sizeKey()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        glassShaders.clear()
        imageShaders.clear()
        layout?.let {
            it.rowGapDp = rowGapDp()
            it.measure(w.toFloat(), h.toFloat(), density, effectiveBottomInset())
        }
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val l = layout ?: return
        val d = density
        val radius = (l.rowHeight * 0.205f).coerceIn(6f * d, 11f * d)

        // Key Press Animation (Settings): Bounce dips the key and springs it back,
        // Glow lights it up and fades out. iOS (default) draws nothing extra.
        val anim = if (previewMode) "ios" else preferences.keyPressAnimation
        val now = android.os.SystemClock.uptimeMillis()
        val cur = if (isTrackpadMode || isGliding) null else pressedKey
        lastDrawnPressed?.let { if (it !== cur) released[it] = now }
        lastDrawnPressed = cur
        released.entries.removeIf { now - it.value > 400 }
        var animating = false
        for (row in l.rows) for (key in row) {
            val pressed = key === pressedKey && !isTrackpadMode
            // iOS: the letter preview does the work. Classic Android: just the key's own
            // press highlight, no preview bubble and no movement.
            if (anim == "ios" || anim == "classic" || key.keyType == KeyType.SPACE && isTrackpadMode) {
                drawKey(canvas, l, key, pressed, radius, d); continue
            }
            val sinceRelease = released[key]?.let { Motion.progressMs(now - it) } ?: Long.MAX_VALUE
            val b = key.bounds
            if (anim == "glow") {
                val a = when { key === cur -> 1f; sinceRelease < 260 -> 1f - sinceRelease / 260f; else -> 0f }
                if (a > 0f) {
                    if (key !== cur) animating = true
                    glowPaint.color = currentTheme.gestureTrailColor
                    glowPaint.alpha = (55 * a).toInt()
                    val g = 3.5f * d * a
                    glowRect.set(b.left - g, b.top - g, b.right + g, b.bottom + g)
                    canvas.drawRoundRect(glowRect, radius + g, radius + g, glowPaint)
                }
                drawKey(canvas, l, key, pressed, radius, d)
            } else {
                val scale = when {
                    key === cur -> BOUNCE_DOWN
                    sinceRelease < 320 -> {
                        animating = true
                        val t = sinceRelease / 1000f
                        (1f - (1f - BOUNCE_DOWN) * kotlin.math.exp(-16f * t) * kotlin.math.cos(26f * t))
                    }
                    else -> 1f
                }
                if (scale != 1f) {
                    canvas.save(); canvas.scale(scale, scale, b.centerX(), b.centerY())
                    drawKey(canvas, l, key, pressed, radius, d)
                    canvas.restore()
                } else drawKey(canvas, l, key, pressed, radius, d)
            }
        }
        if (animating) postInvalidateOnAnimation()

        drawBar(canvas, l, d)

        if (l.oneHandedMode != OneHandedMode.NORMAL && !l.oneHandedSideButtonBounds.isEmpty) {
            val b = l.oneHandedSideButtonBounds
            canvas.save()
            if (l.oneHandedMode == OneHandedMode.RIGHT_DOCKED) canvas.rotate(180f, b.centerX(), b.centerY())
            drawIcon(canvas, "ic_chevron_right", b.centerX(), b.centerY(), 24f * d, currentTheme.textSecondary)
            canvas.restore()
        }

        if (isGliding && preferences.gestureTypingEnabled) {
            if (preferences.showGlideTrail) gestureTrailRenderer.draw(canvas, currentTheme.gestureTrailColor, 8f * d)
        }

        // Without an overlay (settings preview) the magnifier is drawn here.
        if (popupOverlay == null && !previewMode) {
            val p = pressedKey
            if (p != null && letterPreviewOn() && !isGliding && !isTrackpadMode && accentItems == null) {
                magnifierPopup.draw(canvas, p, currentTheme, d, width.toFloat())
                if (magnifierPopup.isAnimating()) postInvalidateOnAnimation()
            }
        }
    }

    private fun styleFor(key: KeyDefinition): KeyStyle? =
        if (appearance.isStock) null else appearance.perKey[KeyIds.idFor(key)]

    private fun drawKey(canvas: Canvas, l: KeyboardLayout, key: KeyDefinition, pressed: Boolean, radius: Float, d: Float) {
        val b = key.bounds
        if (b.isEmpty) return
        val t = currentTheme
        val retLabel = l.returnKeyLabel.lowercase()
        val blueReturn = key.keyType == KeyType.RETURN && (retLabel == "search" || retLabel == "go" || retLabel == "send" || retLabel == "insert")
        val style = styleFor(key)

        if (isTrackpadMode) {
            keyBgPaint.color = t.trackpadKey
            canvas.drawRoundRect(b, radius, radius, keyBgPaint)
            return
        }

        // Soft contact shadow under the pebble
        keyShadowPaint.color = t.keyShadow
        shadowRect.set(b.left, b.top + 1f * d, b.right, b.bottom + 1f * d)
        canvas.drawRoundRect(shadowRect, radius, radius, keyShadowPaint)

        var surface = when {
            blueReturn -> t.returnKeyBlue
            pressed -> if (key.isModifier()) t.modifierKeyBackgroundPressed else t.keyBackgroundPressed
            key.isModifier() -> t.modifierKeyBackground
            else -> t.keyBackground
        }
        if (style?.tint != null && !blueReturn) {
            val a = ColorMath.alpha(surface).coerceAtMost(if (style.glass) 0xE0 else 0xFF)
            surface = ColorMath.withAlpha(ColorMath.mix(surface, style.tint, style.tintStrength + if (pressed) 0.15f else 0f), a)
        }
        keyBgPaint.color = surface
        canvas.drawRoundRect(b, radius, radius, keyBgPaint)

        // User image, clipped to the pebble
        style?.imagePath?.let { path -> imageShaderFor(key, path)?.let { shader ->
            imagePaint.shader = shader
            imagePaint.alpha = if (pressed) 170 else 255
            canvas.drawRoundRect(b, radius, radius, imagePaint)
        } }

        // Liquid Glass sheen + rim on tinted / image keys
        val glass = (t.glassKeys && !appearance.isStock) || (style != null && style.glass && (style.tint != null || style.imagePath != null))
        if (glass) drawGlass(canvas, b, radius, d)

        if (previewMode && highlightedKeyId != null && highlightedKeyId == KeyIds.idFor(key)) {
            highlightPaint.color = t.accentBlue
            highlightPaint.strokeWidth = 2.5f * d
            tmpRect.set(b); tmpRect.inset(-1.5f * d, -1.5f * d)
            canvas.drawRoundRect(tmpRect, radius + 1.5f * d, radius + 1.5f * d, highlightPaint)
        }

        if (style?.hideLabel == true) return
        val fg = style?.textColor ?: when {
            blueReturn -> t.returnKeyText
            style?.tint != null -> ColorMath.contrastText(ColorMath.withAlpha(surface, 0xFF))
            else -> t.textPrimary
        }
        val iconSize = (l.rowHeight * 0.5f).coerceIn(18f * d, 26f * d)
        when (key.keyType) {
            KeyType.SHIFT -> {
                val icon = when (l.mode) {
                    KeyboardMode.CAPS_LOCK -> "ic_shift_caps"
                    KeyboardMode.UPPERCASE -> "ic_shift_filled"
                    else -> "ic_shift"
                }
                drawIcon(canvas, icon, b.centerX(), b.centerY(), iconSize, fg)
            }
            KeyType.DELETE -> drawIcon(canvas, "ic_backspace", b.centerX(), b.centerY(), iconSize, fg)
            KeyType.GLOBE -> drawIcon(canvas, "ic_globe", b.centerX(), b.centerY(), iconSize, fg)
            KeyType.EMOJI -> drawIcon(canvas, "ic_emoji", b.centerX(), b.centerY(), iconSize * 1.02f, fg)
            KeyType.DICTATION -> drawIcon(canvas, if (l.micIsTools) "ic_more_vert" else if (l.micIsTranslate) "ic_translate" else "ic_dictation", b.centerX(), b.centerY(), iconSize, fg)
            KeyType.RETURN -> {
                if (retLabel == "return" || l.returnKeyLabel == "↵") {
                    drawIcon(canvas, "ic_return", b.centerX(), b.centerY(), iconSize, fg)
                } else {
                    drawLabel(canvas, tr(l.returnKeyLabel), b, fg, (l.rowHeight * 0.37f).coerceAtMost(17f * d))
                }
            }
            KeyType.SPACE -> {
                // Your own space bar text (Settings), centred like a label.
                l.spaceText?.takeIf { it.isNotBlank() && key === l.rows.last().firstOrNull { k -> k.keyType == KeyType.SPACE } }?.let { txt ->
                    val size = (l.rowHeight * 0.34f).coerceAtMost(15f * d)
                    // The key's own label colour, softened, so it stays readable on any key colour.
                    textPaint.color = (fg and 0x00FFFFFF) or ((android.graphics.Color.alpha(fg) * 0.7f).toInt() shl 24)
                    textPaint.textSize = size
                    textPaint.typeface = Motion.keyTypeface
                    val shown = android.text.TextUtils.ellipsize(txt, android.text.TextPaint(textPaint), b.width() - 16f * d, android.text.TextUtils.TruncateAt.END).toString()
                    val fm = textPaint.fontMetrics
                    canvas.drawText(shown, b.centerX(), b.centerY() - (fm.ascent + fm.descent) / 2f, textPaint)
                }
                val tag = l.spaceTag
                if (!tag.isNullOrEmpty() && key === l.rows.last().firstOrNull { it.keyType == KeyType.SPACE }) {
                    tagPaint.color = t.textSecondary
                    tagPaint.textSize = 9.5f * d
                    tagPaint.typeface = tagTypeface
                    canvas.drawText(tag, b.right - 8f * d, b.bottom - 6f * d, tagPaint)
                }
            }
            KeyType.SWITCH_NUMERIC, KeyType.SWITCH_ALPHA, KeyType.SWITCH_SYMBOL ->
                drawLabel(canvas, key.label, b, fg, (l.rowHeight * 0.39f).coerceAtMost(18f * d))
            else -> {
                val size = if (key.label.length > 1) l.rowHeight * 0.4f else (l.rowHeight * 0.54f).coerceAtMost(25f * d)
                // Lowercase letters sit a touch high on iOS (optical centring on x-height).
                val lift = if (key.label.length == 1 && key.label[0].isLowerCase()) 1.2f * d else 0f
                drawLabel(canvas, key.label, b, fg, size, lift)
                // Long-press number hint (Settings › Long-Press for Numbers).
                key.secondaryLabel?.let { hint ->
                    tagPaint.color = t.textSecondary
                    tagPaint.textSize = 10f * d
                    tagPaint.typeface = tagTypeface
                    tagPaint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(hint, b.right - 4f * d, b.top + 12f * d, tagPaint)
                }
            }
        }
    }

    private fun drawGlass(canvas: Canvas, b: RectF, radius: Float, d: Float) {
        val cacheKey = (b.top.toLong() shl 32) or (b.bottom.toLong() and 0xffffffffL)
        val (sheen, rim) = glassShaders.getOrPut(cacheKey) {
            Pair(
                LinearGradient(0f, b.top, 0f, b.bottom,
                    intArrayOf(0x66FFFFFF, 0x14FFFFFF, 0x00FFFFFF, 0x0F000000),
                    floatArrayOf(0f, 0.45f, 0.7f, 1f), Shader.TileMode.CLAMP),
                LinearGradient(0f, b.top, 0f, b.bottom,
                    intArrayOf(0xCCFFFFFF.toInt(), 0x33FFFFFF, 0x59FFFFFF),
                    floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            )
        }
        glassPaint.shader = sheen
        canvas.drawRoundRect(b, radius, radius, glassPaint)
        rimPaint.shader = rim
        rimPaint.strokeWidth = 1f * d
        tmpRect.set(b); tmpRect.inset(0.5f * d, 0.5f * d)
        canvas.drawRoundRect(tmpRect, radius, radius, rimPaint)
    }

    private fun imageShaderFor(key: KeyDefinition, path: String): BitmapShader? {
        val b = key.bounds
        val id = KeyIds.idFor(key) + "@" + b.left.toInt() + "," + b.top.toInt()
        val sig = "$path:${b.width().toInt()}x${b.height().toInt()}"
        imageShaders[id]?.let { if (it.first == sig) return it.second }
        val bmp: Bitmap = KeyImageCache.get(path, b.width().toInt(), b.height().toInt()) ?: return null
        val shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        // Center-crop the picture into the key.
        val scale = maxOf(b.width() / bmp.width, b.height() / bmp.height)
        val m = Matrix()
        m.setScale(scale, scale)
        m.postTranslate(b.left + (b.width() - bmp.width * scale) / 2f, b.top + (b.height() - bmp.height * scale) / 2f)
        shader.setLocalMatrix(m)
        imageShaders[id] = Pair(sig, shader)
        return shader
    }

    private fun drawLabel(canvas: Canvas, text: String, b: RectF, color: Int, size: Float, lift: Float = 0f) {
        textPaint.color = color
        textPaint.textSize = size
        // Emoji on a key (remapped key, Your Symbols row) use the iOS emoji font like the picker.
        textPaint.typeface = if (org.iosclone.keyboard.emoji.EmojiTextView.isEmoji(text))
            org.iosclone.keyboard.emoji.EmojiTextView.getBundledTypeface(context) ?: Motion.keyTypeface else Motion.keyTypeface
        val fm = textPaint.fontMetrics
        canvas.drawText(text, b.centerX(), b.centerY() - (fm.ascent + fm.descent) / 2f - lift, textPaint)
    }

    private fun drawIcon(canvas: Canvas, name: String, cx: Float, cy: Float, size: Float, tint: Int) {
        val dr = iconCache[name] ?: return
        val half = (size / 2f).roundToInt()
        dr.setBounds(cx.roundToInt() - half, cy.roundToInt() - half, cx.roundToInt() + half, cy.roundToInt() + half)
        if (iconTints[name] != tint) { dr.setTint(tint); iconTints[name] = tint }
        dr.draw(canvas)
    }

    private val ramblerGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun drawBar(canvas: Canvas, l: KeyboardLayout, d: Float) {
        val t = currentTheme
        // Icons shrink with a tighter bar (Space Below the Keys), never below 20 dp.
        val k = (l.barHeightDp / 46f).coerceIn(0.74f, 1f)
        if (!l.globeButtonBounds.isEmpty) {
            val b = l.globeButtonBounds
            if (dictationActive) {
                // Rambler Cancel (X) circular button on the left
                val r = 18.5f * d * k
                discPaint.color = if (t.isDark) 0x55FFFFFF else 0x22000000
                canvas.drawCircle(b.centerX(), b.centerY(), r, discPaint)
                ramblerGlyphPaint.color = if (t.isDark) 0xFFFFFFFF.toInt() else 0xFF1C1C1E.toInt()
                ramblerGlyphPaint.strokeWidth = 2.2f * d * k
                val arm = 6.2f * d * k
                val cx = b.centerX(); val cy = b.centerY()
                canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, ramblerGlyphPaint)
                canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, ramblerGlyphPaint)
            } else {
                val icon = if (l.barLeftKey == KeyType.EMOJI) "ic_emoji" else "ic_globe"
                val pressed = pressedKey === l.barLeftKeyDefinition
                drawIcon(canvas, icon, b.centerX(), b.centerY(), 27f * d * k, if (pressed) t.textSecondary else t.bottomIcon)
            }
        }
        if (!l.dictationButtonBounds.isEmpty) {
            val b = l.dictationButtonBounds
            if (dictationActive) {
                // Rambler Confirm (Tick) circular button on the right
                val r = 18.5f * d * k
                discPaint.color = t.dictationActiveFill
                canvas.drawCircle(b.centerX(), b.centerY(), r, discPaint)
                ramblerGlyphPaint.color = t.dictationActiveIcon
                ramblerGlyphPaint.strokeWidth = 2.4f * d * k
                val cx = b.centerX(); val cy = b.centerY()
                val p = android.graphics.Path().apply {
                    moveTo(cx - 6.8f * d * k, cy + 0.4f * d * k)
                    lineTo(cx - 1.6f * d * k, cy + 5.6f * d * k)
                    lineTo(cx + 7.4f * d * k, cy - 5.2f * d * k)
                }
                canvas.drawPath(p, ramblerGlyphPaint)
            } else {
                val pressed = pressedKey === l.dictationKeyDefinition
                drawIcon(canvas, if (l.micIsTools) "ic_more_vert" else if (l.micIsTranslate) "ic_translate" else "ic_dictation", b.centerX(), b.centerY(), 26f * d * k, if (pressed) t.textSecondary else t.bottomIcon)
            }
        }
        if (!l.layoutMenuButtonBounds.isEmpty) {
            val b = l.layoutMenuButtonBounds
            drawIcon(canvas, "ic_more", b.centerX(), b.centerY(), 26f * d, t.bottomIcon)
        }
    }

    // ---------------------------------------------------------------- touch

    /**
     * The key's long-press choices plus the user's own (Customize Keys › Long-Press
     * Characters), e.g. "€£¥" on e: built-in accents first, then theirs.
     */
    private fun withCustomAccents(key: KeyDefinition): KeyDefinition =
        Popups.orderPopup(key, preferences.customLongPress[org.iosclone.keyboard.theme.KeyIds.idFor(key)].orEmpty(), preferences.popupOrder)

    object Popups {
        /**
         * A key's hold popup in the order picked in Settings › Popup Order: "hint" (the
         * number / symbol hint first, then accents, then yours: as before), "accents"
         * (accents first, the hint after) or "mine" (your characters first).
         */
        fun orderPopup(key: KeyDefinition, extra: String, order: String): KeyDefinition {
            if (key.keyType != KeyType.CHARACTER) return key
            val mine = extra.codePoints().toArray().map { String(Character.toChars(it)) }.filter { it.isNotBlank() }
            if (mine.isEmpty() && order == "hint") return key
            val hint = key.secondaryLabel?.takeIf { key.accents.firstOrNull() == it }
            val accents = key.accents.let { if (hint != null) it.drop(1) else it }.ifEmpty { listOf(key.label) }
            val parts = when (order) {
                "accents" -> listOf(accents, listOfNotNull(hint), mine)
                "mine" -> listOf(mine, listOfNotNull(hint), accents)
                else -> listOf(listOfNotNull(hint), accents, mine)
            }
            val all = parts.flatten().distinct()
            // The hint stays the default pick only while it's first.
            return key.copy(accents = all)
        }
    }

    private fun onLongPress() {
        val key = pressedKey?.let { withCustomAccents(it) } ?: return
        val l = layout ?: return
        when {
            key.keyType == KeyType.SPACE && preferences.spacebarTrackpadEnabled -> {
                isTrackpadMode = true
                trackpadLastX = downX; trackpadLastY = downY
                trackpadDx = 0f; trackpadDy = 0f
                popupOverlay?.hideMagnifier()
                longPressHaptic()
                actionListener?.onTrackpadStateChanged(true)
                invalidate()
            }
            key.keyType == KeyType.GLOBE || key.keyType == KeyType.EMOJI -> {
                longPressHaptic()
                val anchor = RectF(key.bounds)
                pressedKey = null
                invalidate()
                actionListener?.onGlobeLongPress(anchor)
            }
            key.accents.size > 1 -> {
                val items = key.accents
                accentItems = items
                accentBaseIndex = items.indexOf(key.label).let { if (it < 0) 0 else it }
                // Long-press numbers: the number is picked unless the finger slides.
                if (key.secondaryLabel != null && items.firstOrNull() == key.secondaryLabel) accentBaseIndex = 0
                // Popup Order "Yours first": your first character is the default pick.
                if (preferences.popupOrder == "mine" && !preferences.customLongPress[org.iosclone.keyboard.theme.KeyIds.idFor(key)].isNullOrEmpty()) accentBaseIndex = 0
                accentSelected = accentBaseIndex
                accentStartX = downX
                popupOverlay?.hideMagnifier()
                longPressHaptic()
                actionListener?.onAccentBar(items, accentSelected)
                invalidate()
            }
            key.accents.size == 1 -> {
                // Single alternative (e.g. "0" -> "°"): show it as a one-item bar.
                accentItems = listOf(key.label) + key.accents
                accentBaseIndex = 0; accentSelected = 1
                accentStartX = downX
                popupOverlay?.hideMagnifier()
                longPressHaptic()
                actionListener?.onAccentBar(accentItems, accentSelected)
            }
            else -> Unit
        }
        if (l.rows.isEmpty()) return
    }

    private fun endAccentBar() {
        if (accentItems != null) {
            accentItems = null
            actionListener?.onAccentBar(null, -1)
        }
    }

    private fun pressKey(key: KeyDefinition?) {
        pressedKey = key
        if (key == null) { popupOverlay?.hideMagnifier(); return }
        if (previewMode) return
        playFeedback(soundFor(key))
        if (key.keyType == KeyType.DELETE) {
            popupOverlay?.hideMagnifier()
            backspaceRepeatCount = 0
            deleteSwipeWords = -1
            // With swipe-to-delete on, a tap deletes on release (a drag may become a word swipe).
            if (!preferences.swipeToDeleteWords) actionListener?.onDelete()
            mainHandler.postDelayed(backspaceRepeatRunnable, 450L)
        } else {
            if (letterPreviewOn() && key.keyType == KeyType.CHARACTER) {
                popupOverlay?.showMagnifier(key, this) ?: magnifierPopup.onKeyDown(key)
            } else {
                popupOverlay?.hideMagnifier()
            }
            // Settings › Typing › Long-Press Delay (the space bar's trackpad is a touch quicker).
            val hold = preferences.longPressDelayMs.toLong()
            val delay = if (key.keyType == KeyType.SPACE) (hold - 50L).coerceAtLeast(200L) else hold
            mainHandler.postDelayed(longPressRunnable, delay)
        }
    }

    /** The finger being tracked; other fingers either already typed their key or are ignored. */
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    /** The tracked finger already typed its key (another finger came down / lifted first). */
    private var pointerDone = false

    /**
     * Multi-touch like iOS: fast two-thumb typing puts the next finger down before the last
     * one lifts. The new finger types the previous key straight away and becomes the one
     * tracked. (Ignoring it used to lose letters, and when the first finger lifted Android
     * made the second one "pointer 0", which looked like a long slide and started a glide.)
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (previewMode && onKeySwap != null) return dragEdit(event)
        fun single(action: Int, index: Int): Boolean {
            val ev = MotionEvent.obtain(event.downTime, event.eventTime, action, event.getX(index), event.getY(index), event.metaState)
            return try { onSingleTouch(ev) } finally { ev.recycle() }
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0); pointerDone = false
                return single(MotionEvent.ACTION_DOWN, 0)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Trackpad + a second finger held on the keys: select text (iOS).
                if (isTrackpadMode && !isTrackpadSelecting) {
                    isTrackpadSelecting = true
                    longPressHaptic()
                    actionListener?.onTrackpadSelecting(true)
                    return true
                }
                // A glide, the trackpad, the accent bar or a delete swipe keep their finger.
                if (isGliding || isTrackpadMode || accentItems != null || deleteSwipeWords > 0) return true
                val active = event.findPointerIndex(activePointerId)
                if (active >= 0 && !pointerDone) single(MotionEvent.ACTION_UP, active)
                activePointerId = event.getPointerId(event.actionIndex); pointerDone = false
                return single(MotionEvent.ACTION_DOWN, event.actionIndex)
            }
            MotionEvent.ACTION_MOVE -> {
                if (pointerDone) return true
                val i = event.findPointerIndex(activePointerId)
                return if (i >= 0) single(MotionEvent.ACTION_MOVE, i) else true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // The resting finger lifts: the selection stays, moving goes back to the caret.
                if (isTrackpadSelecting && event.getPointerId(event.actionIndex) != activePointerId) {
                    isTrackpadSelecting = false
                    actionListener?.onTrackpadSelecting(false)
                    return true
                }
                if (event.getPointerId(event.actionIndex) == activePointerId && !pointerDone) {
                    single(MotionEvent.ACTION_UP, event.actionIndex)
                    pointerDone = true
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val mine = event.getPointerId(event.actionIndex) == activePointerId && !pointerDone
                activePointerId = MotionEvent.INVALID_POINTER_ID; pointerDone = false
                return if (mine) single(MotionEvent.ACTION_UP, event.actionIndex) else true
            }
            else -> return onSingleTouch(event)
        }
    }

    private fun onSingleTouch(event: MotionEvent): Boolean {
        val l = layout ?: return false
        val x = event.x
        val y = event.y
        val d = density

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y
                isGliding = false
                gestureTrailRenderer.clear()
                gestureStrokePoints.clear()
                gestureStrokePoints.add(org.iosclone.keyboard.gesture.GesturePoint(x, y, System.currentTimeMillis()))
                mainHandler.removeCallbacks(backspaceRepeatRunnable)
                mainHandler.removeCallbacks(longPressRunnable)

                // Tapping the empty side of a one-handed keyboard re-centres it (iOS).
                if (!previewMode && l.oneHandedMode != OneHandedMode.NORMAL && l.oneHandedSideButtonBounds.contains(x, y)) {
                    playFeedback(SoundType.STANDARD)
                    actionListener?.onOneHandedModeChange(OneHandedMode.NORMAL)
                    return true
                }
                pressKey(l.findKeyAt(x, y))
                downKey = pressedKey
                downAt = android.os.SystemClock.uptimeMillis()
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (isTrackpadMode) {
                    trackpadDx += x - trackpadLastX
                    trackpadDy += y - trackpadLastY
                    trackpadLastX = x; trackpadLastY = y
                    val stepX = 9f * d
                    val stepY = 22f * d
                    if (abs(trackpadDx) >= stepX) {
                        val steps = (trackpadDx / stepX).toInt()
                        actionListener?.onCursorMoved(steps)
                        trackpadDx -= steps * stepX
                    }
                    if (abs(trackpadDy) >= stepY) {
                        val lines = (trackpadDy / stepY).toInt()
                        actionListener?.onCursorMovedVertical(lines)
                        trackpadDy -= lines * stepY
                    }
                    return true
                }

                val items = accentItems
                if (items != null) {
                    // The letter drawn under the finger wins (the bar is spread across the
                    // prediction bar, not centred on the key). Until the finger really moves,
                    // the pressed letter stays selected.
                    val moved = abs(x - accentStartX) > 10f * d
                    val under = if (moved) actionListener?.accentIndexAt(event.rawX) else null
                    val idx = under
                        ?: if (!moved) accentSelected
                        else (accentBaseIndex + ((x - accentStartX) / (30f * d)).roundToInt()).coerceIn(0, items.lastIndex)
                    if (idx != accentSelected) {
                        accentSelected = idx
                        playFeedback(SoundType.STANDARD, soundToo = false)
                        actionListener?.onAccentBar(items, idx)
                    }
                    return true
                }

                if (previewMode) return true

                // Drag left from ⌫: select whole words to delete (release deletes them).
                val pk = pressedKey
                if (pk?.keyType == KeyType.DELETE && preferences.swipeToDeleteWords && backspaceRepeatCount == 0 &&
                    (deleteSwipeWords >= 0 || downX - x > 16f * d)) {
                    mainHandler.removeCallbacks(backspaceRepeatRunnable)
                    val pulled = downX - x
                    val words = if (pulled < 16f * d) 0 else ((pulled - 16f * d) / (24f * d)).toInt() + 1
                    if (words != deleteSwipeWords) {
                        deleteSwipeWords = words
                        playFeedback(SoundType.STANDARD, soundToo = false)
                        actionListener?.onDeleteSwipe(words)
                    }
                    return true
                }
                // Swipe along the space bar: move the cursor straight away.
                if (pk?.keyType == KeyType.SPACE && preferences.spaceSwipeCursor && preferences.spacebarTrackpadEnabled &&
                    abs(x - downX) > 14f * d && abs(x - downX) > abs(y - downY)) {
                    mainHandler.removeCallbacks(longPressRunnable)
                    onLongPress()
                    return true
                }

                if (isGliding) {
                    gestureStrokePoints.add(org.iosclone.keyboard.gesture.GesturePoint(x, y, System.currentTimeMillis()))
                    gestureTrailRenderer.addPoint(x, y)
                    invalidate()
                    return true
                }

                // A glide is a deliberate drag: about a key's width, onto another key. (A thumb
                // rolling a little while tapping used to start one after half a key.)
                val dist = kotlin.math.hypot(x - downX, y - downY)
                val p = pressedKey
                val keyW = p?.bounds?.width() ?: (32f * d)
                if (dist > maxOf(keyW * 0.85f, 26f * d) && preferences.gestureTypingEnabled && p != null && p.keyType == KeyType.CHARACTER &&
                    p.label.length == 1 && p.label[0].isLetter() && l.findKeyAt(x, y).let { it != null && it !== p }
                ) {
                    isGliding = true
                    popupOverlay?.hideMagnifier()
                    mainHandler.removeCallbacks(longPressRunnable)
                    gestureTrailRenderer.addPoint(downX, downY)
                    gestureTrailRenderer.addPoint(x, y)
                    gestureStrokePoints.add(org.iosclone.keyboard.gesture.GesturePoint(x, y, System.currentTimeMillis()))
                    invalidate()
                    return true
                }

                // A press that started on ⌫ stays on ⌫ (never slides onto a letter).
                if (pk?.keyType == KeyType.DELETE) return true
                // Sliding to another key (iOS commits the key under the finger on release)
                val key = l.findKeyAt(x, y)
                if (key !== pressedKey) {
                    mainHandler.removeCallbacks(longPressRunnable)
                    mainHandler.removeCallbacks(backspaceRepeatRunnable)
                    pressedKey = key
                    if (key != null && key.keyType == KeyType.CHARACTER && letterPreviewOn()) {
                        popupOverlay?.showMagnifier(key, this) ?: magnifierPopup.onKeyDown(key)
                    } else {
                        popupOverlay?.hideMagnifier()
                    }
                    // Holding the key slid onto still opens its accents / number (Character Preview or not).
                    if (key != null && key.keyType == KeyType.CHARACTER) mainHandler.postDelayed(longPressRunnable, preferences.longPressDelayMs.toLong())
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                mainHandler.removeCallbacks(longPressRunnable)
                mainHandler.removeCallbacks(backspaceRepeatRunnable)
                popupOverlay?.hideMagnifier()

                if (isTrackpadMode) {
                    isTrackpadMode = false
                    if (isTrackpadSelecting) { isTrackpadSelecting = false; actionListener?.onTrackpadSelecting(false) }
                    pressedKey = null
                    actionListener?.onTrackpadStateChanged(false)
                    invalidate()
                    return true
                }

                if (deleteSwipeWords >= 0) {
                    actionListener?.onDeleteSwipeEnd(deleteSwipeWords > 0)
                    deleteSwipeWords = -1
                    pressedKey = null
                    invalidate()
                    return true
                }

                val items = accentItems
                if (items != null) {
                    val chosen = items.getOrNull(accentSelected)
                    endAccentBar()
                    if (chosen != null) actionListener?.onText(chosen)
                    pressedKey = null
                    invalidate()
                    return true
                }

                if (isGliding) {
                    isGliding = false
                    // A quick, short flick is a tap that slid, not a word: type the key it started on.
                    val pts = gestureStrokePoints
                    var length = 0f
                    for (i in 1 until pts.size) length += kotlin.math.hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
                    length += if (pts.isNotEmpty()) kotlin.math.hypot(pts[0].x - downX, pts[0].y - downY) else 0f
                    val start = pressedKey
                    val keyW = start?.bounds?.width() ?: (32f * density)
                    val ms = if (pts.size >= 2) pts.last().timestamp - pts.first().timestamp else 0L
                    if (start != null && length < keyW * 1.6f && ms < 220) {
                        gestureStrokePoints.clear(); gestureTrailRenderer.clear()
                        pressedKey = null
                        dispatchKeyAction(start, downX, downY)
                        invalidate()
                        return true
                    }
                    val candidates = decodeGlide(l)
                    if (candidates.isNotEmpty()) actionListener?.onGlideTypingCompleted(candidates)
                    gestureStrokePoints.clear()
                    gestureTrailRenderer.clear()
                    pressedKey = null
                    invalidate()
                    return true
                }

                var key = pressedKey
                // A quick tap whose finger rolled a little onto the next key types the key it
                // landed on (fast typing); a slower, deliberate slide still picks the new key.
                val dk = downKey
                if (dk != null && key !== dk && key?.keyType == KeyType.CHARACTER && dk.keyType == KeyType.CHARACTER &&
                    android.os.SystemClock.uptimeMillis() - downAt < 220 &&
                    kotlin.math.hypot(x - downX, y - downY) < dk.bounds.width() * 0.9f) key = dk
                pressedKey = null
                if (key != null) {
                    if (previewMode) onKeyPicked?.invoke(key)
                    else if (key.keyType != KeyType.DELETE) dispatchKeyAction(key, x, y)
                    else if (preferences.swipeToDeleteWords && backspaceRepeatCount == 0) actionListener?.onDelete()
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelPendingTouchWork()
                gestureStrokePoints.clear()
                gestureTrailRenderer.clear()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** Shape decoder on letter pages; the simple key-sequence matcher for numbers/symbols. */
    private fun decodeGlide(l: KeyboardLayout): List<String> {
        val decoder = actionListener?.getGlideDecoder()
        val letters = l.mode == KeyboardMode.LOWERCASE || l.mode == KeyboardMode.UPPERCASE || l.mode == KeyboardMode.CAPS_LOCK
        if (decoder != null && letters && gestureStrokePoints.size >= 2) {
            val keyWidth = l.rows.flatten().firstOrNull { it.keyType == KeyType.CHARACTER && it.label.length == 1 && it.label[0].isLetter() }
                ?.bounds?.width() ?: (32f * density)
            val xs = FloatArray(gestureStrokePoints.size) { gestureStrokePoints[it].x }
            val ys = FloatArray(gestureStrokePoints.size) { gestureStrokePoints[it].y }
            val result = decoder.decode(xs, ys, l.keyMatrix, keyWidth, context = actionListener?.getGlideContext())
            if (result.isNotEmpty()) return result
        }
        return gestureMatcher.match(gestureStrokePoints, l, actionListener?.getDictionaryTrie())
    }

    private fun dispatchKeyAction(key: KeyDefinition, touchX: Float, touchY: Float) {
        val l = layout
        when (key.keyType) {
            KeyType.CHARACTER -> actionListener?.onText(key.label, touchX, touchY)
            KeyType.SHIFT -> actionListener?.onShiftToggle()
            KeyType.SWITCH_NUMERIC -> actionListener?.onModeChange(KeyboardMode.NUMERIC)
            KeyType.SWITCH_ALPHA -> actionListener?.onModeChange(KeyboardMode.LOWERCASE)
            KeyType.SWITCH_SYMBOL -> actionListener?.onModeChange(KeyboardMode.SYMBOL)
            KeyType.GLOBE -> actionListener?.onLanguageSwitch()
            KeyType.EMOJI -> actionListener?.onEmojiPickerRequested()
            KeyType.LAYOUT_MENU -> actionListener?.onLayoutMenuRequested(RectF(l?.layoutMenuButtonBounds ?: key.bounds))
            else -> actionListener?.onKey(key)
        }
    }

    private fun soundFor(key: KeyDefinition) = when (key.keyType) {
        KeyType.DELETE -> SoundType.DELETE
        KeyType.RETURN, KeyType.SPACE -> SoundType.RETURN_SPACE
        else -> SoundType.STANDARD
    }

    private fun playFeedback(type: SoundType, soundToo: Boolean = true) {
        if (previewMode) return
        if (soundToo) audioHapticFeedback?.playKeystrokeSound(type, preferences.soundEnabled, preferences.soundVolume, this)
        audioHapticFeedback?.performHapticFeedback(type, preferences.hapticsEnabled, preferences.hapticsIntensity, this)
    }

    private fun longPressHaptic() {
        if (!previewMode) audioHapticFeedback?.performLongPressHaptic(preferences.hapticsEnabled, preferences.hapticsIntensity, this)
    }
}
