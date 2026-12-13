package org.iosclone.keyboard.dictation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Low-latency dictation engine supporting:
 *  - **Direct AudioRecord -> AAC -> Gemini Multimodal (Background Silence-Chunked)**:
 *    zero system mid-speech beeps, real-time 25Hz RMS aurora, skips the initial 180ms start-chime
 *    window so the mic never hears its own chime, and flushes completed spoken phrases in the
 *    background on natural ~0.75s pauses so tapping Tick (✓) delivers text almost instantly.
 *  - **Offline (Vosk)** & **Google SpeechRecognizer** fallbacks when offline or no API key is set.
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

    // Direct AudioRecord state (zero mid-speech beeps, continuous multi-language capture)
    private val directAudioRunning = AtomicBoolean(false)
    @Volatile private var directAudioMode = false
    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var audioThread: Thread? = null
    private val pcmLock = Any()
    private var pcmBuffer: ByteArrayOutputStream? = null
    @Volatile private var voicedFramesInChunk = 0
    @Volatile private var totalRecordedBytes = 0

    var isDictationActive = false
        private set

    fun isDirectAudioActive(): Boolean = directAudioMode

    /** Which engine the user picked (Settings › Dictation › Engine). */
    var enginePreference: () -> Engine = { Engine.AUTO }
    /** Prefer Google recognizer when Benglish/mixed speech mode is enabled (supports bn-IN + live RMS). */
    var preferGoogleInAuto: Boolean = false
    /** When true, uses direct AudioRecord -> AAC -> Gemini multimodal. */
    var useDirectAudioProvider: (() -> Boolean)? = null
    /** Called on natural speech pauses during direct audio recording so phrases pre-transcribe in background. */
    var onAudioChunkReady: ((ByteArray) -> Unit)? = null
    /** Called when direct audio stops automatically (max duration or silence timeout with remaining tail audio). */
    var onAudioCaptured: ((ByteArray?) -> Unit)? = null

    var textBeforeProvider: (() -> String)? = null
    var autoCapitalize = true

    var onTextRecognized: ((String) -> Unit)? = null
    var onPartialTextRecognized: ((String) -> Unit)? = null
    var onCommandRecognized: ((VoiceCommand) -> Unit)? = null
    var onDictationStateChanged: ((Boolean) -> Unit)? = null
    var onStatusChanged: ((String) -> Unit)? = null
    var onRmsChanged: ((Float) -> Unit)? = null
    var onPermissionNeeded: (() -> Unit)? = null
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

    fun isMicrophoneBusy(): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            val mode = am.mode
            if (mode == AudioManager.MODE_IN_CALL ||
                mode == AudioManager.MODE_IN_COMMUNICATION ||
                mode == AudioManager.MODE_RINGTONE ||
                mode >= 4
            ) {
                return true
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val configs = am.activeRecordingConfigurations
                val busy = configs.any { cfg ->
                    val silenced = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cfg.isClientSilenced
                    } else false
                    val src = cfg.clientAudioSource
                    !silenced && src != MediaRecorder.AudioSource.REMOTE_SUBMIX && src < 1997
                }
                if (busy) return true
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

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

    fun startListening(localeCode: String = "en-US") {
        locale = localeCode
        if (!hasAudioPermission()) { onPermissionNeeded?.invoke(); return }
        if (isMicrophoneBusy()) {
            onUnavailable?.invoke("Microphone is in use by another app")
            return
        }

        if (useDirectAudioProvider?.invoke() == true) {
            if (startDirectAudio()) {
                return
            }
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
        directAudioMode = false
        isDictationActive = true
        commandProcessor.reset()
        noteSpeech()
        onDictationStateChanged?.invoke(true)
        onStatusChanged?.invoke(if (engine == Engine.OFFLINE) "Loading…" else "Listening…")
        if (engine == Engine.OFFLINE) startVosk() else startGoogle()
    }

    /**
     * Stops direct audio capture and returns the remaining raw 16kHz PCM bytes (if speech was captured
     * since the last background chunk), or null if no trailing speech remains.
     */
    fun stopAndCapturePcm(): ByteArray? {
        if (!directAudioMode) return null
        val pcm = stopDirectAudioInternal(keepBuffer = true)
        val hadVoice = voicedFramesInChunk >= 2
        voicedFramesInChunk = 0
        totalRecordedBytes = 0
        val wasActive = isDictationActive
        isDictationActive = false
        directAudioMode = false
        main.removeCallbacksAndMessages(null)
        if (wasActive) onDictationStateChanged?.invoke(false)
        if (pcm == null || pcm.size < MIN_PCM_BYTES || !hadVoice) return null
        return pcm
    }

    /** Backwards-compatible helper returning WAV bytes. */
    fun stopAndCaptureAudio(): ByteArray? = stopAndCapturePcm()?.let { AacAudioEncoder.wrapPcmAsWav(it, DIRECT_SAMPLE_RATE) }

    fun stopListening() {
        val wasActive = isDictationActive
        isDictationActive = false
        if (directAudioMode) {
            stopDirectAudioInternal(keepBuffer = false)
            directAudioMode = false
            voicedFramesInChunk = 0
            totalRecordedBytes = 0
        }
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

    // ------------------------------------------------------------------ Direct AudioRecord (Zero-Beep + Silence Chunking)

    private fun startDirectAudio(): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(
            DIRECT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return false
        val bufBytes = maxOf(minBuf * 2, 4096)

        val sources = intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        var rec: AudioRecord? = null
        for (src in sources) {
            try {
                val candidate = AudioRecord(
                    src,
                    DIRECT_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes
                )
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    rec = candidate
                    break
                } else {
                    candidate.release()
                }
            } catch (_: Throwable) {
            }
        }
        if (rec == null) return false

        try {
            rec.startRecording()
        } catch (e: Throwable) {
            Log.e(tag, "AudioRecord failed to start", e)
            try { rec.release() } catch (_: Throwable) {}
            return false
        }

        synchronized(pcmLock) {
            pcmBuffer = ByteArrayOutputStream(32768)
        }
        voicedFramesInChunk = 0
        totalRecordedBytes = 0
        audioRecord = rec
        directAudioRunning.set(true)
        directAudioMode = true
        isDictationActive = true
        commandProcessor.reset()
        noteSpeech()
        onDictationStateChanged?.invoke(true)
        onStatusChanged?.invoke("Listening…")

        val t = Thread({
            val shortChunk = ShortArray(640) // 40ms @ 16kHz -> 25Hz real-time RMS
            val byteChunk = ByteArray(shortChunk.size * 2)
            var lastNoteMs = SystemClock.elapsedRealtime()
            var silentFramesSinceVoice = 0
            var framesSkippedForChime = 0

            while (directAudioRunning.get()) {
                val read = try {
                    rec.read(shortChunk, 0, shortChunk.size)
                } catch (_: Throwable) {
                    -1
                }
                if (read <= 0) {
                    if (read < 0) break
                    continue
                }

                // Skip first ~160ms (4 frames) so our own start chime is never recorded into PCM
                if (framesSkippedForChime < CHIME_SKIP_FRAMES) {
                    framesSkippedForChime++
                    continue
                }

                var sumSq = 0.0
                for (i in 0 until read) {
                    val s = shortChunk[i].toInt()
                    sumSq += (s * s).toDouble()
                    byteChunk[i * 2] = (s and 0xFF).toByte()
                    byteChunk[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                }
                val rms = sqrt(sumSq / read)
                val dbfs = 20.0 * log10((rms / 32768.0).coerceAtLeast(1e-5))
                val mappedDb = (((dbfs + 44.0) / 32.0).coerceIn(0.0, 1.0) * 8.0 - 1.0).toFloat()

                main.post {
                    if (directAudioMode && isDictationActive) {
                        onRmsChanged?.invoke(mappedDb)
                    }
                }

                if (rms > VOICE_ACTIVITY_RMS) {
                    voicedFramesInChunk++
                    silentFramesSinceVoice = 0
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastNoteMs >= 500L) {
                        lastNoteMs = now
                        main.post { if (directAudioMode && isDictationActive) noteSpeech() }
                    }
                } else if (voicedFramesInChunk > 0) {
                    silentFramesSinceVoice++
                }

                var chunkToFlush: ByteArray? = null
                var exceededMax = false
                synchronized(pcmLock) {
                    val out = pcmBuffer
                    if (out != null) {
                        // Trim leading dead silence before speech starts in each chunk
                        if (voicedFramesInChunk > 0 || out.size() < PRE_SPEECH_KEEP_BYTES) {
                            out.write(byteChunk, 0, read * 2)
                            totalRecordedBytes += read * 2
                        }

                        // Background flush on natural pause (~720ms silence after >= 1.1s of speech)
                        val pauseReady = voicedFramesInChunk >= MIN_VOICED_FRAMES_FOR_CHUNK &&
                            silentFramesSinceVoice >= SILENCE_PAUSE_FRAMES &&
                            out.size() >= MIN_CHUNK_BYTES
                        val chunkTooLong = out.size() >= MAX_CHUNK_BYTES

                        if ((pauseReady || chunkTooLong) && onAudioChunkReady != null) {
                            chunkToFlush = out.toByteArray()
                            out.reset()
                            voicedFramesInChunk = 0
                            silentFramesSinceVoice = 0
                        }

                        if (totalRecordedBytes >= MAX_TOTAL_PCM_BYTES) {
                            exceededMax = true
                        }
                    }
                }

                chunkToFlush?.let { pcmPiece ->
                    main.post {
                        if (directAudioMode && isDictationActive) {
                            onAudioChunkReady?.invoke(pcmPiece)
                        }
                    }
                }

                if (exceededMax) {
                    directAudioRunning.set(false)
                    main.post {
                        if (directAudioMode && isDictationActive) {
                            val tail = stopAndCapturePcm()
                            onAudioCaptured?.invoke(tail)
                        }
                    }
                    break
                }
            }
        }, "RamblerAudioRecord")
        audioThread = t
        t.start()
        return true
    }

    private fun stopDirectAudioInternal(keepBuffer: Boolean): ByteArray? {
        directAudioRunning.set(false)
        val rec = audioRecord
        audioRecord = null
        try { rec?.stop() } catch (_: Throwable) {}
        try { audioThread?.join(220) } catch (_: Throwable) {}
        audioThread = null
        try { rec?.release() } catch (_: Throwable) {}
        synchronized(pcmLock) {
            val bytes = if (keepBuffer) pcmBuffer?.toByteArray() else null
            pcmBuffer = null
            return bytes
        }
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

    private fun restartGoogle(delay: Long) = main.postDelayed({ if (isDictationActive && !directAudioMode) startGoogle() }, delay)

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
            restartGoogle(100)
        }

        override fun onError(error: Int) {
            if (!isDictationActive || directAudioMode) return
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
        var rest = rawText
        while (true) {
            val m = EDIT_COMMAND.find(rest) ?: break
            val before = rest.substring(0, m.range.first).trim()
            if (before.isNotEmpty()) typeDictated(before)
            else textBeforeProvider?.invoke()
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
            if (directAudioMode) {
                val tail = stopAndCapturePcm()
                onAudioCaptured?.invoke(tail)
            } else {
                onCommandRecognized?.invoke(VoiceCommand.STOP)
                stopListening()
            }
        }
    }

    private fun silentTooLong() = SystemClock.elapsedRealtime() - lastSpeechAt >= SILENCE_TIMEOUT_MS

    companion object {
        private val EDIT_COMMAND = Regex("""(?i)\b(delete (?:the )?(?:last )?word|delete that|select all|clear all|delete all|delete everything)\b""")

        /** iOS stops dictation after 30 seconds of silence. */
        const val SILENCE_TIMEOUT_MS = 30_000L

        const val DIRECT_SAMPLE_RATE = 16_000
        private const val CHIME_SKIP_FRAMES = 4 // ~160ms
        private const val MIN_PCM_BYTES = DIRECT_SAMPLE_RATE * 2 / 5 // 0.20s minimum
        private const val PRE_SPEECH_KEEP_BYTES = DIRECT_SAMPLE_RATE * 2 / 4 // keep 0.25s lead-in
        private const val MIN_CHUNK_BYTES = DIRECT_SAMPLE_RATE * 2 * 11 / 10 // 1.1s
        private const val MAX_CHUNK_BYTES = DIRECT_SAMPLE_RATE * 2 * 12 // 12s per background chunk
        private const val MAX_TOTAL_PCM_BYTES = DIRECT_SAMPLE_RATE * 2 * 90 // 90s max session
        private const val VOICE_ACTIVITY_RMS = 340.0
        private const val MIN_VOICED_FRAMES_FOR_CHUNK = 12 // ~0.48s active voice
        private const val SILENCE_PAUSE_FRAMES = 18 // ~0.72s natural pause
    }
}
