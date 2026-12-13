package org.iosclone.keyboard.settings

import android.content.Context
import android.content.SharedPreferences
import org.iosclone.keyboard.layout.LanguageLayout
import org.iosclone.keyboard.theme.ThemeMode

class KeyboardPreferences(context: Context) {

    companion object {
        private val RETIRED_MODELS = setOf("gemini-2.0-flash-lite", "gemini-1.5-flash", "gemini-1.5-flash-8b", "gemini-pro")
        val DEFAULT_TOOLS = listOf("globe", "emoji", "dictation", "translate", "clipboard", "float", "settings")
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences("ios_keyboard_prefs", Context.MODE_PRIVATE)

    var themeMode: ThemeMode
        get() {
            val name = prefs.getString("theme_mode", ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name
            return try { ThemeMode.valueOf(name) } catch (e: Exception) { ThemeMode.SYSTEM }
        }
        set(value) = prefs.edit().putString("theme_mode", value.name).apply()

    var keyboardHeightFactor: Float
        get() = prefs.getFloat("keyboard_height_factor", 1.0f)
        set(value) = prefs.edit().putFloat("keyboard_height_factor", value).apply()

    var bottomSpacingDp: Int
        get() = prefs.getInt("bottom_spacing_dp", 0)
        set(value) = prefs.edit().putInt("bottom_spacing_dp", value).apply()

    /** Automatically check GitHub releases for updates and download/install them. */
    var autoUpdateEnabled: Boolean
        get() = prefs.getBoolean("auto_update_enabled", true)
        set(value) = prefs.edit().putBoolean("auto_update_enabled", value).apply()

    /** Only auto-download updates on Wi-Fi / unmetered networks. */
    /** Newest version GitHub had at the last check (for the Settings banner), and when that was. */
    var lastKnownLatestVersion: String?
        get() = prefs.getString("last_known_latest_version", null)
        set(value) = prefs.edit().putString("last_known_latest_version", value).apply()

    var lastUpdateCheckAt: Long
        get() = prefs.getLong("last_update_check_at", 0L)
        set(value) = prefs.edit().putLong("last_update_check_at", value).apply()

    var autoUpdateWifiOnly: Boolean
        get() = prefs.getBoolean("auto_update_wifi_only", true)
        set(value) = prefs.edit().putBoolean("auto_update_wifi_only", value).apply()

    var keyPopupsEnabled: Boolean
        get() = prefs.getBoolean("key_popups_enabled", true)
        set(value) = prefs.edit().putBoolean("key_popups_enabled", value).apply()

    var soundEnabled: Boolean
        get() = prefs.getBoolean("sound_enabled", true)
        set(value) = prefs.edit().putBoolean("sound_enabled", value).apply()

    var soundVolume: Int
        get() = prefs.getInt("sound_volume", 75)
        set(value) = prefs.edit().putInt("sound_volume", value).apply()

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean("haptics_enabled", true)
        set(value) = prefs.edit().putBoolean("haptics_enabled", value).apply()

    var hapticsIntensity: Int
        get() = prefs.getInt("haptics_intensity", 65)
        set(value) = prefs.edit().putInt("haptics_intensity", value).apply()

    var autocorrectEnabled: Boolean
        get() = prefs.getBoolean("autocorrect_enabled", true)
        set(value) = prefs.edit().putBoolean("autocorrect_enabled", value).apply()

    /** Capitalize the first word of each sentence while typing (like iOS/Gboard). */
    var autoCapitalizationEnabled: Boolean
        get() = prefs.getBoolean("auto_capitalization_enabled", true)
        set(value) = prefs.edit().putBoolean("auto_capitalization_enabled", value).apply()

    var predictiveTextEnabled: Boolean
        get() = prefs.getBoolean("predictive_text_enabled", true)
        set(value) = prefs.edit().putBoolean("predictive_text_enabled", value).apply()

    var gestureTypingEnabled: Boolean
        get() = prefs.getBoolean("gesture_typing_enabled", true)
        set(value) = prefs.edit().putBoolean("gesture_typing_enabled", value).apply()

    var doubleSpacePeriodEnabled: Boolean
        get() = prefs.getBoolean("double_space_period", true)
        set(value) = prefs.edit().putBoolean("double_space_period", value).apply()

    var spacebarTrackpadEnabled: Boolean
        get() = prefs.getBoolean("spacebar_trackpad", true)
        set(value) = prefs.edit().putBoolean("spacebar_trackpad", value).apply()

    var activeLanguage: LanguageLayout
        get() {
            val name = prefs.getString("active_language", LanguageLayout.QWERTY.name) ?: LanguageLayout.QWERTY.name
            return try { LanguageLayout.valueOf(name) } catch (e: Exception) { LanguageLayout.QWERTY }
        }
        set(value) = prefs.edit().putString("active_language", value.name).apply()

    var clipboardHistoryEnabled: Boolean
        get() = prefs.getBoolean("clipboard_history_enabled", true)
        set(value) = prefs.edit().putBoolean("clipboard_history_enabled", value).apply()

    var clipboardAutoSuggest: Boolean
        get() = prefs.getBoolean("clipboard_auto_suggest", true)
        set(value) = prefs.edit().putBoolean("clipboard_auto_suggest", value).apply()

    var translationEnabled: Boolean
        get() = prefs.getBoolean("translation_enabled", false)
        set(value) = prefs.edit().putBoolean("translation_enabled", value).apply()

    var translationTargetLang: String
        get() = prefs.getString("translation_target_lang", "es") ?: "es"
        set(value) = prefs.edit().putString("translation_target_lang", value).apply()

    /** The saved Translate To: a code, "app" (follow App Language), or null if never chosen. */
    val translationTargetChoice: String? get() = prefs.getString("translation_target_lang", null)

    /** Translate From: "auto" (the language being typed) or a code. */
    var translationSourceLang: String
        get() = prefs.getString("translation_source_lang", "auto") ?: "auto"
        set(value) = prefs.edit().putString("translation_source_lang", value).apply()

    /** The mic key becomes a Translate key (Translate on). Off = iOS. */
    var translateKey: Boolean
        get() = prefs.getBoolean("translate_key", false)
        set(value) = prefs.edit().putBoolean("translate_key", value).apply()

    var writingToolsEnabled: Boolean
        get() = prefs.getBoolean("writing_tools_enabled", true)
        set(value) = prefs.edit().putBoolean("writing_tools_enabled", value).apply()

    var dictationAutoPunctuation: Boolean
        get() = prefs.getBoolean("dictation_auto_punctuation", true)
        set(value) = prefs.edit().putBoolean("dictation_auto_punctuation", value).apply()

    var showNumberRow: Boolean
        get() = prefs.getBoolean("show_number_row", false)
        set(value) = prefs.edit().putBoolean("show_number_row", value).apply()

    /** iOS multilingual typing: words from the other added keyboards aren't corrected, and are suggested. */
    var multilingualTyping: Boolean
        get() = prefs.getBoolean("multilingual_typing", true)
        set(value) = prefs.edit().putBoolean("multilingual_typing", value).apply()

    /** iOS: globe / emoji / mic sit in a bar below the keys. Off: they move into the bottom row. */
    var keysBelowKeyboard: Boolean
        get() = prefs.getBoolean("keys_below_keyboard", true)
        set(value) = prefs.edit().putBoolean("keys_below_keyboard", value).apply()

    /**
     * Tools Key (1.6.0, off by default): with Keys Below the Keyboard off, one ⋮ key replaces the
     * globe, emoji and mic in the bottom row; it opens a small glass bar with all of them.
     */
    var toolsKey: Boolean
        get() = prefs.getBoolean("tools_key", false)
        set(value) = prefs.edit().putBoolean("tools_key", value).apply()

    /** Floating keyboard: a smaller keyboard you can drag anywhere on the screen. */
    var floatingKeyboard: Boolean
        get() = prefs.getBoolean("floating_keyboard", false)
        set(value) = prefs.edit().putBoolean("floating_keyboard", value).apply()

    /** Floating keyboard width, % of the screen width. */
    var floatingWidthPercent: Int
        get() = prefs.getInt("floating_width_percent", 92)
        set(value) = prefs.edit().putInt("floating_width_percent", value.coerceIn(55, 100)).apply()

    /** Where the floating keyboard sits: 0 = left edge … 1 = right edge. */
    var floatingX: Float
        get() = prefs.getFloat("floating_x", 0.5f)
        set(value) = prefs.edit().putFloat("floating_x", value.coerceIn(0f, 1f)).apply()

    /** Floating keyboard's distance from the bottom of the screen, in dp. */
    var floatingBottomDp: Int
        get() = prefs.getInt("floating_bottom_dp", 96)
        set(value) = prefs.edit().putInt("floating_bottom_dp", value.coerceAtLeast(0)).apply()

    /** How long to hold a key before its accents / numbers / trackpad appear, in ms. */
    var longPressDelayMs: Int
        get() = prefs.getInt("long_press_delay_ms", 450)
        set(value) = prefs.edit().putInt("long_press_delay_ms", value.coerceIn(100, 900)).apply()

    /** Draw the trail behind your finger while glide typing. */
    var showGlideTrail: Boolean
        get() = prefs.getBoolean("show_glide_trail", true)
        set(value) = prefs.edit().putBoolean("show_glide_trail", value).apply()

    /** Customize Keys › Long-Press Characters: key id ("e") → extra characters ("€£"). */
    var customLongPress: Map<String, String>
        get() = try {
            val o = org.json.JSONObject(prefs.getString("custom_long_press", "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.getString(it) }
        } catch (_: Exception) { emptyMap() }
        set(value) = prefs.edit().putString("custom_long_press",
            org.json.JSONObject(value.filterValues { it.isNotEmpty() }).toString()).apply()

    /** App Language: "system" (the phone's language when the app has it) or a code like "fr". */
    var appLanguage: String
        get() = prefs.getString("app_language", "system") ?: "system"
        set(value) = prefs.edit().putString("app_language", value).apply()

    /**
     * Picking an App Language also switches the keyboard to that language (added to the
     * front of the Keyboards list, the others kept). Changing keyboards afterwards stays
     * independent of the app language.
     */
    /**
     * First setup: the keyboard starts in the phone's (or app's) language instead of always
     * English, e.g. AZERTY on a French phone. Runs once, and only if the user never picked
     * keyboards themselves.
     */
    fun setUpKeyboardLanguageOnce() {
        if (prefs.getBoolean("keyboard_language_set_up", false)) return
        if (!prefs.contains("enabled_languages") && !prefs.contains("active_language"))
            followAppLanguage(org.iosclone.keyboard.i18n.I18n.resolve(appLanguage))
        prefs.edit().putBoolean("keyboard_language_set_up", true).apply()
    }

    fun followAppLanguage(code: String) {
        val layout = LanguageLayout.fromLocale(code)
        enabledLanguages = listOf(layout) + enabledLanguages.filter { it != layout }
        activeLanguage = layout
    }

    /**
     * Space Below the Keys (Size & Position): how much of the empty chin under the space-bar
     * row to keep, 100 = normal, 0 = the keys sit right at the bottom edge. It shrinks the
     * empty strip under the keys and, with gesture navigation, the gesture-bar area too.
     * (1.5.6 test builds had an on/off "Use the Space Below": on means 0 here.)
     */
    var spaceBelowPercent: Int
        get() = if (prefs.contains("space_below_percent")) prefs.getInt("space_below_percent", 100)
            else if (prefs.getBoolean("use_space_below", false)) 0 else 100
        set(value) = prefs.edit().putInt("space_below_percent", value.coerceIn(0, 100)).apply()

    /** Drag left from ⌫ to select whole words, release to delete them. */
    var swipeToDeleteWords: Boolean
        get() = prefs.getBoolean("swipe_delete_words", true)
        set(value) = prefs.edit().putBoolean("swipe_delete_words", value).apply()

    /** Swipe along the space bar to move the cursor straight away (no hold). */
    var spaceSwipeCursor: Boolean
        get() = prefs.getBoolean("space_swipe_cursor", true)
        set(value) = prefs.edit().putBoolean("space_swipe_cursor", value).apply()

    /** Hold a top-row letter for its number (1–0), with small hints on the keys. */
    var longPressNumbers: Boolean
        get() = prefs.getBoolean("long_press_numbers", false)
        set(value) = prefs.edit().putBoolean("long_press_numbers", value).apply()

    /** Microphone key in the bar under the keys (dictation stays available from the menu when hidden). */
    var showMicKey: Boolean
        get() = prefs.getBoolean("show_mic_key", true)
        set(value) = prefs.edit().putBoolean("show_mic_key", value).apply()

    /**
     * Emoji key next to 123 in the bottom row instead of the bar under the keys. Until the user
     * picks, it follows iOS: in the row with two or more keyboards (the globe takes the corner),
     * under the keys with one.
     */
    var emojiKeyInRow: Boolean
        get() {
            // 1.5.8 and before always put it in the row with 2+ keyboards, whatever this said:
            // forget a value saved then, so nobody's keyboard changes on update.
            if (!prefs.getBoolean("emoji_row_v160", false)) {
                val e = prefs.edit().putBoolean("emoji_row_v160", true)
                if (enabledLanguages.size > 1) e.remove("emoji_key_in_row")
                e.apply()
            }
            return if (prefs.contains("emoji_key_in_row")) prefs.getBoolean("emoji_key_in_row", false) else enabledLanguages.size > 1
        }
        set(value) = prefs.edit().putBoolean("emoji_row_v160", true).putBoolean("emoji_key_in_row", value).apply()

    /** Key size as in 1.5.6 and before: narrower keys with more space between them. */
    var originalKeySize: Boolean
        get() = prefs.getBoolean("original_key_size", false)
        set(value) = prefs.edit().putBoolean("original_key_size", value).apply()

    /** Blue accents like classic iOS instead of graphite (action key, Translate, Writing Tools, trail). */
    var blueAccents: Boolean
        get() = prefs.getBoolean("blue_accents", false)
        set(value) = prefs.edit().putBoolean("blue_accents", value).apply()

    /** Key sounds: "ios" (built-in) or a pack: soft, typewriter, mechanical, bubble. */
    var soundPack: String
        get() = prefs.getString("sound_pack", "ios") ?: "ios"
        set(value) = prefs.edit().putString("sound_pack", value).apply()

    /** Vibration: "ios", "crisp", "soft", "strong" or "double". */
    var hapticPattern: String
        get() = prefs.getString("haptic_pattern", "ios") ?: "ios"
        set(value) = prefs.edit().putString("haptic_pattern", value).apply()

    /** Vibration Pattern "Custom": pulse length, 4–60 ms. */
    var hapticCustomMs: Int
        get() = prefs.getInt("haptic_custom_ms", 14)
        set(value) = prefs.edit().putInt("haptic_custom_ms", value.coerceIn(4, 60)).apply()

    /** What a key does when pressed: "ios" (letter preview only), "bounce" or "glow". */
    var keyPressAnimation: String
        get() = prefs.getString("key_press_animation", "ios") ?: "ios"
        set(value) = prefs.edit().putString("key_press_animation", value).apply()

    /** Swipe left / right across the prediction bar = undo / redo. Off = iOS. */
    var swipeUndoRedo: Boolean
        get() = prefs.getBoolean("swipe_undo_redo", false)
        set(value) = prefs.edit().putBoolean("swipe_undo_redo", value).apply()

    /** Trackpad with text selected drags the selected text (no copy or cut). Off = iOS. */
    var dragSelectedText: Boolean
        get() = prefs.getBoolean("drag_selected_text", false)
        set(value) = prefs.edit().putBoolean("drag_selected_text", value).apply()

    /** off / slow / normal (iOS) / fast. */
    var animationSpeed: String
        get() = prefs.getString("animation_speed", "normal") ?: "normal"
        set(value) = prefs.edit().putString("animation_speed", value).apply()

    /** Key label font: system (iOS-like default), light, medium, bold, condensed, serif, mono, rounded. */
    var keyFont: String
        get() = prefs.getString("key_font", "system") ?: "system"
        set(value) = prefs.edit().putString("key_font", value).apply()

    /** A comma key left of the space bar (letters page). */
    var showCommaKey: Boolean
        get() = prefs.getBoolean("show_comma_key", false)
        set(value) = prefs.edit().putBoolean("show_comma_key", value).apply()

    /** iOS emoji font inside the keyboard (used once downloaded). */
    var iosEmojiFont: Boolean
        get() = prefs.getBoolean("ios_emoji_font", true)
        set(value) = prefs.edit().putBoolean("ios_emoji_font", value).apply()

    /** 1.6.0 first-run: "" = not decided yet, "fresh" (setup popup shown) or "upgrade". */
    var setupV160: String
        get() = prefs.getString("setup_v160", "") ?: ""
        set(value) = prefs.edit().putString("setup_v160", value).apply()

    /** Any setting stored before (an update from 1.5.x rather than a new install). */
    fun hasEarlierSettings(): Boolean = prefs.all.keys.any { it != "setup_v160" && !it.endsWith("_v160") }

    /** Gboard-style ?123 / =\< pages instead of the iOS 123 / #+= ones. Off = iOS. */
    var gboardSymbols: Boolean
        get() = prefs.getBoolean("gboard_symbols", false)
        set(value) = prefs.edit().putBoolean("gboard_symbols", value).apply()

    var showPeriodKey: Boolean
        get() = prefs.getBoolean("show_period_key", false)
        set(value) = prefs.edit().putBoolean("show_period_key", value).apply()

    var geminiApiKey: String
        get() = prefs.getString("gemini_api_key", "") ?: ""
        set(value) = prefs.edit().putString("gemini_api_key", value.trim()).apply()

    /** Writing Tools service: "gemini" (Google Gemini) or "custom" (any OpenAI-compatible server). */
    var aiProvider: String
        get() = prefs.getString("ai_provider", "gemini") ?: "gemini"
        set(value) = prefs.edit().putString("ai_provider", value).apply()

    /** Your own AI service: base URL up to /v1 (OpenAI, OpenRouter, Groq, LM Studio, Ollama…). */
    var customAiBaseUrl: String
        get() = prefs.getString("custom_ai_base_url", "") ?: ""
        set(value) = prefs.edit().putString("custom_ai_base_url", value.trim().trimEnd('/')).apply()

    var customAiModel: String
        get() = prefs.getString("custom_ai_model", "") ?: ""
        set(value) = prefs.edit().putString("custom_ai_model", value.trim()).apply()

    /** Optional (local servers usually need none). */
    var customAiKey: String
        get() = prefs.getString("custom_ai_key", "") ?: ""
        set(value) = prefs.edit().putString("custom_ai_key", value.trim()).apply()

    /** Writing Tools has a service it can use. */
    /** Keys remapped to type something else: key id ("q") → what it types ("@"). */
    var keyRemap: Map<String, String>
        get() = try {
            val o = org.json.JSONObject(prefs.getString("key_remap", "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.getString(it) }.filterValues { it.isNotBlank() }
        } catch (_: Exception) { emptyMap() }
        set(value) = prefs.edit().putString("key_remap", org.json.JSONObject(value.filterValues { it.isNotBlank() }).toString()).apply()

    /** Layout Editor: your own letter arrangement for a keyboard (rows of letters), or null for the standard one. */
    fun customLetterRows(language: org.iosclone.keyboard.layout.LanguageLayout): List<String>? =
        prefs.getString("layout_rows_" + language.name, null)?.split('|')?.takeIf { it.isNotEmpty() }

    fun setCustomLetterRows(language: org.iosclone.keyboard.layout.LanguageLayout, rows: List<String>?) {
        if (rows == null) prefs.edit().remove("layout_rows_" + language.name).apply()
        else prefs.edit().putString("layout_rows_" + language.name, rows.joinToString("|")).apply()
    }

    /** Your own row of symbols at the top of the #+= page (up to 10). */
    var customSymbols: String
        get() = prefs.getString("custom_symbols", "") ?: ""
        set(value) = prefs.edit().putString("custom_symbols", value.replace(" ", "")).apply()

    /** Which ready-made service "Your Own" was set up from (AiPresets id). */
    var aiPreset: String
        get() = prefs.getString("ai_preset", "other") ?: "other"
        set(value) = prefs.edit().putString("ai_preset", value).apply()

    val aiConfigured: Boolean get() = if (aiProvider == "custom") customAiBaseUrl.isNotBlank() && customAiModel.isNotBlank() else geminiApiKey.isNotBlank()

    var geminiModel: String
        get() = prefs.getString("gemini_model", null)?.takeIf { it.isNotBlank() && it !in RETIRED_MODELS }
            ?: org.iosclone.keyboard.writingtools.GeminiWritingToolsClient.DEFAULT_MODEL
        set(value) = prefs.edit().putString("gemini_model", value.trim()).apply()

    var writingToolsSetupDeclined: Boolean
        get() = prefs.getBoolean("writing_tools_setup_declined", false)
        set(value) = prefs.edit().putBoolean("writing_tools_setup_declined", value).apply()

    /** Show the mic in the bar under the keys and allow dictation. */
    var dictationEnabled: Boolean
        get() = prefs.getBoolean("dictation_enabled", true)
        set(value) = prefs.edit().putBoolean("dictation_enabled", value).apply()

    /** AUTO / OFFLINE (Vosk) / GOOGLE. */
    var dictationEngine: org.iosclone.keyboard.dictation.VoiceDictationEngine.Engine
        get() = runCatching {
            org.iosclone.keyboard.dictation.VoiceDictationEngine.Engine.valueOf(prefs.getString("dictation_engine", "AUTO")!!)
        }.getOrDefault(org.iosclone.keyboard.dictation.VoiceDictationEngine.Engine.AUTO)
        set(value) = prefs.edit().putString("dictation_engine", value.name).apply()

    /** Use Vosk's large high-accuracy model (English, 128 MB) instead of the 40 MB one. */
    var voskHighAccuracy: Boolean
        get() = prefs.getBoolean("vosk_high_accuracy", false)
        set(value) = prefs.edit().putBoolean("vosk_high_accuracy", value).apply()

    /** Show the clipboard button at the right end of the prediction bar. */
    var showClipboardButton: Boolean
        get() = prefs.getBoolean("show_clipboard_button", true)
        set(value) = prefs.edit().putBoolean("show_clipboard_button", value).apply()

    /**
     * Keyboards the user has added (like iOS Settings > Keyboards). With more than one,
     * the globe key appears and tapping it cycles through them.
     */
    var enabledLanguages: List<LanguageLayout>
        get() {
            val raw = prefs.getString("enabled_languages", null)
            val list = raw?.split(',')?.mapNotNull { n -> LanguageLayout.entries.firstOrNull { it.name == n } }
            return if (list.isNullOrEmpty()) listOf(activeLanguage) else list
        }
        set(value) = prefs.edit().putString("enabled_languages", value.distinct().joinToString(",") { it.name }).apply()

    /** NORMAL / LEFT_DOCKED / RIGHT_DOCKED, remembered between sessions like on iOS. */
    var oneHandedMode: org.iosclone.keyboard.layout.OneHandedMode
        get() = runCatching {
            org.iosclone.keyboard.layout.OneHandedMode.valueOf(prefs.getString("one_handed_mode", "NORMAL")!!)
        }.getOrDefault(org.iosclone.keyboard.layout.OneHandedMode.NORMAL)
        set(value) = prefs.edit().putString("one_handed_mode", value.name).apply()

    /** Split keyboard on wide screens (foldables open, tablets, landscape). */
    var splitKeyboard: Boolean
        get() = prefs.getBoolean("split_keyboard", false)
        set(value) = prefs.edit().putBoolean("split_keyboard", value).apply()

    /** Width of the key area, in percent of the screen (wide screens default to ~75%). */
    var keyboardWidthPercent: Int
        get() = prefs.getInt("keyboard_width_percent", 100)
        set(value) = prefs.edit().putInt("keyboard_width_percent", value.coerceIn(50, 100)).putBoolean("keyboard_width_manual", true).apply()

    /**
     * False until the user moves the Width slider: on wide screens (foldables, tablets,
     * landscape) the keyboard then narrows itself to a comfortable width ("Auto"). Once the
     * user picks a width, 100% means really full width.
     */
    val keyboardWidthManual: Boolean get() = prefs.getBoolean("keyboard_width_manual", false)

    fun resetKeyboardWidth() = prefs.edit().putInt("keyboard_width_percent", 100).putBoolean("keyboard_width_manual", false).apply()

    /** Horizontal position of a narrowed keyboard: -100 = left edge, 0 = centre, 100 = right edge. */
    var keyboardHorizontalBias: Int
        get() = prefs.getInt("keyboard_horizontal_bias", 0)
        set(value) = prefs.edit().putInt("keyboard_horizontal_bias", value.coerceIn(-100, 100)).apply()

    /** How often each emoji was used (for the Frequently Used section). */
    var emojiCounts: Map<String, Int>
        get() = prefs.getString("emoji_counts", "")!!.split('\u0001').mapNotNull {
            val i = it.lastIndexOf('\u0002'); if (i <= 0) null else it.substring(0, i) to (it.substring(i + 1).toIntOrNull() ?: 0)
        }.toMap()
        set(value) = prefs.edit().putString("emoji_counts", value.entries.sortedByDescending { it.value }.take(80)
            .joinToString("\u0001") { "${it.key}\u0002${it.value}" }).apply()

    /** Records an emoji the user sent; returns the Frequently Used order (most used, then most recent). */
    fun recordEmojiUse(emoji: String): List<String> {
        val counts = emojiCounts.toMutableMap()
        counts[emoji] = (counts[emoji] ?: 0) + 1
        emojiCounts = counts
        val recency = (listOf(emoji) + recentEmojis.filter { it != emoji })
        // Frequency first, recency breaks ties and lets new favourites rise quickly.
        val ordered = recency.withIndex().sortedByDescending { (i, e) -> (counts[e] ?: 1) / (1.0 + i * 0.08) }.map { it.value }
        recentEmojis = ordered
        return ordered
    }

    var recentEmojis: List<String>
        get() = prefs.getString("recent_emojis", "")!!.split('\u0001').filter { it.isNotEmpty() }
        set(value) = prefs.edit().putString("recent_emojis", value.take(40).joinToString("\u0001")).apply()

    // ---- 1.6.3: HeliBoard-style extras (all off / unchanged by default) ----

    /** Incognito: nothing typed is learned (words, next-word history, emoji history). */
    var incognitoMode: Boolean
        get() = prefs.getBoolean("incognito_mode", false)
        set(value) = prefs.edit().putBoolean("incognito_mode", value).apply()

    /** Go incognito by itself in fields that ask for it (private browser tabs and similar). */
    var autoIncognito: Boolean
        get() = prefs.getBoolean("auto_incognito", true)
        set(value) = prefs.edit().putBoolean("auto_incognito", value).apply()

    /** Link and email fields get "/" "@" and ".com" keys like iOS. */
    var webKeys: Boolean
        get() = prefs.getBoolean("web_keys", true)
        set(value) = prefs.edit().putBoolean("web_keys", value).apply()

    /** The tools in the ⋮ bar, in order (ToolIds). */
    var toolbarTools: List<String>
        get() = prefs.getString("toolbar_tools", null)?.split(',')?.filter { it.isNotBlank() } ?: DEFAULT_TOOLS
        set(value) = prefs.edit().putString("toolbar_tools", value.distinct().joinToString(",")).apply()

    /** A ⋮ button in the prediction bar that opens the tools bar. */
    var toolsButtonInBar: Boolean
        get() = prefs.getBoolean("tools_button_in_bar", false)
        set(value) = prefs.edit().putBoolean("tools_button_in_bar", value).apply()

    /** Clipboard items older than this many minutes are removed (pinned stay). 0 = never. */
    var clipboardExpiryMinutes: Int
        get() = prefs.getInt("clipboard_expiry_minutes", 0)
        set(value) = prefs.edit().putInt("clipboard_expiry_minutes", value.coerceAtLeast(0)).apply()

    /** Report full DecorView height for contentTopInsets/visibleTopInsets so docked blur renders over live app content instead of black. */
    var overlayBlurInsets: Boolean
        get() = prefs.getBoolean("overlay_blur_insets", true)
        set(value) = prefs.edit().putBoolean("overlay_blur_insets", value).apply()

    /** Whitelist of packages that also use overlay blur in addition to search and browser URL bars. */
    var overlayBlurAllowedPackages: Set<String>
        get() = prefs.getString("overlay_blur_allowed_packages", "")
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            ?: emptySet()
        set(value) = prefs.edit().putString("overlay_blur_allowed_packages", value.joinToString(",")).apply()

    /** Rambler-style AI cleanup for voice dictation using the configured Gemini API key. */
    var aiVoiceCleanupEnabled: Boolean
        get() = prefs.getBoolean("ai_voice_cleanup_enabled", true)
        set(value) = prefs.edit().putBoolean("ai_voice_cleanup_enabled", value).apply()

    /** Understand Bengali & mixed Benglish speech and output Romanized Benglish (English letters). */
    var benglishVoiceEnabled: Boolean
        get() = prefs.getBoolean("benglish_voice_enabled", true)
        set(value) = prefs.edit().putBoolean("benglish_voice_enabled", value).apply()

    /** Auto-surface recent screenshots and photos in clipboard when Photos permission is granted. */
    var clipboardCaptureScreenshots: Boolean
        get() = prefs.getBoolean("clipboard_capture_screenshots", true)
        set(value) = prefs.edit().putBoolean("clipboard_capture_screenshots", value).apply()

    /** Your own text on the space bar (empty = none, like iOS). */
    var spaceBarText: String
        get() = prefs.getString("space_bar_text", "") ?: ""
        set(value) = prefs.edit().putString("space_bar_text", value.take(24)).apply()

    /** Keyboard height in landscape, as a factor; 0 = same as portrait. */
    var landscapeHeightFactor: Float
        get() = prefs.getFloat("landscape_height_factor", 0f)
        set(value) = prefs.edit().putFloat("landscape_height_factor", if (value <= 0f) 0f else value.coerceIn(0.5f, 1.4f)).apply()

    /** Extra empty space at the left and right of the keys, in dp. */
    var sidePaddingDp: Int
        get() = prefs.getInt("side_padding_dp", 0)
        set(value) = prefs.edit().putInt("side_padding_dp", value.coerceIn(0, 60)).apply()

    /** Same in landscape; -1 = same as portrait. */
    var landscapeSidePaddingDp: Int
        get() = prefs.getInt("landscape_side_padding_dp", -1)
        set(value) = prefs.edit().putInt("landscape_side_padding_dp", value.coerceIn(-1, 160)).apply()

    /** How much the background image is dimmed, 0..80 %. */
    var backgroundDim: Int
        get() = prefs.getInt("background_dim", 25)
        set(value) = prefs.edit().putInt("background_dim", value.coerceIn(0, 80)).apply()

    /** Bumped whenever a background image changes, so the keyboard reloads it. */
    var backgroundStamp: Long
        get() = prefs.getLong("background_stamp", 0L)
        set(value) = prefs.edit().putLong("background_stamp", value).apply()

    /** Small symbol hints on letter keys, held for that symbol (Gboard style). */
    var symbolHints: Boolean
        get() = prefs.getBoolean("symbol_hints", false)
        set(value) = prefs.edit().putBoolean("symbol_hints", value).apply()

    /** Customize Keys › Hint: key id ("q") → the one character shown and typed on hold. */
    var customHints: Map<String, String>
        get() = try {
            val o = org.json.JSONObject(prefs.getString("custom_hints", "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.getString(it) }.filterValues { it.isNotEmpty() }
        } catch (_: Exception) { emptyMap() }
        set(value) = prefs.edit().putString("custom_hints", org.json.JSONObject(value.filterValues { it.isNotEmpty() }).toString()).apply()

    /** Order of a key's hold popup: "hint" (number/symbol first), "accents" (accents first) or "mine" (your characters first). */
    var popupOrder: String
        get() = prefs.getString("popup_order", "hint") ?: "hint"
        set(value) = prefs.edit().putString("popup_order", value).apply()

    /** Fully custom page (Custom Layouts): "letters_<LANG>", "numbers", "symbols" → layout text, or null. */
    fun customPage(page: String): String? = prefs.getString("custom_page_$page", null)?.takeIf { it.isNotBlank() }

    fun setCustomPage(page: String, text: String?) {
        if (text.isNullOrBlank()) prefs.edit().remove("custom_page_$page").apply()
        else prefs.edit().putString("custom_page_$page", text).apply()
    }
}
