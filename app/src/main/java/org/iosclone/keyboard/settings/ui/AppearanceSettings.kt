package org.iosclone.keyboard.settings.ui

import androidx.lifecycle.repeatOnLifecycle
import android.content.Intent
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.layout.KeyboardLayoutFactory
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.layout.LanguageLayout
import org.iosclone.keyboard.service.LiquidGlassPanelDrawable
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.settings.KeyCustomizationActivity
import org.iosclone.keyboard.theme.AppearanceConfig
import org.iosclone.keyboard.theme.KeyboardTheme
import org.iosclone.keyboard.theme.ThemeEngine
import org.iosclone.keyboard.theme.ThemePreset
import org.iosclone.keyboard.view.IOSKeyboardView

/** Swatches offered for tints and label colours. */
val TintPalette = listOf(
    0xFF007AFF, 0xFF5AC8FA, 0xFF34C759, 0xFF30D158, 0xFFFFCC00, 0xFFFF9500,
    0xFFFF3B30, 0xFFFF2D55, 0xFFAF52DE, 0xFF5856D6, 0xFF8E8E93, 0xFF1C1C1E, 0xFFFFFFFF
).map { it.toInt() }

/**
 * Live keyboard preview (the real key renderer, not a picture). In [pickMode] a tap
 * selects a key for the per-key editor instead of typing.
 */
/** View tag key for the arrangement the preview last drew. */
private val R_ROWS = "preview_rows".hashCode() or 0x7F000000

@Composable
fun KeyboardPreview(
    prefs: KeyboardPreferences,
    config: AppearanceConfig,
    selectedKeyId: String? = null,
    pickMode: Boolean = false,
    /** Changes whenever a size / position setting changes, so the preview redraws. */
    sizeKey: Any? = null,
    onKeyPicked: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val themes = KeyboardTheme(context)
    // Settings outside AppearanceConfig (background picture, space bar text, side padding).
    val tick = PreviewTick.value
    val theme = ThemeEngine.finish(ThemeEngine.apply(themes.resolveBase(prefs.themeMode), config), config, prefs.blueAccents)
    AndroidView(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(26.dp)),
        factory = { ctx ->
            val d = ctx.resources.displayMetrics.density
            val panel = LiquidGlassPanelDrawable(d)
            FrameLayout(ctx).apply {
                background = panel
                tag = panel
                val kv = IOSKeyboardView(ctx).apply {
                    previewMode = true
                    preferences = prefs
                    layout = KeyboardLayoutFactory.createLayout(LanguageLayout.QWERTY, KeyboardMode.LOWERCASE).apply {
                        barLeftKey = KeyType.EMOJI
                        barShowsMic = prefs.dictationEnabled
                    }
                }
                addView(kv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            }
        },
        update = { frame ->
            val panel = frame.tag as LiquidGlassPanelDrawable
            panel.fillColor = theme.keyboardBackground
            panel.highlightColor = theme.panelHighlight
            // Background picture and dimming, as the keyboard draws them (portrait).
            tick.hashCode()
            panel.image = org.iosclone.keyboard.theme.KeyboardBackgrounds.bitmap(frame.context, false)
            panel.imageScrim = org.iosclone.keyboard.theme.ColorMath.withAlpha(
                if (theme.isDark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt(), prefs.backgroundDim * 255 / 100)
            val kv = frame.getChildAt(0) as IOSKeyboardView
            kv.applyTheme(theme)
            kv.appearance = config
            kv.layout?.let { if (it.originalKeySize != prefs.originalKeySize) { it.originalKeySize = prefs.originalKeySize; kv.requestLayout(); kv.invalidate() } }
            kv.highlightedKeyId = selectedKeyId
            kv.onKeyPicked = if (pickMode) { k -> onKeyPicked(org.iosclone.keyboard.theme.KeyIds.idFor(k)) } else null
            // Mirror the Size & Position settings (read sizeKey so Compose re-runs this block).
            sizeKey.hashCode()
            // The key font (built-in or imported) as the keyboard draws it.
            org.iosclone.keyboard.view.Motion.fontDir = org.iosclone.keyboard.settings.CustomFonts.dir(frame.context)
            org.iosclone.keyboard.view.Motion.apply(prefs.animationSpeed, prefs.keyFont)
            kv.invalidate()
            // Your own arrangement from the Layout Editor (English keyboard), as the keyboard shows it.
            val rows = prefs.customLetterRows(LanguageLayout.QWERTY)?.takeIf { KeyboardLayoutFactory.isValidArrangement(LanguageLayout.QWERTY, it) }
            // The bottom row as the keyboard builds it: keys below or in the row, or the ⋮ Tools key.
            val below = prefs.keysBelowKeyboard
            val tools = prefs.toolsKey && !below
            val spec = listOf(rows, below, tools, prefs.emojiKeyInRow)
            if (frame.getTag(R_ROWS) != spec) {
                frame.setTag(R_ROWS, spec)
                kv.layout = KeyboardLayoutFactory.createLayout(LanguageLayout.QWERTY, KeyboardMode.LOWERCASE, customRows = rows,
                    emojiInRow = !tools && (prefs.emojiKeyInRow || !below), dictationInRow = tools || (!below && prefs.dictationEnabled)).apply {
                    barLeftKey = if (!below) null else if (prefs.emojiKeyInRow) null else KeyType.EMOJI
                    micIsTools = tools
                    if (!below) barHeightDp = 0f
                    originalKeySize = prefs.originalKeySize
                }
            }
            kv.layout?.let { l ->
                l.widthFraction = prefs.keyboardWidthPercent / 100f
                l.horizontalBias = prefs.keyboardHorizontalBias / 100f
                l.oneHandedMode = prefs.oneHandedMode
                l.barShowsMic = prefs.dictationEnabled && prefs.keysBelowKeyboard
                l.spaceText = prefs.spaceBarText.takeIf { it.isNotBlank() }
                l.extraSideDp = prefs.sidePaddingDp.toFloat()
                kv.layout = l
            }
            kv.refreshSize()
        }
    )
}

/** Bump to redraw the Settings previews after a setting they show but don't observe changed. */
object PreviewTick {
    private val state = androidx.compose.runtime.mutableIntStateOf(0)
    val value: Int get() = state.intValue
    fun bump() { state.intValue++ }
}

@Composable
fun ColorSwatches(selected: Int?, allowNone: Boolean = false, onPick: (Int?) -> Unit) {
    val dark = isSystemInDarkTheme()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (allowNone) {
            val sel = selected == null
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7))
                    .border(if (sel) 2.5.dp else 1.dp, if (sel) glassAccent(isSystemInDarkTheme()) else Color(0x33000000), CircleShape)
                    .clickable { onPick(null) },
                contentAlignment = Alignment.Center
            ) { Text("∅", fontSize = 15.sp, color = if (dark) IOSDarkTextSecondary else IOSLightTextSecondary) }
        }
        for (c in TintPalette) {
            val sel = selected == c
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(c))
                    .border(if (sel) 3.dp else 1.dp, if (sel) glassAccent(isSystemInDarkTheme()) else Color(0x22000000), CircleShape)
                    .clickable { onPick(c) }
            )
        }
    }
}

@Composable
fun PresetPicker(selected: ThemePreset, dynamic: Pair<Int, Int> = 0 to 0, onPick: (ThemePreset) -> Unit) {
    val dark = isSystemInDarkTheme()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Material You only where the phone has wallpaper colours (Android 12+).
        for (p in ThemePreset.entries.filter { it != ThemePreset.DYNAMIC || dynamic.first != 0 }) {
            val sel = p == selected
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onPick(p) }) {
                val brush = when (p) {
                    ThemePreset.STOCK -> Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFD1D3D9)))
                    ThemePreset.CUSTOM -> Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red))
                    ThemePreset.DYNAMIC -> Brush.linearGradient(listOf(Color(dynamic.first), Color(dynamic.second)))
                    else -> Brush.linearGradient(listOf(Color(p.keyTint), Color(p.panelTint)))
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(brush)
                        .border(if (sel) 3.dp else 1.dp, if (sel) glassAccent(isSystemInDarkTheme()) else Color(0x22000000), RoundedCornerShape(14.dp))
                )
                Text(
                    p.title, fontSize = 12.sp,
                    color = if (sel) glassAccent(isSystemInDarkTheme()) else if (dark) IOSDarkTextSecondary else IOSLightTextSecondary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

/** "Keyboard Style" group of the main settings screen. */
@Composable
fun KeyboardStyleSection(prefs: KeyboardPreferences, config: AppearanceConfig, onChange: (AppearanceConfig) -> Unit) {
    val context = LocalContext.current
    IOSSectionHeader(title = "Keyboard Style")
    KeyboardPreview(prefs, config)
    androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
    IOSGroupedCard {
        IOSSettingsToggleRow(
            title = "Liquid Glass",
            subtitle = if (config.glassBackground) "See-through, blurred glass like iOS 26" else "Off: solid keyboard background",
            checked = config.glassBackground,
            onCheckedChange = { onChange(config.copy(glassBackground = it)) },
            showDivider = true
        )
        if (config.glassBackground) {
            IOSSettingsSliderRow(
                title = "Glass Transparency",
                value = config.glassTransparency * 100f,
                valueRange = 0f..100f,
                onValueChange = { onChange(config.copy(glassTransparency = it / 100f)) },
                valueDisplay = "${(config.glassTransparency * 100).toInt()}%"
            )
            Text("Glass Tint", fontSize = 13.sp, color = IOSLightTextSecondary, modifier = Modifier.padding(start = 16.dp, top = 6.dp))
            ColorSwatches(config.glassTint.takeIf { it != 0 }, allowNone = true) { c -> onChange(config.copy(glassTint = c ?: 0)) }
            if (config.glassTint != 0) {
                IOSSettingsSliderRow(
                    title = "Tint Strength",
                    value = config.glassTintStrength * 100f,
                    valueRange = 5f..90f,
                    onValueChange = { onChange(config.copy(glassTintStrength = it / 100f)) },
                    valueDisplay = "${(config.glassTintStrength * 100).toInt()}%"
                )
            }
            IOSSettingsToggleRow(
                title = "Blur Behind Keyboard",
                subtitle = if (android.os.Build.VERSION.SDK_INT >= 31) "Frosts the app behind the glass (Android 12+). Turn off to save a little battery."
                else "Needs Android 12 or newer; the glass stays frosted instead",
                checked = config.glassBlur,
                onCheckedChange = { onChange(config.copy(glassBlur = it)) }
            )
            if (config.glassBlur) {
                var overlayBlur by remember { mutableStateOf(prefs.overlayBlurInsets) }
                var excludedPkgs by remember { mutableStateOf(prefs.overlayBlurExcludedPackages) }
                var showExcludedDialog by remember { mutableStateOf(false) }
                IOSSettingsToggleRow(
                    title = "Blur Over App Content",
                    subtitle = "Search bars stay blurred; chat and terminal boxes keep default insets",
                    checked = overlayBlur,
                    onCheckedChange = {
                        overlayBlur = it
                        prefs.overlayBlurInsets = it
                    }
                )
                if (overlayBlur) {
                    IOSSettingsActionRow(
                        title = "Blur-Excluded Apps",
                        subtitle = "Keep default insets in selected apps (except search bars)",
                        trailingText = if (excludedPkgs.isEmpty()) null else "${excludedPkgs.size}",
                        onClick = { showExcludedDialog = true }
                    )
                }
                if (showExcludedDialog) {
                    val darkDialog = isSystemInDarkTheme()
                    val cardBg = if (darkDialog) Color(0xFF1C1C1E) else Color(0xFFFFFFFF)
                    val titleColor = if (darkDialog) Color(0xFFFFFFFF) else Color(0xFF000000)
                    var draft by remember { mutableStateOf(excludedPkgs.joinToString(", ")) }
                    androidx.compose.ui.window.Dialog(onDismissRequest = { showExcludedDialog = false }) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardBg)
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Blur-Excluded Apps", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = titleColor)
                            Text("Keep default insets in selected apps (except search bars)", fontSize = 13.sp, color = IOSLightTextSecondary)
                            AndroidView(
                                modifier = Modifier.fillMaxWidth(),
                                factory = { ctx ->
                                    android.widget.EditText(ctx).apply {
                                        setText(draft)
                                        hint = "com.whatsapp, com.termux"
                                        isSingleLine = false
                                        setTextColor(if (darkDialog) android.graphics.Color.WHITE else android.graphics.Color.BLACK)
                                        addTextChangedListener(object : android.text.TextWatcher {
                                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                                            override fun afterTextChanged(s: android.text.Editable?) {
                                                draft = s?.toString() ?: ""
                                            }
                                        })
                                    }
                                }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Text(
                                    "Cancel",
                                    fontSize = 15.sp,
                                    color = IOSLightTextSecondary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showExcludedDialog = false }
                                        .padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                                Text(
                                    "Save",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF007AFF),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            val cleaned = draft.split(',')
                                                .map { it.trim() }
                                                .filter { it.isNotEmpty() }
                                                .toSet()
                                            prefs.overlayBlurExcludedPackages = cleaned
                                            excludedPkgs = cleaned
                                            showExcludedDialog = false
                                        }
                                        .padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
                BlurStatusLine()
            }
        }
        IOSSettingsToggleRow(
            title = "Custom Look",
            subtitle = if (config.customEnabled) "Themes, tints and per-key styles are on"
            else "Off: the keyboard looks exactly like iOS",
            checked = config.customEnabled,
            onCheckedChange = { onChange(config.copy(customEnabled = it, preset = if (it && config.preset == ThemePreset.STOCK) ThemePreset.OCEAN else config.preset)) },
            showDivider = config.customEnabled
        )
        if (config.customEnabled) {
            Text("Theme", fontSize = 13.sp, color = IOSLightTextSecondary, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
            PresetPicker(config.preset, config.dynamicKey to config.dynamicPanel) { onChange(config.copy(preset = it)) }
            if (config.preset == ThemePreset.CUSTOM) {
                Text("Key Tint", fontSize = 13.sp, color = IOSLightTextSecondary, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                ColorSwatches(config.keyTint) { c -> c?.let { onChange(config.copy(keyTint = it)) } }
                IOSSettingsSliderRow(
                    title = "Key Tint Strength",
                    value = config.keyTintStrength * 100f,
                    valueRange = 0f..90f,
                    onValueChange = { onChange(config.copy(keyTintStrength = it / 100f)) },
                    valueDisplay = "${(config.keyTintStrength * 100).toInt()}%"
                )
                Text("Background Tint", fontSize = 13.sp, color = IOSLightTextSecondary, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                ColorSwatches(config.panelTint) { c -> c?.let { onChange(config.copy(panelTint = it)) } }
                IOSSettingsSliderRow(
                    title = "Background Tint Strength",
                    value = config.panelTintStrength * 100f,
                    valueRange = 0f..90f,
                    onValueChange = { onChange(config.copy(panelTintStrength = it / 100f)) },
                    valueDisplay = "${(config.panelTintStrength * 100).toInt()}%"
                )
            }
            IOSSettingsToggleRow(
                title = "Liquid Glass Keys",
                subtitle = "Glossy sheen and light rim on every key",
                checked = config.glassKeys,
                onCheckedChange = { onChange(config.copy(glassKeys = it)) }
            )
            IOSSettingsActionRow(
                title = "Customize Individual Keys",
                subtitle = "Tint, label colour or your own PNG on any key",
                trailingText = if (config.perKey.isEmpty()) null else "${config.perKey.size}",
                onClick = { context.startActivity(Intent(context, KeyCustomizationActivity::class.java)) },
                showDivider = false
            )
        }
    }
}

/** iOS-style list with checkmarks (several can be on) and a Done button. */
@Composable
fun IOSMultiSelectSheet(title: String, options: List<String>, selected: Set<Int>, onDone: (Set<Int>) -> Unit) = CompactDialogText {
    val dark = isSystemInDarkTheme()
    var picked by remember { mutableStateOf(selected) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .tapOutsideToClose { onDone(picked) },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .systemBarsPadding()
                .padding(8.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (dark) IOSDarkCardBackground else IOSLightCardBackground)
                .keepTapsInside()
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    color = if (dark) IOSDarkText else IOSLightText, modifier = Modifier.weight(1f))
                Text("Done", fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    color = glassAccent(dark), modifier = Modifier.clickable { onDone(picked) })
            }
            Column(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.6f).dp).verticalScroll(rememberScrollState())) {
                options.forEachIndexed { i, name ->
                    val on = i in picked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { picked = if (on) picked - i else picked + i }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(name, fontSize = 16.sp, color = if (dark) IOSDarkText else IOSLightText, modifier = Modifier.weight(1f))
                        if (on) Text("✓", fontSize = 18.sp, color = glassAccent(dark))
                    }
                }
            }
        }
    }
}


/**
 * Whether the blur really works on this phone right now, in plain words, so a see-through
 * keyboard is never a mystery: Android (or the phone maker) can switch window blur off.
 */
@Composable
private fun BlurStatusLine() {
    val context = LocalContext.current
    var status by remember { mutableStateOf(blurStatusNow(context)) }
    var detail by remember { mutableStateOf("") }
    // Only while the screen is showing (no polling in the background).
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) {
                status = blurStatusNow(context)
                detail = org.iosclone.keyboard.service.IOSInputMethodService.running?.get()?.blurDebug ?: ""
                kotlinx.coroutines.delay(1000)
            }
        }
    }
    val (dot, text) = when (status) {
        org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.WORKING ->
            Color(0xFF34C759) to "Blur is on behind the keyboard."
        org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.WAITING ->
            Color(0xFFFF9F0A) to "Open the keyboard to check blur. Until it starts, the glass stays frosted."
        org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.OFF_BY_ANDROID ->
            Color(0xFFFF453A) to "Android has blur turned off right now, so the glass is frosted instead. Usually it's Power Saving, Reduce Transparency / Reduce Blur in Accessibility, or \"Allow window-level blurs\" in Developer options. Some phones don't allow it at all."
        org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.UNSUPPORTED ->
            Color(0xFF8E8E93) to "Blur needs Android 12 or newer. The glass stays frosted."
        org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.OFF_IN_SETTINGS ->
            Color(0xFF8E8E93) to "Blur is off."
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(dot))
        Column(Modifier.padding(start = 8.dp)) {
            Text(text, fontSize = 13.sp, color = IOSLightTextSecondary)
            if (status == org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.WAITING && detail.isNotEmpty())
                Text("Details: $detail", fontSize = 11.sp, color = IOSLightTextSecondary.copy(alpha = 0.7f))
        }
    }
}

private fun blurStatusNow(context: android.content.Context): org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus {
    if (android.os.Build.VERSION.SDK_INT < 31) return org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.UNSUPPORTED
    // The keyboard knows best what it's doing (HyperOS can report cross-window blur as off to
    // this screen while the keyboard is blurring fine).
    org.iosclone.keyboard.service.IOSInputMethodService.running?.get()?.blurStatus()?.let { st ->
        if (st == org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.WORKING ||
            st == org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.OFF_IN_SETTINGS) return st
    }
    val wm = context.getSystemService(android.view.WindowManager::class.java)
    val allowed = try { wm?.isCrossWindowBlurEnabled == true } catch (_: Throwable) { false }
    if (!allowed) return org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.OFF_BY_ANDROID
    val ime = org.iosclone.keyboard.service.IOSInputMethodService.running?.get() ?: return org.iosclone.keyboard.service.IOSInputMethodService.BlurStatus.WAITING
    return ime.blurStatus()
}
