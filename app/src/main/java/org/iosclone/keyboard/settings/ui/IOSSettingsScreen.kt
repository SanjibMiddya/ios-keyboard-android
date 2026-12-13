package org.iosclone.keyboard.settings.ui

import androidx.lifecycle.repeatOnLifecycle
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.iosclone.keyboard.clipboard.ClipboardDatabase
import org.iosclone.keyboard.emoji.DeviceDetector
import org.iosclone.keyboard.emoji.ZFontAutomator
import org.iosclone.keyboard.layout.LanguageLayout
import org.iosclone.keyboard.settings.AppUpdateChecker
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.theme.ThemeMode

/**
 * Settings, in the app language chosen at the top (App Language). Changing it re-draws
 * every screen right away, right-to-left for Arabic.
 */
@Composable
fun IOSSettingsScreen(prefs: KeyboardPreferences, onAutoUpdateChanged: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    var lang by remember { mutableStateOf(org.iosclone.keyboard.i18n.I18n.current) }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalLayoutDirection provides
            if (lang == "ar") androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr
    ) {
        androidx.compose.runtime.key(lang) {
            IOSSettingsScreenContent(prefs, onAutoUpdateChanged) { choice ->
                prefs.appLanguage = choice
                org.iosclone.keyboard.i18n.I18n.load(context, org.iosclone.keyboard.i18n.I18n.resolve(choice))
                prefs.followAppLanguage(org.iosclone.keyboard.i18n.I18n.current)
                lang = org.iosclone.keyboard.i18n.I18n.current
            }
        }
    }
}

/** Settings was opened from the keyboard's emoji long-press button: run the iOS emoji flow. */
const val WEBSITE_URL = "https://qxmcu.github.io/ios-keyboard-android/"

object IosEmojiStart { @Volatile var pending = false }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IOSSettingsScreenContent(prefs: KeyboardPreferences, onAutoUpdateChanged: (Boolean) -> Unit, onLanguage: (String) -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scrollState = rememberScrollState()

    // State bindings
    var themeMode by remember { mutableStateOf(prefs.themeMode) }
    var keyHeight by remember { mutableFloatStateOf(prefs.keyboardHeightFactor) }
    var keyPopups by remember { mutableStateOf(prefs.keyPopupsEnabled) }

    var soundEnabled by remember { mutableStateOf(prefs.soundEnabled) }
    var soundVolume by remember { mutableIntStateOf(prefs.soundVolume) }
    var hapticsEnabled by remember { mutableStateOf(prefs.hapticsEnabled) }
    var hapticsIntensity by remember { mutableIntStateOf(prefs.hapticsIntensity) }
    var hapticCustomMs by remember { mutableIntStateOf(prefs.hapticCustomMs) }

    var autocorrect by remember { mutableStateOf(prefs.autocorrectEnabled) }
    var autoCapitalization by remember { mutableStateOf(prefs.autoCapitalizationEnabled) }
    var predictiveText by remember { mutableStateOf(prefs.predictiveTextEnabled) }
    var gestureTyping by remember { mutableStateOf(prefs.gestureTypingEnabled) }
    var doubleSpacePeriod by remember { mutableStateOf(prefs.doubleSpacePeriodEnabled) }
    var spacebarTrackpad by remember { mutableStateOf(prefs.spacebarTrackpadEnabled) }
    var writingTools by remember { mutableStateOf(prefs.writingToolsEnabled) }
    var dictationAutoPunctuation by remember { mutableStateOf(prefs.dictationAutoPunctuation) }
    var aiVoiceCleanup by remember { mutableStateOf(prefs.aiVoiceCleanupEnabled) }
    var benglishVoice by remember { mutableStateOf(prefs.benglishVoiceEnabled) }
    var dictationEnabled by remember { mutableStateOf(prefs.dictationEnabled) }
    var dictationEngine by remember { mutableStateOf(prefs.dictationEngine) }
    val voiceLocale = prefs.activeLanguage.localeCode
    var voiceHq by remember { mutableStateOf(prefs.voskHighAccuracy.also { org.iosclone.keyboard.dictation.VoskModels.preferHighAccuracy = it }) }
    var voiceModelReady by remember { mutableStateOf(org.iosclone.keyboard.dictation.VoskModels.isReady(context, voiceLocale)) }
    var voiceModelProgress by remember { mutableIntStateOf(-1) }
    val uiScope = androidx.compose.runtime.rememberCoroutineScope()
    var showClipboardButton by remember { mutableStateOf(prefs.showClipboardButton) }
    var enabledLanguages by remember { mutableStateOf(prefs.enabledLanguages) }
    var widthPercent by remember { mutableIntStateOf(prefs.keyboardWidthPercent) }
    var widthManual by remember { mutableStateOf(prefs.keyboardWidthManual) }
    var horizontalBias by remember { mutableIntStateOf(prefs.keyboardHorizontalBias) }
    var oneHanded by remember { mutableStateOf(prefs.oneHandedMode) }
    var splitKeyboard by remember { mutableStateOf(prefs.splitKeyboard) }
    val appearanceStore = remember { org.iosclone.keyboard.theme.AppearanceStore(context) }
    var appearance by remember { mutableStateOf(appearanceStore.load()) }
    var showLanguagePicker by remember { mutableStateOf(false) }
    val replacements = remember { org.iosclone.keyboard.dictionary.TextReplacementManager(context) }
    val restoreLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val msg = try {
                org.iosclone.keyboard.settings.FullBackup.restoreFromUri(context, uri)
            } catch (e: Exception) {
                "Restore failed: ${e.message}"
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            (context as? android.app.Activity)?.recreate()
        }
    }

    var showNumberRow by remember { mutableStateOf(prefs.showNumberRow) }
    var showPeriodKey by remember { mutableStateOf(prefs.showPeriodKey) }
    var gboardSymbols by remember { mutableStateOf(prefs.gboardSymbols) }
    var showCommaKey by remember { mutableStateOf(prefs.showCommaKey) }
    var showMicKey by remember { mutableStateOf(prefs.showMicKey) }
    var multilingual by remember { mutableStateOf(prefs.multilingualTyping) }
    var keysBelow by remember { mutableStateOf(prefs.keysBelowKeyboard) }
    var toolsKey by remember { mutableStateOf(prefs.toolsKey) }
    var swipeDelete by remember { mutableStateOf(prefs.swipeToDeleteWords) }
    var spaceSwipe by remember { mutableStateOf(prefs.spaceSwipeCursor) }
    var swipeUndo by remember { mutableStateOf(prefs.swipeUndoRedo) }
    var dragSel by remember { mutableStateOf(prefs.dragSelectedText) }
    var longPressNumbers by remember { mutableStateOf(prefs.longPressNumbers) }
    var spaceBelow by remember { mutableStateOf(prefs.spaceBelowPercent) }
    var floating by remember { mutableStateOf(prefs.floatingKeyboard) }
    var floatingWidth by remember { mutableStateOf(prefs.floatingWidthPercent) }
    var glideTrail by remember { mutableStateOf(prefs.showGlideTrail) }
    var longPressDelay by remember { mutableStateOf(prefs.longPressDelayMs) }
    var emojiKeyInRow by remember { mutableStateOf(prefs.emojiKeyInRow) }
    var bottomSpacing by remember { mutableIntStateOf(prefs.bottomSpacingDp) }

    var isCheckingUpdate by remember { mutableStateOf(false) }
    val currentVersion = remember { AppUpdateChecker.currentVersionName(context) }
    var updateSubtitle by remember { mutableStateOf("v$currentVersion (Current)") }
    var autoUpdate by remember { mutableStateOf(prefs.autoUpdateEnabled) }
    var autoUpdateWifiOnly by remember { mutableStateOf(prefs.autoUpdateWifiOnly) }
    var updateProgress by remember { mutableIntStateOf(-1) }
    var geminiApiKey by remember { mutableStateOf(prefs.geminiApiKey) }
    var aiProvider by remember { mutableStateOf(prefs.aiProvider) }
    var customUrl by remember { mutableStateOf(prefs.customAiBaseUrl) }
    var customModel by remember { mutableStateOf(prefs.customAiModel) }
    var customKeySet by remember { mutableStateOf(prefs.customAiKey.isNotBlank()) }
    var customSymbols by remember { mutableStateOf(prefs.customSymbols) }
    var blueAccents by remember { mutableStateOf(prefs.blueAccents) }
    var updateState by remember { mutableStateOf<UpdateState?>(null) }
    var retryUpdate by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingApk by remember { mutableStateOf<java.io.File?>(null) }
    var originalKeySize by remember { mutableStateOf(prefs.originalKeySize) }
    var soundPackChoice by remember { mutableStateOf(prefs.soundPack) }
    var hapticPatternChoice by remember { mutableStateOf(prefs.hapticPattern) }
    var animationChoice by remember { mutableStateOf(prefs.keyPressAnimation) }
    var speedChoice by remember { mutableStateOf(prefs.animationSpeed) }
    var fontChoice by remember { mutableStateOf(prefs.keyFont) }
    val previewFeedback = remember { org.iosclone.keyboard.audio.AudioHapticFeedback(context) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { previewFeedback.release() } }
    val soundPackNames = remember { linkedMapOf("ios" to "iOS", "soft" to "Soft", "typewriter" to "Typewriter", "mechanical" to "Mechanical", "bubble" to "Bubble") }
    val hapticPatternNames = remember { linkedMapOf("ios" to "iOS Tick", "crisp" to "Crisp", "soft" to "Soft", "strong" to "Strong", "double" to "Double Tap", "custom" to "Custom") }
    val speedNames = remember { linkedMapOf("normal" to "Normal (iOS)", "fast" to "Fast", "slow" to "Slow", "off" to "Off") }
    val animationNames = remember { linkedMapOf("ios" to "iOS (Letter Preview)", "bounce" to "Bounce", "glow" to "Glow", "classic" to "Classic Android") }
    var learnedCount by remember { mutableStateOf(org.iosclone.keyboard.dictionary.UserDictionaryDb.getInstance(context).learnedWordCount()) }
    var sheetSpec by remember { mutableStateOf<IOSActionSheetSpec?>(null) }
    var alertSpec by remember { mutableStateOf<IOSAlertSpec?>(null) }
    var showFontSheet by remember { mutableStateOf(false) }
    var fontListTick by remember { mutableStateOf(0) }
    fun fontOptions(): List<FontOption> =
        org.iosclone.keyboard.view.Motion.FONTS.map { (id, name) -> FontOption(id, name, org.iosclone.keyboard.view.Motion.typefaceFor(id), false) } +
            org.iosclone.keyboard.settings.CustomFonts.list(context).mapNotNull { f ->
                org.iosclone.keyboard.settings.CustomFonts.load(f.file)?.let { FontOption(f.id, f.name, it, true) }
            }
    fun fontName(id: String): String = org.iosclone.keyboard.view.Motion.FONTS[id]
        ?: org.iosclone.keyboard.settings.CustomFonts.fileFor(context, id)?.let { org.iosclone.keyboard.settings.CustomFonts.displayName(it) } ?: "Default"
    val fontLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        when (val r = org.iosclone.keyboard.settings.CustomFonts.import(context, uri)) {
            is org.iosclone.keyboard.settings.CustomFonts.Result.Ok -> { fontChoice = r.font.id; prefs.keyFont = r.font.id; fontListTick++ }
            is org.iosclone.keyboard.settings.CustomFonts.Result.Failed -> alertSpec = IOSAlertSpec(
                title = "Couldn't Use This Font",
                message = when (r.problem) {
                    org.iosclone.keyboard.settings.CustomFonts.Problem.NOT_A_FONT -> "That file isn't a font Android can use. Pick a .ttf or .otf font file."
                    org.iosclone.keyboard.settings.CustomFonts.Problem.TOO_BIG -> "That font is over 10 MB. Pick a smaller font file."
                    org.iosclone.keyboard.settings.CustomFonts.Problem.NO_LETTERS -> "That font doesn't have the letters the keys need (it may be a symbol or icon font)."
                    org.iosclone.keyboard.settings.CustomFonts.Problem.UNREADABLE -> "Couldn't open that file. Try saving it to your phone first, then import it again."
                },
                confirmText = "OK"
            )
        }
    }
    var geminiModelName by remember { mutableStateOf(prefs.geminiModel) }
    val modelScope = androidx.compose.runtime.rememberCoroutineScope()
    var loadingModels by remember { mutableStateOf<String?>(null) }
    /** Loads the models this key can use and shows them; typing a name stays possible. */
    fun pickModel(provider: String, key: String, url: String, current: String, onPick: (String) -> Unit) {
        fun typeIt(reason: String?) {
            alertSpec = IOSAlertSpec(
                title = "Model",
                message = listOfNotNull(reason?.let { org.iosclone.keyboard.i18n.tr(it) }, org.iosclone.keyboard.i18n.tr("The model's name on that server, e.g. gpt-4o-mini, llama3.2 or qwen2.5:7b")).joinToString("\n\n"),
                inputInitial = current, inputHint = "gpt-4o-mini",
                confirmText = "Save", dismissText = "Cancel",
                onConfirm = { v -> if (v.isNotBlank()) onPick(v.trim()) }
            )
        }
        if (loadingModels != null) return
        loadingModels = provider
        modelScope.launch {
            val r = org.iosclone.keyboard.writingtools.GeminiWritingToolsClient(context).listModels(provider, key, url)
            loadingModels = null
            r.onSuccess { models ->
                val list = models.take(300)
                sheetSpec = IOSActionSheetSpec(
                    title = "Model",
                    options = list + "Type a model name…",
                    selectedIndex = list.indexOf(current)
                ) { which -> if (which < list.size) onPick(list[which]) else typeIt(null) }
            }.onFailure { e -> typeIt(org.iosclone.keyboard.writingtools.AiErrors.message(e)) }
        }
    }
    var aiPreset by remember { mutableStateOf(org.iosclone.keyboard.writingtools.AiPresets.byId(prefs.aiPreset)) }

    var clipboardHistory by remember { mutableStateOf(prefs.clipboardHistoryEnabled) }
    var clipboardAutoSuggest by remember { mutableStateOf(prefs.clipboardAutoSuggest) }
    var clipboardCaptureScreenshots by remember { mutableStateOf(prefs.clipboardCaptureScreenshots) }
    val mediaPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { _ -> }

    var translationEnabled by remember { mutableStateOf(prefs.translationEnabled) }
    var showDownloads by remember { mutableStateOf(false) }
    var showLayoutEditor by remember { mutableStateOf(false) }
    var shareSummary by remember { mutableStateOf<org.iosclone.keyboard.settings.ShareSetup.Summary?>(null) }
    /** A setup from a link: ask first, apply, then offer Undo. */
    fun offerImport(code: String?) {
        val setup = code?.let { org.iosclone.keyboard.settings.ShareSetup.parse(it) }
        if (setup == null) {
            alertSpec = IOSAlertSpec(title = "Not a Setup Link", message = "Copy a whole iOS Keyboard setup link (it starts with ioskeyboard://setup) and try again.", confirmText = "OK")
            return
        }
        val sm = org.iosclone.keyboard.settings.ShareSetup.summarize(setup)
        alertSpec = IOSAlertSpec(
            title = "Use This Setup?",
            message = importMessage(sm),
            confirmText = "Use Setup", dismissText = "Cancel"
        ) {
            val before = org.iosclone.keyboard.settings.ShareSetup.apply(context, setup)
            appearance = appearanceStore.load()
            alertSpec = IOSAlertSpec(
                title = "Setup Imported",
                message = "The keyboard uses it now. Open the keyboard to see it.",
                confirmText = "Done", neutralText = "Undo",
                onNeutral = { org.iosclone.keyboard.settings.ShareSetup.apply(context, before); appearance = appearanceStore.load() }
            )
        }
    }
    LaunchedEffect(Unit) { SharedSetupStart.pendingCode?.let { SharedSetupStart.pendingCode = null; offerImport(it) } }
    var downloadedItems by remember { mutableStateOf(org.iosclone.keyboard.settings.DownloadedPacks.list(context)) }
    var iosEmojiOn by remember { mutableStateOf(prefs.iosEmojiFont) }
    var emojiFontHere by remember { mutableStateOf(org.iosclone.keyboard.settings.Packs.isAvailable(context, org.iosclone.keyboard.settings.Packs.EMOJI_FONT)) }
    var emojiFontBusy by remember { mutableStateOf(org.iosclone.keyboard.settings.Packs.isDownloading(org.iosclone.keyboard.settings.Packs.EMOJI_FONT)) }
    fun downloadEmojiFont(then: () -> Unit) {
        emojiFontBusy = true
        org.iosclone.keyboard.settings.Packs.download(context, org.iosclone.keyboard.settings.Packs.EMOJI_FONT) { ok ->
            emojiFontBusy = false
            emojiFontHere = ok
            org.iosclone.keyboard.emoji.EmojiTextView.reset()
            if (ok) then() else Toast.makeText(context, org.iosclone.keyboard.i18n.tr("Download failed. Check your connection and try again."), Toast.LENGTH_LONG).show()
        }
    }
    /** zFont flow: never touches a phone that already shows iOS emoji; glass dialogs only. */
    fun runIosEmojiApply() {
        when (ZFontAutomator.apply(context)) {
            ZFontAutomator.ApplyResult.NEEDS_FONT -> alertSpec = IOSAlertSpec(
                title = "Download iOS Emoji?",
                message = "The iOS emoji font ({0} MB) is downloaded once, then zFont 3 can apply it.".replace("{0}", org.iosclone.keyboard.settings.Packs.sizeMb(context, org.iosclone.keyboard.settings.Packs.EMOJI_FONT).toString()),
                confirmText = "Download", dismissText = "Cancel",
                onConfirm = { _ -> downloadEmojiFont { runIosEmojiApply() } }
            )
            ZFontAutomator.ApplyResult.ALREADY_IOS -> alertSpec = IOSAlertSpec(
                title = "Already iOS Emoji",
                message = "Your phone already shows iOS emoji, so nothing was changed.",
                confirmText = "OK"
            )
            ZFontAutomator.ApplyResult.NEEDS_ZFONT -> alertSpec = IOSAlertSpec(
                title = "Get zFont 3",
                message = "zFont 3 (free on Google Play) applies the iOS emoji to every app, without root, on Samsung, Xiaomi, OPPO, realme, OnePlus and vivo. Install it, then tap Auto-Apply again.",
                confirmText = "Install zFont 3", dismissText = "Cancel",
                neutralText = "How It Works",
                onNeutral = { alertSpec = IOSAlertSpec(title = "iOS Emoji Guide", message = DeviceDetector.getOEMGuideDetails(), confirmText = "Got It") },
                onConfirm = { _ -> ZFontAutomator.openPlayStore(context) }
            )
            ZFontAutomator.ApplyResult.OPENED_ZFONT -> alertSpec = IOSAlertSpec(
                title = "Finish in zFont 3",
                message = "If zFont 3 doesn't show the iOS emoji font by itself: open its Local tab (or the folder icon), go to Downloads and pick {0}, then tap Apply and follow its steps for your phone.\n\nzFont 3 can change emoji on Samsung, Xiaomi, OPPO, realme, OnePlus and vivo. Pixel and other stock Android phones don't allow it without root; there, the emoji inside this keyboard are still iOS style."
                    .replace("{0}", ZFontAutomator.FONT_FILE_NAME),
                confirmText = "Got It"
            )
            ZFontAutomator.ApplyResult.FAILED -> alertSpec = IOSAlertSpec(
                title = "Couldn't Open zFont 3",
                message = "Open zFont 3 yourself, go to its Local tab and pick {0} from Downloads.".replace("{0}", ZFontAutomator.FONT_FILE_NAME),
                confirmText = "OK"
            )
        }
    }
    var targetLanguage by remember { mutableStateOf(prefs.translationTargetChoice ?: if (prefs.appLanguage != "system") "app" else "es") }
    var sourceLanguage by remember { mutableStateOf(prefs.translationSourceLang) }
    var translateKey by remember { mutableStateOf(prefs.translateKey) }

    // iOS-style action sheets & alerts (replace the old system AlertDialogs)

    val sectionJumps = remember { SectionJumps() }
    var overlay by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    val dialogs = remember { SettingsDialogs({ sheetSpec = it }, { alertSpec = it }, { overlay = it }) }

    var knownLatest by remember { mutableStateOf(prefs.lastKnownLatestVersion) }
    /** Software Update › Check (also run by the "Update available" banner). */
    fun runUpdateCheck() {
        if (isCheckingUpdate || updateProgress in 0..99) return
            isCheckingUpdate = true
            updateSubtitle = "Checking for releases…"
            AppUpdateChecker.check(
                currentVersion = currentVersion,
                debug = AppUpdateChecker.isDebugBuild(context),
                onResult = { info ->
                    isCheckingUpdate = false
                    val version = info.latestVersion
                    prefs.lastKnownLatestVersion = info.latestVersion
                    prefs.lastUpdateCheckAt = System.currentTimeMillis()
                    knownLatest = info.latestVersion
                    val downloadAction: (String) -> Unit = { url ->
                        updateSubtitle = "Downloading update…"
                        updateProgress = 0
                        updateState = UpdateState.Downloading(version, 0)
                        AppUpdateChecker.downloadAndInstall(
                            context = context,
                            downloadUrl = url,
                            onProgress = { p -> updateProgress = p; updateState = UpdateState.Downloading(version, p) },
                            onConflict = { apk ->
                                updateProgress = -1
                                updateState = null
                                updateSubtitle = "Reinstall required"
                                alertSpec = IOSAlertSpec(
                                    title = "Remove Old Version First",
                                    message = "This update is signed with a different key than the installed copy, and Android never installs over that. Tap Continue and the app does the rest:\n\n1. All your settings, themes, key images, shortcuts and learned words are backed up to Downloads.\n2. The update is saved to Downloads.\n3. Android asks to remove the old copy.\n\nThen open the saved APK, and in the new app tap Settings › Restore Backup.",
                                    confirmText = "Continue",
                                    dismissText = "Cancel",
                                    // (A trailing lambda here went to onNeutral, so Continue did nothing.)
                                    onConfirm = { _ ->
                                    val saved = AppUpdateChecker.startConflictResolution(context, apk)
                                    Toast.makeText(
                                        context,
                                        if (saved != null) "Backup + update saved to Downloads" else "Backup saved. After uninstalling, download the APK from GitHub Releases",
                                        Toast.LENGTH_LONG
                                    ).show()
                                })
                            },
                            onNeedsPermission = { apk ->
                                updateProgress = -1
                                pendingApk = apk
                                updateState = UpdateState.NeedsPermission(version)
                            },
                            onInstalling = {
                                updateProgress = -1
                                updateSubtitle = "Installing update…"
                                updateState = UpdateState.Installing(version)
                            },
                            onError = { err ->
                                updateProgress = -1
                                updateSubtitle = "Download failed"
                                updateState = UpdateState.Failed(version, err)
                            }
                        )
                    }
                    retryUpdate = { info.apkDownloadUrl?.let(downloadAction) }

                    if (info.hasUpdate && info.apkDownloadUrl != null) {
                        updateSubtitle = "Update available: ${info.latestVersion}"
                        updateState = UpdateState.Available(info.latestVersion, info.apkSizeBytes, updateHighlights(info.releaseNotes))
                    } else if (info.apkDownloadUrl != null) {
                        updateSubtitle = "iOS Keyboard is up to date (${info.latestVersion})"
                        alertSpec = IOSAlertSpec(
                            title = "Latest Version Installed",
                            message = "You have the latest version (${info.latestVersion}). Would you like to reinstall or update from the latest build?",
                            confirmText = "Reinstall",
                            dismissText = "Cancel",
                            neutralText = "Browser",
                            onConfirm = { downloadAction(info.apkDownloadUrl) },
                            onNeutral = { AppUpdateChecker.openInBrowser(context, info.apkDownloadUrl) }
                        )
                    } else {
                        updateSubtitle = "iOS Keyboard is up to date (v$currentVersion)"
                        Toast.makeText(context, org.iosclone.keyboard.i18n.tr("iOS Keyboard is up to date (v$currentVersion)"), Toast.LENGTH_SHORT).show()
                    }
                },
                onError = { err ->
                    isCheckingUpdate = false
                    updateSubtitle = "Check failed"
                    Toast.makeText(context, org.iosclone.keyboard.i18n.tr("Unable to check updates: $err"), Toast.LENGTH_SHORT).show()
                }
            )
    }

    // 1.6.2: categories in the bottom tab bar, each with its own scroll position.
    var tab by rememberSaveable { mutableStateOf(SettingsStart.tab?.also { SettingsStart.tab = null } ?: SettingsTab.KEYBOARD) }
    val scrollStates = SettingsTab.entries.associateWith { rememberScrollState() }
    val scope = rememberCoroutineScope()
    // A quiet check when Settings opens (at most every 6 hours), so the banner is current.
    LaunchedEffect(Unit) {
        if (android.os.Build.FINGERPRINT == "robolectric" || !prefs.autoUpdateEnabled) return@LaunchedEffect
        if (System.currentTimeMillis() - prefs.lastUpdateCheckAt < 6 * 3600_000L) return@LaunchedEffect
        AppUpdateChecker.check(currentVersion, debug = AppUpdateChecker.isDebugBuild(context), onResult = { info ->
            prefs.lastKnownLatestVersion = info.latestVersion
            prefs.lastUpdateCheckAt = System.currentTimeMillis()
            knownLatest = info.latestVersion
        }, onError = { })
    }
    LaunchedEffect(Unit) { if (IosEmojiStart.pending) { IosEmojiStart.pending = false; tab = SettingsTab.TOOLS; runIosEmojiApply() } }
    /** Opens [section]'s tab and scrolls to its header. */
    fun openSection(section: String) {
        tab = tabOfSection(section)
        scope.launch {
            kotlinx.coroutines.delay(260)
            val y = sectionJumps.offsets[section] ?: return@launch
            scrollStates.getValue(tabOfSection(section)).animateScrollTo((y - 24).toInt().coerceAtLeast(0))
        }
    }
    val updateAvailable = knownLatest?.let { AppUpdateChecker.compareVersions(it.removePrefix("v"), currentVersion.removePrefix("v")) > 0 } == true
    val banners = listOf(
        SettingsBanner("website", org.iosclone.keyboard.R.drawable.banner_ios_keyboard, "iOS Keyboard website") {
            try {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(WEBSITE_URL)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                Toast.makeText(context, org.iosclone.keyboard.i18n.tr("No browser found"), Toast.LENGTH_SHORT).show()
            }
        },
        SettingsBanner("customize", org.iosclone.keyboard.R.drawable.banner_customizable, "Keyboard Style") { openSection("Keyboard Style") },
        if (updateAvailable) SettingsBanner("update", org.iosclone.keyboard.R.drawable.banner_update, "Update available") {
            openSection("Software Update"); runUpdateCheck()
        } else SettingsBanner("uptodate", org.iosclone.keyboard.R.drawable.banner_up_to_date, "You're up to date") {
            openSection("Software Update")
        }
    )

    androidx.compose.runtime.CompositionLocalProvider(LocalSectionJumps provides sectionJumps) {
    Box(Modifier.fillMaxSize()) {
        GlassBackdrop(dark)
        androidx.compose.runtime.CompositionLocalProvider(LocalRowIcons provides true) {
        val t = tab
        androidx.compose.runtime.key(t) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollStates.getValue(t))
                .statusBarsPadding()
                .testTag("page_${t.name}")
        ) {
            SettingsLargeTitle(t.label)
            if (t == SettingsTab.KEYBOARD) {
            BannerCarousel(banners)
            Spacer(modifier = Modifier.height(6.dp))
            // App Language: first thing in Settings, so anyone can find it without reading English.
            IOSSectionHeader(title = "App Language")
            IOSGroupedCard {
                val langs = org.iosclone.keyboard.i18n.I18n.LANGUAGES
                val choice = prefs.appLanguage
                IOSSettingsActionRow(
                    title = "🌐  App Language",
                    trailingText = if (choice == "system") "System Language" else langs.firstOrNull { it.first == choice }?.second ?: "English",
                    onClick = {
                        sheetSpec = IOSActionSheetSpec(
                            title = "App Language",
                            options = listOf("System Language") + langs.map { it.second },
                            selectedIndex = if (choice == "system") 0 else langs.indexOfFirst { it.first == choice } + 1
                        ) { which -> onLanguage(if (which == 0) "system" else langs[which - 1].first) }
                    },
                    showDivider = false
                )
            }

            KeyboardStatusCard()
            Spacer(modifier = Modifier.height(4.dp))

            // Section 2: Appearance
            IOSSectionHeader(title = "Appearance")
            IOSGroupedCard {
                IOSSettingsActionRow(
                    title = "Theme",
                    trailingText = themeMode.name.lowercase().replaceFirstChar { it.uppercase() },
                    onClick = {
                        sheetSpec = IOSActionSheetSpec(
                            title = "Select Theme",
                            options = listOf("Match System", "iOS Light", "iOS Dark"),
                            selectedIndex = when (themeMode) {
                                ThemeMode.SYSTEM -> 0
                                ThemeMode.LIGHT -> 1
                                ThemeMode.DARK -> 2
                            }
                        ) { which ->
                            val newMode = when (which) {
                                1 -> ThemeMode.LIGHT
                                2 -> ThemeMode.DARK
                                else -> ThemeMode.SYSTEM
                            }
                            themeMode = newMode
                            prefs.themeMode = newMode
                        }
                    }
                )
                IOSSettingsToggleRow(
                    title = "Blue Accents",
                    subtitle = "Classic iOS blue for the action key, Translate, Writing Tools and the swipe trail, instead of graphite",
                    checked = blueAccents,
                    onCheckedChange = { blueAccents = it; prefs.blueAccents = it }
                )
                IOSSettingsToggleRow(
                    title = "Character Preview",
                    subtitle = "Show the enlarged letter above your finger",
                    checked = keyPopups,
                    onCheckedChange = {
                        keyPopups = it
                        prefs.keyPopupsEnabled = it
                    },
                    showDivider = false
                )
            }

            KeyboardStyleSection(prefs, appearance) {
                appearance = it
                appearanceStore.save(it)
            }
            LookExtrasSection(prefs, appearance, dialogs) {
                appearance = it
                appearanceStore.save(it)
            }

            IOSSectionHeader(title = "Size & Position")
            KeyboardPreview(prefs, appearance, sizeKey = listOf(keyHeight, widthPercent, horizontalBias, bottomSpacing, spaceBelow, oneHanded, dictationEnabled, blueAccents, originalKeySize, fontChoice, showLayoutEditor, keysBelow, toolsKey, emojiKeyInRow))
            Spacer(modifier = Modifier.height(10.dp))
            IOSGroupedCard {
                IOSSettingsSliderRow(
                    title = "Keyboard Height",
                    value = keyHeight * 100f,
                    valueRange = 70f..140f,
                    onValueChange = {
                        val factor = it / 100f
                        keyHeight = factor
                        prefs.keyboardHeightFactor = factor
                    },
                    valueDisplay = "${(keyHeight * 100).toInt()}%"
                )
                IOSSettingsToggleRow(
                    title = "Original Key Size",
                    subtitle = "Keys as in 1.5.6: a little narrower and taller, with more space between them",
                    checked = originalKeySize,
                    onCheckedChange = { originalKeySize = it; prefs.originalKeySize = it }
                )
                IOSSettingsSliderRow(
                    title = "Keyboard Width",
                    value = widthPercent.toFloat(),
                    valueRange = 50f..100f,
                    onValueChange = {
                        widthPercent = it.toInt()
                        prefs.keyboardWidthPercent = it.toInt()
                        widthManual = true
                    },
                    valueDisplay = when {
                        widthPercent >= 100 && !widthManual -> "Auto"
                        widthPercent >= 100 -> "Full Width"
                        else -> "$widthPercent%"
                    }
                )
                if (widthManual) IOSSettingsActionRow(
                    title = "Automatic Width",
                    subtitle = "Let the keyboard pick a comfortable width on wide screens (foldables, tablets, landscape)",
                    showChevron = false,
                    onClick = { prefs.resetKeyboardWidth(); widthPercent = 100; widthManual = false }
                )
                if (widthPercent < 100) {
                    IOSSettingsSliderRow(
                        title = "Horizontal Position",
                        value = horizontalBias.toFloat(),
                        valueRange = -100f..100f,
                        onValueChange = {
                            horizontalBias = it.toInt()
                            prefs.keyboardHorizontalBias = it.toInt()
                        },
                        valueDisplay = when {
                            horizontalBias < -10 -> "Left"
                            horizontalBias > 10 -> "Right"
                            else -> "Center"
                        }
                    )
                }
                IOSSettingsSliderRow(
                    title = "Bottom Offset",
                    value = bottomSpacing.toFloat(),
                    valueRange = 0f..48f,
                    onValueChange = {
                        bottomSpacing = it.toInt()
                        prefs.bottomSpacingDp = it.toInt()
                    },
                    valueDisplay = "${bottomSpacing}dp"
                )
                // The empty chin under the space-bar row (Reddit: "can't remove the space below").
                IOSSettingsSliderRow(
                    title = "Space Below the Keys",
                    value = spaceBelow.toFloat(),
                    valueRange = 0f..100f,
                    onValueChange = {
                        spaceBelow = it.toInt()
                        prefs.spaceBelowPercent = it.toInt()
                    },
                    valueDisplay = if (spaceBelow >= 100) "Normal" else if (spaceBelow <= 0) "None" else "$spaceBelow%"
                )
                Text(
                    if (org.iosclone.keyboard.service.IOSInputMethodService.usesGestureNavigation(context))
                        "Lower it to bring the space bar closer to the bottom edge. To remove the bar under the keys completely, turn off Keys Below the Keyboard in Languages & Layouts."
                    else "Lower it to bring the space bar closer to the bottom. The three navigation buttons keep their own space; with gesture navigation the keys can go all the way down.",
                    fontSize = 13.sp, color = if (dark) IOSDarkTextSecondary else IOSLightTextSecondary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                )
                IOSSettingsActionRow(
                    title = "One-Handed Keyboard",
                    trailingText = when (oneHanded) {
                        org.iosclone.keyboard.layout.OneHandedMode.LEFT_DOCKED -> "Left"
                        org.iosclone.keyboard.layout.OneHandedMode.RIGHT_DOCKED -> "Right"
                        else -> "Off"
                    },
                    onClick = {
                        val modes = org.iosclone.keyboard.layout.OneHandedMode.entries
                        sheetSpec = IOSActionSheetSpec(
                            title = "One-Handed Keyboard",
                            options = listOf("Off", "Left", "Right"),
                            selectedIndex = modes.indexOf(oneHanded)
                        ) { which ->
                            oneHanded = modes[which]
                            prefs.oneHandedMode = modes[which]
                        }
                    }
                )
                IOSSettingsToggleRow(
                    title = "Split Keyboard",
                    subtitle = "On foldables and tablets, splits the keys toward your thumbs. Also in the keyboard's ⋯ menu.",
                    checked = splitKeyboard,
                    onCheckedChange = {
                        splitKeyboard = it
                        prefs.splitKeyboard = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Floating Keyboard",
                    subtitle = "A smaller keyboard you can drag anywhere by its handle, like on iPad. Also in the keyboard menu (hold 🌐 or 😀). The glass is frosted instead of blurred while it floats.",
                    checked = floating,
                    onCheckedChange = { floating = it; prefs.floatingKeyboard = it },
                    showDivider = floating
                )
                if (floating) IOSSettingsSliderRow(
                    title = "Floating Width",
                    value = floatingWidth.toFloat(),
                    valueRange = 55f..100f,
                    onValueChange = { floatingWidth = it.toInt(); prefs.floatingWidthPercent = it.toInt() },
                    valueDisplay = "$floatingWidth%",
                    showDivider = false
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            SizeExtrasSection(prefs)

            // Section 3: Audio & Haptics
            IOSSectionHeader(title = "Key Sounds & Haptics")
            IOSGroupedCard {
                IOSSettingsToggleRow(
                    title = "Keystroke Sounds",
                    checked = soundEnabled,
                    onCheckedChange = {
                        soundEnabled = it
                        prefs.soundEnabled = it
                    }
                )
                if (soundEnabled) {
                    IOSSettingsSliderRow(
                        title = "Sound Volume",
                        value = soundVolume.toFloat(),
                        valueRange = 10f..100f,
                        onValueChange = {
                            soundVolume = it.toInt()
                            prefs.soundVolume = soundVolume
                        },
                        valueDisplay = "$soundVolume%"
                    )
                    IOSSettingsActionRow(
                        title = "Sound",
                        trailingText = soundPackNames[soundPackChoice] ?: "iOS",
                        onClick = {
                            val keys = soundPackNames.keys.toList()
                            sheetSpec = IOSActionSheetSpec(
                                title = "Sound",
                                options = keys.map { soundPackNames[it]!! },
                                selectedIndex = keys.indexOf(soundPackChoice)
                            ) { which ->
                                soundPackChoice = keys[which]; prefs.soundPack = soundPackChoice
                                previewFeedback.soundPack = soundPackChoice
                                previewFeedback.preview(sound = true, haptic = false, volumePercent = soundVolume)
                            }
                        }
                    )
                }
                IOSSettingsToggleRow(
                    title = "Haptic Feedback",
                    subtitle = "Apple Taptic Engine micro-click replication",
                    checked = hapticsEnabled,
                    onCheckedChange = {
                        hapticsEnabled = it
                        prefs.hapticsEnabled = it
                    }
                )
                if (hapticsEnabled) {
                    IOSSettingsSliderRow(
                        title = "Haptic Intensity",
                        value = hapticsIntensity.toFloat(),
                        valueRange = 10f..100f,
                        onValueChange = {
                            hapticsIntensity = it.toInt()
                            prefs.hapticsIntensity = hapticsIntensity
                        },
                        valueDisplay = "$hapticsIntensity%"
                    )
                    IOSSettingsActionRow(
                        title = "Vibration Pattern",
                        trailingText = hapticPatternNames[hapticPatternChoice] ?: "iOS Tick",
                        onClick = {
                            val keys = hapticPatternNames.keys.toList()
                            sheetSpec = IOSActionSheetSpec(
                                title = "Vibration Pattern",
                                options = keys.map { hapticPatternNames[it]!! },
                                selectedIndex = keys.indexOf(hapticPatternChoice)
                            ) { which ->
                                hapticPatternChoice = keys[which]; prefs.hapticPattern = hapticPatternChoice
                                previewFeedback.hapticPattern = hapticPatternChoice
                                previewFeedback.customPulseMs = hapticCustomMs
                                previewFeedback.preview(sound = false, haptic = true, intensityPercent = hapticsIntensity)
                            }
                        }
                    )
                    if (hapticPatternChoice == "custom") {
                        IOSSettingsSliderRow(
                            title = "Pulse Length",
                            value = hapticCustomMs.toFloat(),
                            valueRange = 4f..60f,
                            onValueChange = {
                                hapticCustomMs = it.toInt()
                                prefs.hapticCustomMs = hapticCustomMs
                                previewFeedback.hapticPattern = "custom"
                                previewFeedback.customPulseMs = hapticCustomMs
                                previewFeedback.preview(sound = false, haptic = true, intensityPercent = hapticsIntensity)
                            },
                            valueDisplay = "$hapticCustomMs ms"
                        )
                    }
                }
                IOSSettingsActionRow(
                    title = "Typing Animation",
                    subtitle = "What a key does when you tap it",
                    trailingText = animationNames[animationChoice] ?: "iOS",
                    onClick = {
                        val keys = animationNames.keys.toList()
                        sheetSpec = IOSActionSheetSpec(
                            title = "Typing Animation",
                            options = keys.map { animationNames[it]!! },
                            selectedIndex = keys.indexOf(animationChoice)
                        ) { which -> animationChoice = keys[which]; prefs.keyPressAnimation = animationChoice }
                    }
                )
                IOSSettingsActionRow(
                    title = "Animation Speed",
                    subtitle = "How fast keys, popups and menus animate",
                    trailingText = speedNames[speedChoice] ?: "Normal (iOS)",
                    onClick = {
                        val keys = speedNames.keys.toList()
                        sheetSpec = IOSActionSheetSpec(
                            title = "Animation Speed",
                            options = keys.map { speedNames[it]!! },
                            selectedIndex = keys.indexOf(speedChoice)
                        ) { which -> speedChoice = keys[which]; prefs.animationSpeed = speedChoice }
                    }
                )
                IOSSettingsActionRow(
                    title = "Key Font",
                    subtitle = "The lettering on the keys",
                    trailingText = fontName(fontChoice),
                    showDivider = false,
                    onClick = { showFontSheet = true }
                )
            }

            }
            if (t == SettingsTab.TYPING) {
            // Section 4: Typing & Autocorrect
            IOSSectionHeader(title = "Typing & Autocorrect")
            IOSGroupedCard {
                IOSSettingsToggleRow(
                    title = "Auto-Correction",
                    subtitle = "Automatically corrects typos using offline dictionary",
                    checked = autocorrect,
                    onCheckedChange = {
                        autocorrect = it
                        prefs.autocorrectEnabled = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Auto-Capitalization",
                    subtitle = "Capitalize the first word of each sentence",
                    checked = autoCapitalization,
                    onCheckedChange = {
                        autoCapitalization = it
                        prefs.autoCapitalizationEnabled = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Predictive Text Bar",
                    subtitle = "Show 3-column iOS suggestion strip",
                    checked = predictiveText,
                    onCheckedChange = {
                        predictiveText = it
                        prefs.predictiveTextEnabled = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Glide / Gesture Typing",
                    subtitle = "Continuous swipe gestures across letters",
                    checked = gestureTyping,
                    onCheckedChange = {
                        gestureTyping = it
                        prefs.gestureTypingEnabled = it
                    }
                )
                if (gestureTyping) IOSSettingsToggleRow(
                    title = "Show Swipe Trail",
                    subtitle = "Draw a line behind your finger while you glide",
                    checked = glideTrail,
                    onCheckedChange = { glideTrail = it; prefs.showGlideTrail = it }
                )
                IOSSettingsSliderRow(
                    title = "Long-Press Delay",
                    value = longPressDelay.toFloat(),
                    valueRange = 100f..900f,
                    onValueChange = { longPressDelay = (it / 25f).toInt() * 25; prefs.longPressDelayMs = longPressDelay },
                    valueDisplay = "$longPressDelay ms"
                )
                IOSSettingsActionRow(
                    title = "Your Symbols",
                    subtitle = customSymbols.ifBlank { "An extra row of your own symbols on the #+= page" },
                    onClick = {
                        alertSpec = IOSAlertSpec(
                            title = "Your Symbols",
                            message = "Up to 10 characters or emoji, shown as their own row on the #+= page. Leave empty to remove the row.",
                            inputInitial = customSymbols, inputHint = "→✓°©§¶∞≈",
                            confirmText = "Save", dismissText = "Cancel",
                            onConfirm = { v ->
                                prefs.customSymbols = org.iosclone.keyboard.layout.KeyboardLayoutFactory.symbolList(v).joinToString("")
                                customSymbols = prefs.customSymbols
                            }
                        )
                    }
                )
                IOSSettingsActionRow(
                    title = "Remap Keys",
                    subtitle = "Make any letter key type something else: open Customize Keys and pick a key",
                    trailingText = prefs.keyRemap.size.takeIf { it > 0 }?.toString(),
                    onClick = {
                        context.startActivity(Intent(context, org.iosclone.keyboard.settings.KeyCustomizationActivity::class.java))
                    }
                )
                IOSSettingsToggleRow(
                    title = "Double-Tap Space for Period",
                    checked = doubleSpacePeriod,
                    onCheckedChange = {
                        doubleSpacePeriod = it
                        prefs.doubleSpacePeriodEnabled = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Spacebar Cursor Trackpad",
                    subtitle = "Hold spacebar and drag to smoothly move cursor",
                    checked = spacebarTrackpad,
                    onCheckedChange = {
                        spacebarTrackpad = it
                        prefs.spacebarTrackpadEnabled = it
                    }
                )
                IOSSettingsActionRow(
                    title = "Spell Check in Apps",
                    subtitle = "Red underlines and fixes in other apps: choose iOS Keyboard as Android's spell checker",
                    onClick = {
                        val intents = listOf(
                            android.content.Intent("android.settings.SPELL_CHECKER_SETTINGS"),
                            android.content.Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS),
                            android.content.Intent(android.provider.Settings.ACTION_LOCALE_SETTINGS)
                        )
                        for (i in intents) {
                            try { context.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); break } catch (_: Exception) {}
                        }
                    }
                )
                IOSSettingsToggleRow(
                    title = "Swipe Space Bar to Move Cursor",
                    subtitle = "Slide along the space bar to move the cursor without holding first",
                    checked = spaceSwipe,
                    onCheckedChange = { spaceSwipe = it; prefs.spaceSwipeCursor = it }
                )
                IOSSettingsToggleRow(
                    title = "Swipe to Undo and Redo",
                    subtitle = "Swipe left across the prediction bar to undo, right to redo",
                    checked = swipeUndo,
                    onCheckedChange = { swipeUndo = it; prefs.swipeUndoRedo = it }
                )
                IOSSettingsToggleRow(
                    title = "Drag Selected Text",
                    subtitle = "With text selected, hold the space bar and slide to move it (no copy or cut). Rest a second finger to select",
                    checked = dragSel,
                    onCheckedChange = { dragSel = it; prefs.dragSelectedText = it }
                )
                IOSSettingsToggleRow(
                    title = "Swipe Left on ⌫ to Delete Words",
                    subtitle = "Drag left from delete to select whole words, let go to delete them",
                    checked = swipeDelete,
                    onCheckedChange = { swipeDelete = it; prefs.swipeToDeleteWords = it }
                )
                IOSSettingsToggleRow(
                    title = "Writing Tools Button",
                    subtitle = "Siri button in the prediction bar (Proofread, Rewrite, Summarize)",
                    checked = writingTools,
                    onCheckedChange = {
                        writingTools = it
                        prefs.writingToolsEnabled = it
                    }
                )
                IOSSettingsActionRow(
                    title = "AI Service",
                    subtitle = "What Writing Tools uses. Your own works with any OpenAI-compatible server, including a model running on your computer (LM Studio, Ollama).",
                    trailingText = if (aiProvider == "custom") aiPreset.label.substringBefore(" (") else "Google Gemini",
                    onClick = {
                        val presets = org.iosclone.keyboard.writingtools.AiPresets.all
                        sheetSpec = IOSActionSheetSpec(
                            title = "AI Service",
                            options = listOf("Google Gemini") + presets.map { it.label },
                            selectedIndex = if (aiProvider == "custom") 1 + presets.indexOf(aiPreset) else 0
                        ) { which ->
                            if (which == 0) {
                                aiProvider = "gemini"
                            } else {
                                val p = presets[which - 1]
                                if (p != aiPreset) {
                                    // Fill in the service's address and model; a local server keeps
                                    // the computer address already typed if it's on the same port.
                                    val keepUrl = p.localPort != null && customUrl.contains(":${p.localPort}")
                                    if (!keepUrl) prefs.customAiBaseUrl = p.baseUrl
                                    if (p.model.isNotBlank() || p.id == "other" || p.id == "lmstudio") prefs.customAiModel = p.model
                                    // A key belongs to one service: don't send it to another.
                                    prefs.customAiKey = ""
                                    prefs.aiPreset = p.id
                                }
                                aiPreset = p
                                customUrl = prefs.customAiBaseUrl; customModel = prefs.customAiModel
                                customKeySet = prefs.customAiKey.isNotBlank()
                                aiProvider = "custom"
                            }
                            prefs.aiProvider = aiProvider
                            prefs.writingToolsSetupDeclined = false
                        }
                    }
                )
                if (aiProvider == "custom") {
                    val local = aiPreset.localPort != null
                    IOSSettingsActionRow(
                        title = "Server Address",
                        subtitle = customUrl.ifBlank {
                            if (local) "Your computer's address, e.g. {0}".replace("{0}", "http://192.168.1.20:${aiPreset.localPort}/v1")
                            else "e.g. https://api.openai.com/v1 or http://192.168.1.20:11434/v1"
                        },
                        onClick = {
                            alertSpec = IOSAlertSpec(
                                title = "Server Address",
                                message = if (local) "Type your computer's IP address (e.g. 192.168.1.20). The phone and the computer need to be on the same Wi-Fi, and the server has to accept connections from the network."
                                    else "The address up to /v1. OpenAI: https://api.openai.com/v1 · OpenRouter: https://openrouter.ai/api/v1 · Ollama on your computer: http://<computer's IP>:11434/v1",
                                inputInitial = customUrl, inputHint = if (local) "192.168.1.20" else "https://…/v1",
                                confirmText = "Save", dismissText = "Cancel",
                                onConfirm = { v ->
                                    prefs.customAiBaseUrl = org.iosclone.keyboard.writingtools.AiPresets.normalizeUrl(v, aiPreset)
                                    customUrl = prefs.customAiBaseUrl
                                }
                            )
                        }
                    )
                    IOSSettingsActionRow(
                        title = "Model",
                        trailingText = if (loadingModels == "custom") "Loading models…" else customModel.ifBlank { "Not Set" },
                        onClick = {
                            pickModel("custom", prefs.customAiKey, prefs.customAiBaseUrl, customModel) { v ->
                                prefs.customAiModel = v; customModel = prefs.customAiModel
                            }
                        }
                    )
                    if (!local) IOSSettingsActionRow(
                        title = "API Key",
                        trailingText = if (customKeySet) "Configured" else if (aiPreset.keyPage != null) "Not Set" else "Optional",
                        onClick = {
                            val page = aiPreset.keyPage
                            alertSpec = IOSAlertSpec(
                                title = "API Key",
                                message = if (page != null) "Paste the key from your {0} account. Get Key opens the page where you make one.".replace("{0}", aiPreset.label)
                                    else "Only if the service needs one. Local servers usually don't.",
                                inputInitial = prefs.customAiKey, inputHint = "sk-…", inputPassword = true,
                                confirmText = "Save", dismissText = "Cancel",
                                neutralText = if (page != null) "Get Key" else null,
                                onConfirm = { v -> prefs.customAiKey = v; customKeySet = prefs.customAiKey.isNotBlank() },
                                onNeutral = {
                                    if (page != null) try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    } catch (_: Exception) {}
                                }
                            )
                        }
                    )
                }
                if (aiProvider != "custom" && geminiApiKey.isNotBlank()) IOSSettingsActionRow(
                    title = "Gemini Model",
                    subtitle = "Pick from the models your key can use right now",
                    trailingText = if (loadingModels == "gemini") "Loading models…" else geminiModelName,
                    onClick = {
                        pickModel("gemini", prefs.geminiApiKey, "", geminiModelName) { v ->
                            prefs.geminiModel = v; geminiModelName = prefs.geminiModel
                        }
                    }
                )
                if (aiProvider != "custom") IOSSettingsActionRow(
                    title = "Gemini API Key",
                    trailingText = if (geminiApiKey.isNotBlank()) "Configured" else "Not Set",
                    onClick = {
                        alertSpec = IOSAlertSpec(
                            title = "Gemini API Key",
                            message = "Enter your Google Gemini API key to power Apple Intelligence Writing Tools with zero battery drain.",
                            inputInitial = prefs.geminiApiKey,
                            inputHint = "Paste Gemini API Key",
                            inputPassword = true,
                            confirmText = "Save",
                            dismissText = "Cancel",
                            neutralText = "Get Key",
                            onConfirm = { key ->
                                prefs.geminiApiKey = key.trim()
                                geminiApiKey = key.trim()
                                prefs.writingToolsSetupDeclined = false
                                Toast.makeText(context, org.iosclone.keyboard.i18n.tr("API Key saved"), Toast.LENGTH_SHORT).show()
                            },
                            onNeutral = {
                                try {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey")).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                } catch (_: Exception) {}
                            }
                        )
                    }
                )
                IOSSettingsActionRow(
                    title = "Text Replacement",
                    trailingText = "${replacements.getAllShortcuts().size}",
                    onClick = {
                        val all = replacements.getAllShortcuts().toList()
                        sheetSpec = IOSActionSheetSpec(
                            title = "Text Replacement",
                            options = listOf("Add Shortcut…") + all.map { (k, v) -> "$k  →  $v" }
                        ) { which ->
                            if (which == 0) {
                                alertSpec = IOSAlertSpec(
                                    title = "New Shortcut",
                                    message = "Type it as  shortcut = phrase  (e.g. omw = On my way!)",
                                    inputHint = "omw = On my way!",
                                    inputInitial = "",
                                    confirmText = "Save",
                                    dismissText = "Cancel",
                                    onConfirm = { raw ->
                                        val parts = raw.split("=", limit = 2).map { it.trim() }
                                        if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) {
                                            replacements.addOrUpdateShortcut(parts[0], parts[1])
                                            Toast.makeText(context, org.iosclone.keyboard.i18n.tr("Shortcut saved"), Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, org.iosclone.keyboard.i18n.tr("Use: shortcut = phrase"), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                )
                            } else {
                                val (k, v) = all[which - 1]
                                alertSpec = IOSAlertSpec(
                                    title = "Delete “$k”?",
                                    message = v,
                                    confirmText = "Delete",
                                    dismissText = "Cancel",
                                    destructive = true,
                                    onConfirm = { replacements.deleteShortcut(k) }
                                )
                            }
                        }
                    },
                    showDivider = false
                )
            }

            PrivacySection(prefs)

            IOSSectionHeader(title = "Dictation")
            IOSGroupedCard {
                IOSSettingsToggleRow(
                    title = "Enable Dictation",
                    subtitle = "Shows the mic under the keys",
                    checked = dictationEnabled,
                    onCheckedChange = {
                        dictationEnabled = it
                        prefs.dictationEnabled = it
                    }
                )
                IOSSettingsActionRow(
                    title = "Engine",
                    trailingText = when (dictationEngine) {
                        org.iosclone.keyboard.dictation.VoiceDictationEngine.Engine.AUTO -> "Automatic"
                        org.iosclone.keyboard.dictation.VoiceDictationEngine.Engine.OFFLINE -> "Offline (Vosk)"
                        org.iosclone.keyboard.dictation.VoiceDictationEngine.Engine.GOOGLE -> "Google"
                    },
                    onClick = {
                        val engines = org.iosclone.keyboard.dictation.VoiceDictationEngine.Engine.entries
                        sheetSpec = IOSActionSheetSpec(
                            title = "Dictation Engine",
                            options = listOf("Automatic (offline model if downloaded, else Google)", "Offline (Vosk, private, no internet)", "Google speech service"),
                            selectedIndex = engines.indexOf(dictationEngine)
                        ) { which ->
                            dictationEngine = engines[which]
                            prefs.dictationEngine = engines[which]
                        }
                    }
                )
                if (org.iosclone.keyboard.dictation.VoskModels.hasHighAccuracy(voiceLocale)) {
                    IOSSettingsToggleRow(
                        title = "High-Accuracy Model",
                        subtitle = "128 MB instead of 40 MB; better with numbers, names and fast speech, uses more memory",
                        checked = voiceHq,
                        onCheckedChange = {
                            voiceHq = it
                            prefs.voskHighAccuracy = it
                            org.iosclone.keyboard.dictation.VoskModels.preferHighAccuracy = it
                            org.iosclone.keyboard.dictation.VoskSession.release()
                            voiceModelReady = org.iosclone.keyboard.dictation.VoskModels.isReady(context, voiceLocale)
                        }
                    )
                }
                val modelInfo = voiceHq.let { org.iosclone.keyboard.dictation.VoskModels.info(voiceLocale) } // re-read when the toggle changes
                if (modelInfo != null) {
                    IOSSettingsActionRow(
                        title = "Offline Voice Model",
                        subtitle = when {
                            voiceModelProgress in 0..99 -> "Downloading… $voiceModelProgress%"
                            voiceModelReady -> "${prefs.activeLanguage.localName} ready · works without internet"
                            else -> "${prefs.activeLanguage.localName} · ${modelInfo.sizeMb} MB download (Vosk, open source)"
                        },
                        trailingText = if (voiceModelReady) "Delete" else if (voiceModelProgress >= 0) null else "Download",
                        showChevron = false,
                        onClick = {
                            if (voiceModelProgress in 0..99) return@IOSSettingsActionRow
                            if (voiceModelReady) {
                                org.iosclone.keyboard.dictation.VoskModels.delete(context, voiceLocale)
                                org.iosclone.keyboard.dictation.VoskSession.release()
                                voiceModelReady = false
                            } else {
                                voiceModelProgress = 0
                                uiScope.launch {
                                    val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        org.iosclone.keyboard.dictation.VoskModels.download(context, voiceLocale) { p ->
                                            uiScope.launch { voiceModelProgress = p }
                                        }
                                    }
                                    voiceModelProgress = -1
                                    voiceModelReady = ok
                                    Toast.makeText(context, if (ok) "Offline dictation is ready" else "Download failed — check your connection", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    )
                }
                IOSSettingsToggleRow(
                    title = "Auto-Capitalization",
                    subtitle = "Capitalize the first word of each dictated sentence",
                    checked = dictationAutoPunctuation,
                    onCheckedChange = {
                        dictationAutoPunctuation = it
                        prefs.dictationAutoPunctuation = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "AI Voice Cleanup",
                    subtitle = "Remove filler words and fix grammar using Gemini",
                    checked = aiVoiceCleanup,
                    onCheckedChange = {
                        aiVoiceCleanup = it
                        prefs.aiVoiceCleanupEnabled = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Benglish Voice Typing",
                    subtitle = "Speak Bengali or English and output Romanized Benglish",
                    checked = benglishVoice,
                    onCheckedChange = {
                        benglishVoice = it
                        prefs.benglishVoiceEnabled = it
                    }
                )
                IOSSettingsActionRow(
                    title = "Dictation Commands",
                    showDivider = false,
                    onClick = {
                        alertSpec = IOSAlertSpec(
                            title = "Dictation Commands",
                            message = "Punctuation: period, comma, exclamation point, question mark, dollar sign, open / close parenthesis, quote / end quote, colon, semicolon, hashtag.\n\nFormatting: cap, caps on / off, all caps, all caps on / off, no caps on / off, no space, no space on / off, new line, new paragraph.\n\nEditing: delete word, select all, clear all.\n\nStop: tap the mic, say “stop dictation”, or stay silent for 30 seconds."
                        )
                    }
                )
            }

            }
            if (t == SettingsTab.LANGUAGES) {
            // Section 5: Languages & Layouts
            IOSSectionHeader(title = "Languages & Layouts")
            IOSGroupedCard {
                IOSSettingsActionRow(
                    title = "Keyboards",
                    subtitle = "Add more than one to get the globe key",
                    trailingText = "${enabledLanguages.size}",
                    onClick = { showLanguagePicker = true },
                    showDivider = true
                )
                IOSSettingsActionRow(
                    title = "Layout Editor",
                    subtitle = "Drag keys to rearrange them, or pick Colemak, Dvorak and more",
                    trailingText = if (LanguageLayout.entries.any { prefs.customLetterRows(it) != null }) "Custom" else "Standard",
                    onClick = { showLayoutEditor = true },
                    showDivider = true
                )
                IOSSettingsActionRow(
                    title = "Downloaded Languages",
                    subtitle = "See and delete autocorrect and prediction downloads",
                    trailingText = downloadedItems.takeIf { it.isNotEmpty() }?.let { org.iosclone.keyboard.settings.DownloadedPacks.size(org.iosclone.keyboard.settings.DownloadedPacks.totalBytes(it)) },
                    onClick = { downloadedItems = org.iosclone.keyboard.settings.DownloadedPacks.list(context); showDownloads = true },
                    showDivider = true
                )
                IOSSettingsToggleRow(
                    title = "Multilingual Typing",
                    subtitle = "Type in any of your keyboards' languages without switching",
                    checked = multilingual,
                    onCheckedChange = {
                        multilingual = it
                        prefs.multilingualTyping = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Dedicated Number Row",
                    subtitle = "Display 5th row with numbers 1-0 above QWERTY",
                    checked = showNumberRow,
                    onCheckedChange = {
                        showNumberRow = it
                        prefs.showNumberRow = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Comma Key (,) Near Spacebar",
                    subtitle = "Place a comma key left of the spacebar",
                    checked = showCommaKey,
                    onCheckedChange = {
                        showCommaKey = it
                        prefs.showCommaKey = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Period Key (.) Near Spacebar",
                    subtitle = "Place full-stop key next to spacebar",
                    checked = showPeriodKey,
                    onCheckedChange = {
                        showPeriodKey = it
                        prefs.showPeriodKey = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Gboard-Style Symbols",
                    subtitle = "Number and symbol pages laid out like Gboard instead of iOS",
                    checked = gboardSymbols,
                    onCheckedChange = { gboardSymbols = it; prefs.gboardSymbols = it }
                )
                IOSSettingsToggleRow(
                    title = "Keys Below the Keyboard",
                    subtitle = "Globe, emoji and mic under the keys like iOS. Off: they move into the bottom row and the space below goes away",
                    checked = keysBelow,
                    onCheckedChange = { keysBelow = it; prefs.keysBelowKeyboard = it }
                )
                IOSSettingsToggleRow(
                    title = "Tools Key (⋮)",
                    subtitle = if (!keysBelow) "One ⋮ key instead of the globe, emoji and mic in the bottom row. Tap it for a small bar with every tool"
                        else "Turn off Keys Below the Keyboard to use it: one ⋮ key then holds the globe, emoji, mic and more",
                    enabled = !keysBelow,
                    checked = toolsKey,
                    onCheckedChange = { toolsKey = it; prefs.toolsKey = it }
                )
                IOSSettingsToggleRow(
                    title = "Long-Press for Numbers",
                    subtitle = "Hold q–p for 1–0, with small hints on the keys",
                    checked = longPressNumbers,
                    onCheckedChange = { longPressNumbers = it; prefs.longPressNumbers = it }
                )
                IOSSettingsToggleRow(
                    title = "Emoji Key in Keyboard",
                    subtitle = if (keysBelow) "Next to 123 in the bottom row instead of below the keys"
                        else if (toolsKey) "In the ⋮ Tools key (Keys Below the Keyboard is off)"
                        else "Already in the bottom row (Keys Below the Keyboard is off)",
                    enabled = keysBelow,
                    checked = emojiKeyInRow || !keysBelow,
                    onCheckedChange = {
                        emojiKeyInRow = it
                        prefs.emojiKeyInRow = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Microphone Key",
                    subtitle = "Show the dictation key below the keys",
                    checked = showMicKey,
                    onCheckedChange = {
                        showMicKey = it
                        prefs.showMicKey = it
                    },
                    showDivider = false
                )
            }
            KeysPopupsSection(prefs, dialogs, popupDelay = longPressDelay,
                onPopupDelay = { longPressDelay = it; prefs.longPressDelayMs = it },
                onQuickSymbols = { longPressNumbers = true; longPressDelay = prefs.longPressDelayMs })
            WordListsSection(prefs, dialogs)

            }
            if (t == SettingsTab.TOOLS) {
            // Section 6: Clipboard Manager
            IOSSectionHeader(title = "Clipboard Manager")
            IOSGroupedCard {
                IOSSettingsToggleRow(
                    title = "Clipboard History",
                    subtitle = "Save recent clips with pin and delete options",
                    checked = clipboardHistory,
                    onCheckedChange = {
                        clipboardHistory = it
                        prefs.clipboardHistoryEnabled = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Clipboard Button",
                    subtitle = "Opens your history from the prediction bar",
                    checked = showClipboardButton,
                    onCheckedChange = {
                        showClipboardButton = it
                        prefs.showClipboardButton = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Suggest Recent Clipboard in Strip",
                    checked = clipboardAutoSuggest,
                    onCheckedChange = {
                        clipboardAutoSuggest = it
                        prefs.clipboardAutoSuggest = it
                    }
                )
                IOSSettingsToggleRow(
                    title = "Auto-Capture Screenshots & Photos",
                    subtitle = "Add recent screenshots and photos to clipboard",
                    checked = clipboardCaptureScreenshots,
                    onCheckedChange = { enabled ->
                        clipboardCaptureScreenshots = enabled
                        prefs.clipboardCaptureScreenshots = enabled
                        if (enabled) {
                            val perm = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                android.Manifest.permission.READ_MEDIA_IMAGES
                            } else {
                                android.Manifest.permission.READ_EXTERNAL_STORAGE
                            }
                            if (androidx.core.content.ContextCompat.checkSelfPermission(context, perm) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                runCatching { mediaPermLauncher.launch(perm) }
                            }
                        }
                    }
                )
                ClipboardExpiryRow(prefs, dialogs)
                IOSSettingsActionRow(
                    title = "Clear Clipboard History",
                    showChevron = false,
                    onClick = {
                        ClipboardDatabase(context).clearAll()
                        Toast.makeText(context, org.iosclone.keyboard.i18n.tr("Clipboard history cleared"), Toast.LENGTH_SHORT).show()
                    },
                    showDivider = false
                )
            }
            ToolbarSection(prefs, dialogs)

            }
            if (t == SettingsTab.LANGUAGES) {
            // Section 7: Translate (on-device)
            IOSSectionHeader(title = "Translate")
            IOSGroupedCard {
                IOSSettingsToggleRow(
                    title = "Translate in Keyboard",
                    subtitle = "Hold 🌐 or 😀 and choose Translate. Runs on your phone: each language downloads once (about 30 MB), then works offline",
                    checked = translationEnabled,
                    onCheckedChange = {
                        translationEnabled = it
                        prefs.translationEnabled = it
                    }
                )
                IOSSettingsActionRow(
                    title = "Translate From",
                    trailingText = if (sourceLanguage == "auto") "Automatic" else org.iosclone.keyboard.translate.TranslateLanguages.name(sourceLanguage),
                    onClick = {
                        val codes = listOf("auto") + org.iosclone.keyboard.translate.TranslateLanguages.codes
                        sheetSpec = IOSActionSheetSpec(
                            title = "Translate From",
                            options = codes.map { if (it == "auto") "Automatic (the language you type in)" else org.iosclone.keyboard.translate.TranslateLanguages.name(it) },
                            selectedIndex = codes.indexOf(sourceLanguage).coerceAtLeast(0)
                        ) { which ->
                            sourceLanguage = codes[which]
                            prefs.translationSourceLang = codes[which]
                        }
                    }
                )
                IOSSettingsActionRow(
                    title = "Translate To",
                    trailingText = if (targetLanguage == "app") "Same as App Language" else org.iosclone.keyboard.translate.TranslateLanguages.name(targetLanguage),
                    onClick = {
                        val codes = listOf("app") + org.iosclone.keyboard.translate.TranslateLanguages.codes
                        sheetSpec = IOSActionSheetSpec(
                            title = "Translate To",
                            options = codes.map { if (it == "app") "Same as App Language" else org.iosclone.keyboard.translate.TranslateLanguages.name(it) },
                            selectedIndex = codes.indexOf(targetLanguage).coerceAtLeast(0)
                        ) { which ->
                            targetLanguage = codes[which]
                            prefs.translationTargetLang = codes[which]
                        }
                    }
                )
                IOSSettingsToggleRow(
                    title = "Translate Button",
                    subtitle = "Replace the mic key with a Translate key",
                    checked = translateKey,
                    enabled = translationEnabled,
                    showDivider = false,
                    onCheckedChange = { translateKey = it; prefs.translateKey = it }
                )
            }

            }
            if (t == SettingsTab.TOOLS) {
            // Section 8: iOS 26.4 Emojis (Device Adaptive)
            val isNothing = DeviceDetector.isNothingPhone()
            val brandDisplay = DeviceDetector.getBrandDisplayName()
            val shortBrand = DeviceDetector.getShortBrandName()

            IOSSectionHeader(
                title = if (isNothing) "iOS 26.4 Emojis (Nothing Phone)" else "iOS 26.4 Emojis ($shortBrand)"
            )
            IOSGroupedCard {
                // 1.6.0: the font is an optional download (tiny APK).
                IOSSettingsToggleRow(
                    title = "iOS Emoji in Keyboard",
                    subtitle = when {
                        emojiFontBusy -> "Downloading… ({0} MB)".replace("{0}", org.iosclone.keyboard.settings.Packs.sizeMb(context, org.iosclone.keyboard.settings.Packs.EMOJI_FONT).toString())
                        iosEmojiOn && !emojiFontHere -> "Not downloaded yet. Tap to download ({0} MB)".replace("{0}", org.iosclone.keyboard.settings.Packs.sizeMb(context, org.iosclone.keyboard.settings.Packs.EMOJI_FONT).toString())
                        else -> "Apple-style emoji in the emoji keyboard and predictions"
                    },
                    checked = iosEmojiOn,
                    onCheckedChange = { on ->
                        iosEmojiOn = on; prefs.iosEmojiFont = on
                        org.iosclone.keyboard.emoji.EmojiTextView.reset()
                        if (on && !emojiFontHere) downloadEmojiFont {}
                    }
                )
                if (!isNothing) {
                    val isZFontInstalled = ZFontAutomator.isZFontInstalled(context)
                    IOSSettingsActionRow(
                        title = "🚀 Auto-Apply iOS Emojis on $shortBrand",
                        subtitle = if (isZFontInstalled) "Open AppleColorEmoji in zFont 3 1-tap installer" else "Install zFont 3 & auto-apply font in 1 tap",
                        onClick = { runIosEmojiApply() }
                    )
                    IOSSettingsActionRow(
                        title = "How 1-Tap iOS Emoji Apply Works on $shortBrand",
                        subtitle = "Rootless system guide for $brandDisplay",
                        onClick = {
                            alertSpec = IOSAlertSpec(
                                title = "$brandDisplay iOS Emoji Guide",
                                message = org.iosclone.keyboard.emoji.DeviceDetector.getOEMGuideDetails(),
                                confirmText = "Got It",
                                neutralText = "Install zFont 3",
                                onNeutral = { ZFontAutomator.openPlayStore(context) }
                            )
                        }
                    )
                }

                IOSSettingsActionRow(
                    title = "Export iOS 26.4 Emoji Font",
                    subtitle = "Saves AppleColorEmoji.ttf directly to Downloads",
                    onClick = {
                        if (!emojiFontHere) { runIosEmojiApply(); return@IOSSettingsActionRow }
                        val path = org.iosclone.keyboard.emoji.EmojiStickerHelper.exportEmojiFontToDownloads(context)
                        if (path != null) {
                            alertSpec = IOSAlertSpec(
                                title = "Font Exported Successfully",
                                message = "AppleColorEmoji.ttf was saved to:\n\n$path\n\n${if (isNothing) "You can now apply it using zFont 3 with Shizuku (no root needed on Nothing OS) or Magisk." else "You can now apply it via zFont 3 in 1 tap."}"
                            )
                        } else {
                            Toast.makeText(context, org.iosclone.keyboard.i18n.tr("Failed to export font"), Toast.LENGTH_SHORT).show()
                        }
                    },
                    showDivider = isNothing
                )

                if (isNothing) {
                    IOSSettingsActionRow(
                        title = "How to Apply iOS Emojis on Nothing Phone",
                        subtitle = "3-step rootless guide for Nothing OS & all apps",
                        onClick = {
                            alertSpec = IOSAlertSpec(
                                title = "Nothing Phone iOS Emoji Guide (No Root)",
                                message = "To get authentic iOS emojis inside Notes, Instagram, and all apps system-wide:\n\n1. Tap 'Export iOS 26.4 Emoji Font' above.\n\n2. Install zFont 3 and Shizuku from Google Play.\n\n3. In zFont 3, tap 'Load Custom Font', pick 'iOS_26.4_AppleColorEmoji.ttf' from your Downloads folder, and tap 'Apply (Shizuku)'.\n\nAll apps across Nothing OS (Notes, Instagram, WhatsApp) will now render Apple iOS emojis natively!",
                                confirmText = "Got It"
                            )
                        },
                        showDivider = false
                    )
                }
            }

            // Section 9: Software Update
            IOSSectionHeader(title = "Share Setup")
            IOSGroupedCard {
                IOSSettingsActionRow(
                    title = "Share My Setup",
                    subtitle = "Your theme, layout, key pictures and sounds as one link",
                    onClick = { shareSummary = org.iosclone.keyboard.settings.ShareSetup.summarize(org.iosclone.keyboard.settings.ShareSetup.exportJson(context)) }
                )
                IOSSettingsActionRow(
                    title = "Import a Setup",
                    subtitle = "Use a setup link someone sent you",
                    onClick = {
                        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)
                            ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                        val found = org.iosclone.keyboard.settings.ShareSetup.findCode(clip)
                        if (found != null) offerImport(found)
                        else alertSpec = IOSAlertSpec(
                            title = "Import a Setup", message = "Paste the setup link:",
                            inputInitial = "", inputHint = "ioskeyboard://setup?d=…",
                            confirmText = "Import", dismissText = "Cancel"
                        ) { v -> offerImport(org.iosclone.keyboard.settings.ShareSetup.findCode(v)) }
                    },
                    showDivider = false
                )
            }

            }
            if (t == SettingsTab.ABOUT) {
            IOSSectionHeader(title = "Software Update")
            IOSGroupedCard {
                IOSSettingsActionRow(
                    title = "Software Update",
                    subtitle = if (updateProgress in 0..99) "Downloading update: $updateProgress%…" else updateSubtitle,
                    trailingText = when {
                        isCheckingUpdate -> "Checking…"
                        updateProgress in 0..99 -> "$updateProgress%"
                        else -> "Check"
                    },
                    onClick = { runUpdateCheck() }
                )
                IOSSettingsToggleRow(
                    title = "Automatic Updates",
                    subtitle = "Check GitHub for new releases twice a day and install them",
                    checked = autoUpdate,
                    onCheckedChange = {
                        autoUpdate = it
                        prefs.autoUpdateEnabled = it
                        onAutoUpdateChanged(it)
                    },
                    showDivider = autoUpdate
                )
                if (autoUpdate) {
                    IOSSettingsToggleRow(
                        title = "Download on Wi-Fi Only",
                        subtitle = "Saves mobile data (updates are ~20 MB)",
                        checked = autoUpdateWifiOnly,
                        onCheckedChange = {
                            autoUpdateWifiOnly = it
                            prefs.autoUpdateWifiOnly = it
                            onAutoUpdateChanged(autoUpdate)
                        },
                        showDivider = false
                    )
                }
            }

            // Section 10: About & Privacy
            IOSSectionHeader(title = "About & Privacy")
            IOSGroupedCard {
                IOSSettingsActionRow(
                    title = "Privacy",
                    subtitle = "No keylogging, no telemetry",
                    onClick = {
                        alertSpec = IOSAlertSpec(
                            title = "Privacy Guarantee",
                            message = "Typing, learned words and clipboard history stay on your phone. No analytics, no tracking. The only optional network features are Writing Tools (Gemini, with your own key), the one-time Translate language downloads and update checks — each can be turned off."
                        )
                    }
                )
                IOSSettingsActionRow(
                    title = "Credits",
                    subtitle = "Includes fixes from Coopsec161's fork",
                    onClick = {
                        alertSpec = IOSAlertSpec(
                            title = "Credits",
                            message = "Built by qxmcu.\n\nThe bottom-gap fix, German keyboard, auto-capitalization and settings dialog work come from Coopsec161's fork (github.com/Coopsec161/ios-keyboard-android). Thank you!\n\nAutocorrect uses SymSpell by Wolf Garbe (MIT) with word frequencies from Google Books Ngram (CC BY 3.0) and SCOWL.",
                            confirmText = "OK",
                            neutralText = "Open Fork",
                            onNeutral = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Coopsec161/ios-keyboard-android")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } catch (_: Exception) {}
                            }
                        )
                    }
                )
                IOSSettingsActionRow(
                    title = "Legal",
                    subtitle = "Not affiliated with Apple Inc.",
                    onClick = {
                        alertSpec = IOSAlertSpec(
                            title = "Disclaimer",
                            message = "iOS Keyboard for Android is an independent, unofficial open-source project. It is not made, endorsed or sponsored by Apple Inc.\n\nApple, iOS, iPhone, Siri, Apple Intelligence and Liquid Glass are trademarks of Apple Inc. and are used only to describe the style this keyboard follows.\n\nThe code, icons and the round Writing Tools symbol are original work, not Apple assets. Writing Tools uses your own Google Gemini key and is not Apple Intelligence.\n\nProvided as is, without warranty (Apache License 2.0).",
                            confirmText = "OK",
                            neutralText = "Full Text",
                            onNeutral = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/qxmcu/ios-keyboard-android/blob/main/DISCLAIMER.md")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } catch (_: Exception) {}
                            }
                        )
                    }
                )
                IOSSettingsActionRow(
                    title = "Version",
                    trailingText = currentVersion,
                    showChevron = false,
                    onClick = {}
                )
                IOSSettingsActionRow(
                    title = "Open Source License",
                    trailingText = "Apache 2.0",
                    showChevron = false,
                    onClick = {},
                    showDivider = false
                )
            }

            // Section 11: Data Management & Uninstall
            IOSSectionHeader(title = "Data Management & Uninstall")
            IOSGroupedCard {
                IOSSettingsActionRow(
                    title = "Back Up Everything",
                    subtitle = "Settings, themes, key images, shortcuts and learned words → Downloads",
                    onClick = {
                        val saved = org.iosclone.keyboard.settings.FullBackup.saveToDownloads(context)
                        Toast.makeText(context, saved?.let { "Saved to $it" } ?: "Couldn't save the backup", Toast.LENGTH_LONG).show()
                    }
                )
                IOSSettingsActionRow(
                    title = "Restore Backup…",
                    subtitle = "Pick ${org.iosclone.keyboard.settings.FullBackup.FILE_NAME} (e.g. after reinstalling)",
                    onClick = { restoreLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                )
                IOSSettingsActionRow(
                    title = "Backup Learned Data",
                    subtitle = "Saves learned vocabulary and habits to Documents/iOSKeyboard",
                    onClick = {
                        val count = org.iosclone.keyboard.dictionary.UserDictionaryBackupHelper.backup(
                            context,
                            org.iosclone.keyboard.dictionary.UserDictionaryDb.getInstance(context)
                        )
                        Toast.makeText(context, org.iosclone.keyboard.i18n.tr("Backed up $count learned items to Documents/iOSKeyboard"), Toast.LENGTH_LONG).show()
                    }
                )
                IOSSettingsActionRow(
                    title = "Reset Keyboard Dictionary",
                    subtitle = "Deletes every word and phrase the keyboard has learned, and corrections you undid ({0} words)"
                        .replace("{0}", learnedCount.toString()),
                    titleColor = Color(0xFFFF3B30),
                    onClick = {
                        alertSpec = IOSAlertSpec(
                            title = "Reset Keyboard Dictionary?",
                            message = "Autocorrect and predictions go back to how they were when you installed the app. Tip: Backup Learned Data first if you might want them back.",
                            confirmText = "Reset Dictionary",
                            dismissText = "Cancel",
                            destructive = true,
                            onConfirm = {
                                org.iosclone.keyboard.dictionary.DictionaryEngine.shared(context).forgetEverythingLearned()
                                learnedCount = 0
                                Toast.makeText(context, org.iosclone.keyboard.i18n.tr("Learned words deleted"), Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                )
                IOSSettingsActionRow(
                    title = "Uninstall iOS Keyboard",
                    subtitle = "Safely uninstalls app with automatic data backup",
                    titleColor = Color(0xFFFF3B30),
                    showChevron = true,
                    showDivider = false,
                    onClick = {
                        alertSpec = IOSAlertSpec(
                            title = "Uninstall iOS Keyboard?",
                            message = "Your learned vocabulary, autocorrect habits, and custom dictionaries will be safely backed up to Documents/iOSKeyboard so you will NOT lose them if you reinstall.\n\nProceed to uninstall?",
                            confirmText = "Backup & Uninstall",
                            dismissText = "Cancel",
                            destructive = true,
                            onConfirm = {
                                org.iosclone.keyboard.dictionary.UserDictionaryBackupHelper.backup(
                                    context,
                                    org.iosclone.keyboard.dictionary.UserDictionaryDb.getInstance(context)
                                )
                                Toast.makeText(context, org.iosclone.keyboard.i18n.tr("Autocorrect data preserved. Launching uninstaller..."), Toast.LENGTH_SHORT).show()
                                val uninstallIntent = Intent(Intent.ACTION_DELETE).apply {
                                    data = android.net.Uri.parse("package:${context.packageName}")
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                                context.startActivity(uninstallIntent)
                            }
                        )
                    }
                )
            }

            }
            Spacer(modifier = Modifier.navigationBarsPadding().height(118.dp))
        }
        }
        }
        SettingsTabBar(tab, { picked ->
            // Like iOS: tapping the tab you are on scrolls it back to the top.
            if (picked == tab) scope.launch { scrollStates.getValue(picked).animateScrollTo(0) } else tab = picked
        }, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp))

        if (showLanguagePicker) {
            IOSMultiSelectSheet(
                title = "Keyboards",
                options = LanguageLayout.entries.map { it.localName },
                selected = enabledLanguages.map { LanguageLayout.entries.indexOf(it) }.toSet(),
                onDone = { picked ->
                    val list = picked.sorted().map { LanguageLayout.entries[it] }.ifEmpty { listOf(LanguageLayout.QWERTY) }
                    enabledLanguages = list
                    prefs.enabledLanguages = list
                    if (prefs.activeLanguage !in list) prefs.activeLanguage = list.first()
                    showLanguagePicker = false
                }
            )
        }
        if (showFontSheet) {
            val opts = remember(fontListTick) { fontOptions() }
            KeyFontSheet(
                fonts = opts,
                selected = fontChoice.takeIf { c -> opts.any { it.id == c } } ?: "system",
                onPick = { f -> fontChoice = f.id; prefs.keyFont = f.id },
                onDelete = { f ->
                    alertSpec = IOSAlertSpec(
                        title = org.iosclone.keyboard.i18n.tr("Delete {0}?").replace("{0}", f.name),
                        message = if (f.id == fontChoice) "The keys go back to the Default font." else null,
                        confirmText = "Delete", dismissText = "Cancel", destructive = true
                    ) {
                        org.iosclone.keyboard.settings.CustomFonts.list(context).firstOrNull { it.id == f.id }?.let { org.iosclone.keyboard.settings.CustomFonts.delete(context, it) }
                        if (fontChoice == f.id) { fontChoice = "system"; prefs.keyFont = "system" }
                        fontListTick++
                    }
                },
                onImport = { fontLauncher.launch(arrayOf("font/ttf", "font/otf", "font/sfnt", "application/x-font-ttf", "application/x-font-otf", "application/font-sfnt", "application/vnd.ms-opentype", "application/octet-stream")) },
                onDone = { showFontSheet = false }
            )
        }
        shareSummary?.let { sm ->
            ShareSetupSheet(
                summary = sm,
                onCopy = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("iOS Keyboard setup", org.iosclone.keyboard.settings.ShareSetup.exportLink(context)))
                    Toast.makeText(context, org.iosclone.keyboard.i18n.tr("Link copied"), Toast.LENGTH_SHORT).show()
                },
                onShare = {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, org.iosclone.keyboard.settings.ShareSetup.shareText(context))
                    try { context.startActivity(android.content.Intent.createChooser(send, org.iosclone.keyboard.i18n.tr("Share My Setup")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
                },
                onDone = { shareSummary = null }
            )
        }
        if (showLayoutEditor) {
            LayoutEditorSheet(prefs, appearance) { showLayoutEditor = false }
        }
        if (showDownloads) {
            DownloadedLanguagesSheet(
                items = downloadedItems,
                onDelete = { item ->
                    val name = item.language?.shortName ?: org.iosclone.keyboard.i18n.tr("iOS Emoji")
                    val inUse = item.language != null && item.language in enabledLanguages
                    alertSpec = IOSAlertSpec(
                        title = org.iosclone.keyboard.i18n.tr("Delete {0}?").replace("{0}", name),
                        message = when {
                            item.isEmojiFont -> "The keyboard goes back to your phone's own emoji. You can download the iOS emoji again any time."
                            inUse -> "{0} stays in your keyboards. Its autocorrect and predictions download again the next time you switch to it."
                            else -> "Frees {0}. It downloads again if you add this language back."
                        }.let { org.iosclone.keyboard.i18n.tr(it) }
                            .replace("{0}", if (inUse) name else org.iosclone.keyboard.settings.DownloadedPacks.size(item.bytes)),
                        confirmText = "Delete", dismissText = "Cancel", destructive = true
                    ) {
                        org.iosclone.keyboard.settings.DownloadedPacks.delete(context, item)
                        if (item.isEmojiFont) { iosEmojiOn = false; emojiFontHere = false }
                        downloadedItems = org.iosclone.keyboard.settings.DownloadedPacks.list(context)
                    }
                },
                onDone = { showDownloads = false }
            )
        }
        updateState?.let { st ->
            UpdateSheet(
                state = st,
                onUpdate = { retryUpdate?.invoke() },
                onLater = { updateState = null },
                onOpenPermission = { AppUpdateChecker.openInstallPermissionSettings(context) }
            )
        }
        // Back from "Install unknown apps" with it allowed: carry on installing by itself.
        val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
        androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
            val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
                val st = updateState
                val apk = pendingApk
                if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME && st is UpdateState.NeedsPermission && apk != null &&
                    !AppUpdateChecker.needsInstallPermission(context)) {
                    pendingApk = null
                    updateState = UpdateState.Installing(st.version)
                    AppUpdateChecker.installDownloaded(context, apk) { err -> updateState = UpdateState.Failed(st.version, err) }
                }
            }
            lifecycleOwner.lifecycle.addObserver(obs)
            onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
        }
        // 1.6.3 sheets (Colour Editor, Toolbar Tools, Custom Layouts) over the whole screen.
        overlay?.let { sheet ->
            androidx.activity.compose.BackHandler { overlay = null }
            sheet()
        }
        sheetSpec?.let { spec ->
            IOSActionSheet(spec) { sheetSpec = null }
        }
        alertSpec?.let { spec ->
            // Only close this alert: a button may already have opened the next one.
            IOSAlertDialog(spec) { if (alertSpec === spec) alertSpec = null }
        }
    }
    }
}

/** Only the newest version's notes, as plain text (the release body holds the whole history). */
internal fun latestNotes(notes: String): String {
    val sections = notes.split(Regex("(?m)^## ")).filter { it.isNotBlank() }
    val first = sections.firstOrNull()?.substringAfter('\n') ?: notes
    val plain = first
        .replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")   // [text](url) -> text
        .replace(Regex("[*`>]"), "")
        .replace(Regex("(?m)^#+ *"), "")
        .replace(Regex("(?m)^ *- "), "• ")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
    return if (plain.length > 1400) plain.take(1400).substringBeforeLast('\n') + "\n…" else plain
}

/** Is the keyboard turned on in Android settings, and is it the one in use? */
private fun keyboardState(context: Context): Pair<Boolean, Boolean> {
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    val enabled = imm?.enabledInputMethodList?.any { it.packageName == context.packageName } == true
    val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
    return enabled to current.startsWith(context.packageName + "/")
}

/**
 * Top of Settings: live setup status (turn on → choose → done) and a field to try
 * the keyboard without leaving the app. Re-checks every second while visible, so it
 * updates as soon as the user comes back from Android's settings or the picker.
 */
@Composable
private fun KeyboardStatusCard() {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    var state by remember { mutableStateOf(keyboardState(context)) }
    // Only while the screen is showing (no polling in the background).
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) {
                state = keyboardState(context)
                kotlinx.coroutines.delay(1000)
            }
        }
    }
    val (enabled, selected) = state
    val green = Color(0xFF34C759)
    val text = if (dark) IOSDarkText else IOSLightText
    val sub = if (dark) IOSDarkTextSecondary else IOSLightTextSecondary

    IOSSectionHeader(title = "Setup")
    IOSGroupedCard {
        @Composable
        fun step(n: Int, title: String, done: Boolean, action: String, onClick: () -> Unit, divider: Boolean) {
            androidx.compose.foundation.layout.Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (!done) Modifier.clickable(onClick = onClick) else Modifier)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (done) glassAccent(dark) else glassCapsule(dark)),
                    contentAlignment = androidx.compose.ui.Alignment.Center
                ) {
                    Text(if (done) "✓" else "$n", color = if (done) (if (dark) Color.Black else Color.White) else text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(title, fontSize = 16.sp, color = text, modifier = Modifier.weight(1f).padding(start = 12.dp))
                if (!done) GlassCapsuleButton(action, onClick = onClick)
                else Text("Done", fontSize = 15.sp, color = sub)
            }
            if (divider) androidx.compose.material3.HorizontalDivider(
                modifier = Modifier.padding(start = 54.dp), thickness = 0.5.dp,
                color = if (dark) IOSDarkSeparator else IOSLightSeparator
            )
        }
        step(1, "Turn on iOS Keyboard", enabled, "Open Settings", {
            context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, true)
        step(2, "Choose it as your keyboard", selected, "Choose", {
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showInputMethodPicker()
        }, true)
        // 3. Try it here
        var sample by remember { mutableStateOf("") }
        androidx.compose.foundation.text.BasicTextField(
            value = sample,
            onValueChange = { sample = it },
            textStyle = androidx.compose.ui.text.TextStyle(color = text, fontSize = 16.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(glassAccent(dark)),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(glassCapsule(dark))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    if (sample.isEmpty()) Text("Try the keyboard here…", fontSize = 16.sp, color = sub)
                    inner()
                }
            }
        )
    }
}

/**
 * "Settings: 6 · Custom layouts: 1 · Key font: Gloock", then what stays. Only what the link
 * really has is listed; the parts come from one translated message, so every language reads right.
 */
private fun importMessage(sm: org.iosclone.keyboard.settings.ShareSetup.Summary): String {
    val full = org.iosclone.keyboard.i18n.tr("Settings: {0} · Key pictures: {1} · Custom layouts: {2}\n\nYour keyboard's look and layout are replaced. Your words, AI keys and clipboard stay as they are.")
    val head = full.substringBefore("\n\n")
    val tail = full.substringAfter("\n\n", "")
    val settings = head.substring(0, (head.indexOf("{0}") + 3).coerceAtMost(head.length)).replace("{0}", sm.settings.toString())
    val parts = listOfNotNull(
        settings,
        sm.layouts.takeIf { it > 0 }?.let { org.iosclone.keyboard.i18n.tr("Custom layouts: {0}").replace("{0}", it.toString()) },
        sm.images.takeIf { it > 0 }?.let { org.iosclone.keyboard.i18n.tr("Key pictures: {0}").replace("{0}", it.toString()) },
        sm.font?.let { org.iosclone.keyboard.i18n.tr("Key font: {0}").replace("{0}", it) }
    )
    return parts.joinToString("\n") + if (tail.isNotEmpty()) "\n\n" + tail else ""
}
