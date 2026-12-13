package org.iosclone.keyboard.dictation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Dictation with two engines:
 *  - **Offline (Vosk)** — open-source on-device recognition; works on every phone once
 *    the ~40 MB language model is downloaded (Settings › Dictation).
 *  - **Google** — Android's speech service, when the phone has one.
 * "Automatic" uses the offline model when downloaded, otherwise Google, and says so
 * clearly when neither is available instead of pretending to listen.
 *
 * Text goes through [DictationCommandProcessor] (iOS punctuation / formatting
 * commands). Dictation stops on mic tap, "stop dictation", or 30 s of silence.
 */
class VoiceDictationEngine(private val context: Context) {

    enum class Engine { AUTO, OFFLINE, GOOGLE }
    enum class VoiceCommand { DELETE_LAST_WORD, SELECT_ALL, CLEAR_ALL, NEW_LINE, NEW_PARAGRAPH, STOP }

    private val tag = "VoiceDictation"
    private val main = Handler(Looper.getMainLooper())
    private var locale = "en-US"
    private var speechRecognizer: SpeechRecognizer? = null
    private var vosk: VoskSession? = null
    private val commandProcessor = DictationCommandProcessor()
    private var lastSpeechAt = 0L

    var isDictationActive = false
        private set

    /** Which engine the user picked (Settings › Dictation › Engine). */
    var enginePreference: () -> Engine = { Engine.AUTO }
    var textBeforeProvider: (() -> String)? = null
    var autoCapitalize = true

    var onTextRecognized: ((String) -> Unit)? = null
    var onPartialTextRecognized: ((String) -> Unit)? = null
    var onCommandRecognized: ((VoiceCommand) -> Unit)? = null
    var onDictationStateChanged: ((Boolean) -> Unit)? = null
    var onStatusChanged: ((String) -> Unit)? = null
    var onRmsChanged: ((Float) -> Unit)? = null
    var onPermissionNeeded: (() -> Unit)? = null
    /** No engine can run; [message] explains what to do (e.g. download the offline model). */
    var onUnavailable: ((String) -> Unit)? = null

    private val spokenEmojis = mapOf(
        "smile emoji" to "😊", "smiley emoji" to "😊", "heart emoji" to "❤️", "love emoji" to "❤️",
        "laughing emoji" to "😂", "crying laughing emoji" to "😂", "fire emoji" to "🔥", "thumbs up emoji" to "👍",
        "thumbs down emoji" to "👎", "crying emoji" to "😭", "skull emoji" to "💀", "star emoji" to "⭐",
        "party emoji" to "🎉", "rocket emoji" to "🚀", "pray emoji" to "🙏", "eyes emoji" to "👀"
    )

    fun hasAudioPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun googleAvailable(): Boolean = try { SpeechRecognizer.isRecognitionAvailable(context) } catch (_: Throwable) { false }

    /** Prefer Google recognizer when Benglish/mixed speech mode is enabled (supports bn-IN + live RMS). */
    var preferGoogleInAuto: Boolean = false

    /** Engine that would run right now for [localeCode], or null when none can. */
    fun resolveEngine(localeCode: String): Engine? {
        val offlineReady = VoskModels.isReady(context, localeCode)
        return when (enginePreference()) {
            Engine.OFFLINE -> if (offlineReady) Engine.OFFLINE else null
            Engine.GOOGLE -> if (googleAvailable()) Engine.GOOGLE else null
            Engine.AUTO -> when {
                preferGoogleInAuto && googleAvailable() -> Engine.GOOGLE
                offlineReady -> Engine.OFFLINE
                googleAvailable() -> Engine.GOOGLE
                else -> null
            }
        }
    }

    /**
     * Returns true when a phone/VoIP call is active or another app is actively capturing
     * microphone audio (ignoring silenced sessions, REMOTE_SUBMIX, and passive HOTWORD listeners).
     */
    fun isMicrophoneBusy(): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
                ?: return false
            val mode = am.mode
            if (mode == android.media.AudioManager.MODE_IN_CALL ||
                mode == android.media.AudioManager.MODE_IN_COMMUNICATION ||
                mode == android.media.AudioManager.MODE_RINGTONE ||
                mode >= 4
            ) {
                return true
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                val configs = am.activeRecordingConfigurations
                val busy = configs.any { cfg ->
                    val silenced = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        cfg.isClientSilenced
                    } else false
                    val src = cfg.clientAudioSource
                    !silenced && src != android.media.MediaRecorder.AudioSource.REMOTE_SUBMIX && src < 1997
                }
                if (busy) return true
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    fun startListening(localeCode: String = "en-US") {
        locale = localeCode
        if (!hasAudioPermission()) { onPermissionNeeded?.invoke(); return }
        if (isMicrophoneBusy()) {
            onUnavailable?.invoke("Microphone is in use by another app")
            return
        }
        val engine = resolveEngine(localeCode)
        if (engine == null) {
            val size = VoskModels.info(localeCode)?.sizeMb
            onUnavailable?.invoke(
                if (size != null) "Download the offline voice model (${size} MB) in Settings › Dictation"
                else "No speech recognition on this phone for this language"
            )
            return
        }
        isDictationActive = true
        commandProcessor.reset()
        noteSpeech()
        onDictationStateChanged?.invoke(true)
        onStatusChanged?.invoke(if (engine == Engine.OFFLINE) "Loading…" else "Listening…")
        if (engine == Engine.OFFLINE) startVosk() else startGoogle()
    }

    fun stopListening() {
        val wasActive = isDictationActive
        isDictationActive = false
        main.removeCallbacksAndMessages(null)
        vosk?.stop(); vosk = null
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        if (wasActive) onDictationStateChanged?.invoke(false)
    }

    fun destroy() {
        stopListening()
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        speechRecognizer = null
        VoskSession.release()
    }

    // ------------------------------------------------------------------ Vosk

    private fun startVosk() {
        vosk = VoskSession(
            context, locale,
            onPartial = { if (isDictationActive) { noteSpeech(); onPartialTextRecognized?.invoke(it) } },
            onFinal = { if (isDictationActive) processDictatedSpeech(it) },
            onError = { msg -> fail(msg) },
            onReady = { if (isDictationActive) onStatusChanged?.invoke("Listening…") }
        ).also { it.start() }
    }

    // ------------------------------------------------------------------ Google

    private fun startGoogle() {
        if (!isDictationActive) return
        if (silentTooLong()) { silenceStop.run(); return }
        try {
            if (speechRecognizer == null) {
                // The standard recognizer (cloud or on-device, the phone decides). Forcing the
                // on-device one fails silently on phones without its language pack.
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                speechRecognizer?.setRecognitionListener(listener)
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            Log.e(tag, "Google recognizer failed to start", e)
            fallbackOrFail("Speech service couldn’t start")
        }
    }

    private fun restartGoogle(delay: Long) = main.postDelayed({ if (isDictationActive) startGoogle() }, delay)

    /** Google failed for good: switch to the offline model if it is there. */
    private fun fallbackOrFail(reason: String) {
        if (VoskModels.isReady(context, locale) && enginePreference() != Engine.GOOGLE) {
            try { speechRecognizer?.cancel() } catch (_: Exception) {}
            onStatusChanged?.invoke("Loading…")
            startVosk()
        } else {
            val size = VoskModels.info(locale)?.sizeMb
            fail(if (size != null) "$reason. Download the offline voice model ($size MB) in Settings › Dictation" else reason)
        }
    }

    private fun fail(message: String) {
        stopListening()
        onUnavailable?.invoke(message)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { onStatusChanged?.invoke("Listening…") }
        override fun onBeginningOfSpeech() { noteSpeech() }
        override fun onRmsChanged(rmsdB: Float) { onRmsChanged?.invoke(rmsdB) }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!p.isNullOrBlank()) { noteSpeech(); onPartialTextRecognized?.invoke(p) }
        }

        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!text.isNullOrBlank()) processDictatedSpeech(text)
            restartGoogle(100) // continuous dictation
        }

        override fun onError(error: Int) {
            if (!isDictationActive) return
            Log.w(tag, "SpeechRecognizer error $error")
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> restartGoogle(150)
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> { try { speechRecognizer?.cancel() } catch (_: Exception) {}; restartGoogle(400) }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { stopListening(); onPermissionNeeded?.invoke() }
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                    fallbackOrFail("No connection to the speech service")
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                    if (locale == "bn-IN") {
                        locale = "en-IN"
                        restartGoogle(150)
                    } else {
                        fallbackOrFail("The speech service doesn’t support this language here")
                    }
                }
                SpeechRecognizer.ERROR_AUDIO -> fail("The microphone is busy or unavailable")
                else -> fallbackOrFail("The speech service stopped (error $error)")
            }
        }
    }

    // ------------------------------------------------------------------ text

    private fun processDictatedSpeech(rawText: String) {
        noteSpeech()
        // Editing commands can come inside a phrase ("see you soon delete word"): the words
        // before are typed, then the command runs, then the rest is typed.
        var rest = rawText
        while (true) {
            val m = EDIT_COMMAND.find(rest) ?: break
            val before = rest.substring(0, m.range.first).trim()
            if (before.isNotEmpty()) typeDictated(before)
            else textBeforeProvider?.invoke() // clears the live (spoken-so-far) words first
            val cmd = m.value.lowercase().replace(Regex("\\s+"), " ")
            onCommandRecognized?.invoke(when {
                cmd.startsWith("select") -> VoiceCommand.SELECT_ALL
                cmd.startsWith("clear") || cmd == "delete all" || cmd == "delete everything" -> VoiceCommand.CLEAR_ALL
                else -> VoiceCommand.DELETE_LAST_WORD
            })
            rest = rest.substring(m.range.last + 1).trim()
        }
        if (rest.isNotBlank()) typeDictated(rest)
    }

    /** Tests: as if the recognizer finished a phrase. */
    fun speakForTest(text: String) = processDictatedSpeech(text)

    private fun typeDictated(rawText: String) {
        var text = rawText
        for ((phrase, emoji) in spokenEmojis) text = text.replace(Regex("\\b$phrase\\b", RegexOption.IGNORE_CASE), emoji)
        val out = commandProcessor.process(text, textBeforeProvider?.invoke() ?: "", autoCapitalize)
        if (out.text.isNotEmpty()) onTextRecognized?.invoke(out.text)
        if (out.stop) {
            onCommandRecognized?.invoke(VoiceCommand.STOP)
            stopListening()
        }
    }

    private fun noteSpeech() {
        lastSpeechAt = SystemClock.elapsedRealtime()
        main.removeCallbacks(silenceStop)
        main.postDelayed(silenceStop, SILENCE_TIMEOUT_MS)
    }

    private val silenceStop = Runnable {
        if (isDictationActive) {
            onCommandRecognized?.invoke(VoiceCommand.STOP)
            stopListening()
        }
    }

    private fun silentTooLong() = SystemClock.elapsedRealtime() - lastSpeechAt >= SILENCE_TIMEOUT_MS

    companion object {
        private val EDIT_COMMAND = Regex("""(?i)\b(delete (?:the )?(?:last )?word|delete that|select all|clear all|delete all|delete everything)\b""")

        /** iOS stops dictation after 30 seconds of silence. */
        const val SILENCE_TIMEOUT_MS = 30_000L
    }
}
