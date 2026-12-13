package org.iosclone.keyboard.dictation

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Ultra-fast Rambler AI voice dictation engine using Gemini Multimodal (10x compressed ADTS-AAC)
 * with TCP/TLS connection pre-warming and cached zero-thinking model selection.
 */
object RamblerVoiceCleaner {

    private enum class ThinkStyle { BUDGET_ZERO, LEVEL_MINIMAL, NONE }

    private val modelThinkCache = ConcurrentHashMap<String, ThinkStyle>()

    /** Fastest stable GA multimodal audio models first (avoids heavy reasoning delays). */
    private val FAST_DICTATION_MODELS = listOf(
        "gemini-2.5-flash-lite",
        "gemini-flash-lite-latest",
        "gemini-2.5-flash",
        "gemini-flash-latest"
    )

    /** Pre-warms DNS + TLS + HTTP keep-alive socket while the user begins speaking. */
    fun warmupConnection() {
        Thread({
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("https://generativelanguage.googleapis.com/").openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    connectTimeout = 2500
                    readTimeout = 2500
                }
                conn.responseCode
            } catch (_: Throwable) {
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }, "GeminiWarmup").start()
    }

    /**
     * Compresses raw 16kHz PCM to compact ADTS-AAC (~10x smaller than WAV) and transcribes via Gemini.
     * Accurately preserves code-switching across multiple languages in the same sentence in Latin script.
     */
    suspend fun transcribePcm(
        apiKey: String,
        preferredModel: String,
        pcm16Mono: ByteArray,
        romanizedMultilingual: Boolean = true
    ): String? = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || pcm16Mono.size < 3200) return@withContext null
        val encoded = AacAudioEncoder.encode(pcm16Mono, VoiceDictationEngine.DIRECT_SAMPLE_RATE)
        transcribeEncoded(apiKey, preferredModel, encoded.bytes, encoded.mimeType, romanizedMultilingual)
    }

    /** Backwards-compatible WAV entry point. */
    suspend fun transcribeAudio(
        apiKey: String,
        preferredModel: String,
        wavBytes: ByteArray,
        romanizedMultilingual: Boolean = true
    ): String? = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || wavBytes.size <= 44) return@withContext null
        val pcm = wavBytes.copyOfRange(44, wavBytes.size)
        val encoded = AacAudioEncoder.encode(pcm, VoiceDictationEngine.DIRECT_SAMPLE_RATE)
        transcribeEncoded(apiKey, preferredModel, encoded.bytes, encoded.mimeType, romanizedMultilingual)
    }

    private fun transcribeEncoded(
        apiKey: String,
        preferredModel: String,
        audioBytes: ByteArray,
        mimeType: String,
        romanizedMultilingual: Boolean
    ): String? {
        if (audioBytes.isEmpty()) return null
        // Ultra-compact prompt = minimum input tokens = fastest TTFT
        val prompt = if (romanizedMultilingual) {
            "Transcribe verbatim using ONLY Latin letters. Keep exact code-switching: English in standard English, Bengali in natural Benglish (e.g. Ami ajke office e jabo), Hindi in natural Hinglish (e.g. Bhai kya haal hai), other languages romanized. Remove um/uh, add punctuation. Output ONLY text (empty if silent)."
        } else {
            "Transcribe accurately in spoken language(s). Remove um/uh, add punctuation. Output ONLY text (empty if silent)."
        }

        val audioBase64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val candidates = (FAST_DICTATION_MODELS + listOf(preferredModel.trim()))
            .filter { it.isNotBlank() }
            .distinct()

        for (candidateModel in candidates) {
            val result = requestGeminiFast(apiKey, candidateModel, prompt, audioBase64, mimeType)
            if (result != null) {
                val cleaned = result.trim()
                if (cleaned.isEmpty()) return ""
                return if (romanizedMultilingual && BengaliTransliterator.containsBengali(cleaned)) {
                    BengaliTransliterator.toBenglish(cleaned)
                } else {
                    cleaned
                }
            }
        }
        return null
    }

    /** Text-only cleanup fallback when SpeechRecognizer was used instead of direct audio. */
    suspend fun clean(
        apiKey: String,
        model: String,
        rawText: String,
        benglishMode: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return@withContext rawText

        val fallbackText = if (benglishMode && BengaliTransliterator.containsBengali(trimmed)) {
            BengaliTransliterator.toBenglish(trimmed)
        } else {
            trimmed
        }

        if (apiKey.isBlank()) {
            val lead = if (rawText.startsWith(" ") && !fallbackText.startsWith(" ")) " " else ""
            return@withContext lead + fallbackText
        }

        val prompt = if (benglishMode) {
            "Clean up using ONLY Latin letters (English in English, Bengali in natural Benglish, Hindi in Hinglish). Remove fillers, fix punctuation. Output ONLY text:\n$trimmed"
        } else {
            "Clean up dictated text: remove fillers, fix punctuation/grammar, keep language. Output ONLY text:\n$trimmed"
        }

        val candidates = (FAST_DICTATION_MODELS + listOf(model.trim()))
            .filter { it.isNotBlank() }
            .distinct()

        for (candidateModel in candidates) {
            val cleaned = requestGeminiFast(apiKey, candidateModel, prompt, audioBase64 = null, mimeType = null)
            if (!cleaned.isNullOrBlank()) {
                val finalOut = if (benglishMode && BengaliTransliterator.containsBengali(cleaned)) {
                    BengaliTransliterator.toBenglish(cleaned)
                } else {
                    cleaned
                }
                val leadingSpace = if (rawText.startsWith(" ") && !finalOut.startsWith(" ")) " " else ""
                return@withContext leadingSpace + finalOut
            }
        }

        val leadingSpace = if (rawText.startsWith(" ") && !fallbackText.startsWith(" ")) " " else ""
        leadingSpace + fallbackText
    }

    private fun requestGeminiFast(
        apiKey: String,
        model: String,
        prompt: String,
        audioBase64: String?,
        mimeType: String?
    ): String? {
        val cached = modelThinkCache[model]
        val styles = if (cached != null) listOf(cached) else listOf(
            ThinkStyle.BUDGET_ZERO,
            ThinkStyle.LEVEL_MINIMAL,
            ThinkStyle.NONE
        )
        for (style in styles) {
            val (code, text, errBody) = executeOnce(apiKey, model, prompt, audioBase64, mimeType, style)
            if (code in 200..299 && text != null) {
                modelThinkCache[model] = style
                return text
            }
            val isThinkingRejected = code == 400 && (
                errBody.contains("thinking", ignoreCase = true) ||
                errBody.contains("budget", ignoreCase = true) ||
                errBody.contains("level", ignoreCase = true)
            )
            if (!isThinkingRejected) return null
        }
        return null
    }

    private fun executeOnce(
        apiKey: String,
        model: String,
        prompt: String,
        audioBase64: String?,
        mimeType: String?,
        style: ThinkStyle
    ): Triple<Int, String?, String> {
        var conn: HttpURLConnection? = null
        return try {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 12000
                doOutput = true
                setRequestProperty("x-goog-api-key", apiKey)
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }

            val parts = JSONArray()
            if (audioBase64 != null && mimeType != null) {
                parts.put(JSONObject().apply {
                    put("inlineData", JSONObject().apply {
                        put("mimeType", mimeType)
                        put("data", audioBase64)
                    })
                })
            }
            parts.put(JSONObject().put("text", prompt))

            val genConfig = JSONObject().apply {
                put("temperature", 0.05)
                put("maxOutputTokens", 384)
                when (style) {
                    ThinkStyle.BUDGET_ZERO -> put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                    ThinkStyle.LEVEL_MINIMAL -> put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
                    ThinkStyle.NONE -> {}
                }
            }

            val body = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                put("generationConfig", genConfig)
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val err = try {
                    (conn.errorStream ?: conn.inputStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                } catch (_: Throwable) { "" }
                return Triple(code, null, err)
            }

            val response = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val extracted = extractNonThoughtText(response)
            Triple(code, extracted, "")
        } catch (_: Throwable) {
            Triple(-1, null, "")
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun extractNonThoughtText(response: String): String {
        val json = JSONObject(response)
        val parts = json.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val t = part.optString("text", "")
            if (t.isNotEmpty()) sb.append(t)
        }
        return sb.toString()
            .trim()
            .removePrefix("\"")
            .removeSuffix("\"")
            .trim()
    }
}
