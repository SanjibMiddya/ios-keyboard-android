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
 * Ultra-fast Rambler AI voice dictation engine using Gemini Multimodal (direct WAV audio)
 * and text cleanup. Always prioritizes ultra-fast Flash-Lite models with thinkingBudget=0
 * (instead of slow reasoning models chosen for Writing Tools) so dictation finishes in ~1-2s.
 */
object RamblerVoiceCleaner {

    private enum class ThinkStyle { BUDGET_ZERO, LEVEL_MINIMAL, NONE }

    private val modelThinkCache = ConcurrentHashMap<String, ThinkStyle>()

    /** Ultra-fast models prioritized specifically for low-latency voice dictation. */
    private val FAST_DICTATION_MODELS = listOf(
        "gemini-flash-lite-latest",
        "gemini-2.5-flash-lite",
        "gemini-flash-latest",
        "gemini-2.5-flash"
    )

    /**
     * Transcribes recorded 16kHz WAV audio directly via Gemini multimodal API.
     * Accurately preserves code-switching across multiple languages in the same sentence
     * (English, Bengali -> natural Benglish, Hindi -> natural Hinglish, etc.) in Latin script.
     */
    suspend fun transcribeAudio(
        apiKey: String,
        preferredModel: String,
        wavBytes: ByteArray,
        romanizedMultilingual: Boolean = true
    ): String? = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || wavBytes.size <= 44) return@withContext null

        val prompt = if (romanizedMultilingual) {
            """
            Transcribe this voice recording verbatim into clean, natural text using ONLY Latin/English letters (NO Bengali, Devanagari, or other non-Latin scripts).
            Strict rules:
            1. Preserve exact code-switching across ALL languages spoken in the same sentence (English, Bengali, Hindi, or any other language):
               - Write English words in exact standard English spelling.
               - Write Bengali words in natural everyday Romanized Benglish (e.g. "Ami ajke office e jabo na, kal meeting ache").
               - Write Hindi words in natural everyday Romanized Hinglish (e.g. "Bhai kya haal hai, kal milte hain").
               - Write any other language's words in natural Romanized spelling.
               - NEVER translate between languages and NEVER force English/Hindi words into Bengali spelling.
            2. Remove filler sounds (um, uh, ah, er) and add natural punctuation and capitalization.
            3. If the audio is silent or contains only background noise with no speech, return an empty string.
            4. Return ONLY the final transcribed text with no quotes, no prefixes, and no explanations.
            """.trimIndent()
        } else {
            """
            Transcribe this voice recording accurately in whatever language(s) are spoken.
            Remove filler words (um, uh, ah, er) and fix natural punctuation and capitalization.
            If the audio is silent or only background noise with no speech, return an empty string.
            Return ONLY the final transcribed text with no quotes, no prefixes, and no explanations.
            """.trimIndent()
        }

        val audioBase64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val candidates = (FAST_DICTATION_MODELS + listOf(preferredModel.trim()))
            .filter { it.isNotBlank() }
            .distinct()

        for (candidateModel in candidates) {
            val result = requestGeminiFast(apiKey, candidateModel, prompt, audioBase64)
            if (result != null) {
                val cleaned = result.trim()
                if (cleaned.isEmpty()) return@withContext ""
                return@withContext if (romanizedMultilingual && BengaliTransliterator.containsBengali(cleaned)) {
                    BengaliTransliterator.toBenglish(cleaned)
                } else {
                    cleaned
                }
            }
        }
        null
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
            """
            Clean up this voice-dictated text using ONLY Latin/English letters.
            Keep English words in exact English, Bengali words in natural Romanized Benglish (e.g. "Ami khaini"), and Hindi words in natural Hinglish.
            Remove filler words (um, uh, er) and fix punctuation/capitalization. Return ONLY the final text.

            Text:
            $trimmed
            """.trimIndent()
        } else {
            """
            Clean up this voice-dictated text: remove filler words (um, uh, ah, er), fix punctuation, capitalization, and grammar mistakes.
            Keep the exact same language and meaning. Return ONLY the cleaned text.

            Text:
            $trimmed
            """.trimIndent()
        }

        val candidates = (FAST_DICTATION_MODELS + listOf(model.trim()))
            .filter { it.isNotBlank() }
            .distinct()

        for (candidateModel in candidates) {
            val cleaned = requestGeminiFast(apiKey, candidateModel, prompt, audioBase64 = null)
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
        audioBase64: String?
    ): String? {
        val cached = modelThinkCache[model]
        val styles = if (cached != null) listOf(cached) else listOf(
            ThinkStyle.BUDGET_ZERO,
            ThinkStyle.LEVEL_MINIMAL,
            ThinkStyle.NONE
        )
        for (style in styles) {
            val (code, text, errBody) = executeOnce(apiKey, model, prompt, audioBase64, style)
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
        style: ThinkStyle
    ): Triple<Int, String?, String> {
        var conn: HttpURLConnection? = null
        return try {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6000
                readTimeout = 15000
                doOutput = true
                setRequestProperty("x-goog-api-key", apiKey)
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }

            val parts = JSONArray()
            if (audioBase64 != null) {
                parts.put(JSONObject().apply {
                    put("inlineData", JSONObject().apply {
                        put("mimeType", "audio/wav")
                        put("data", audioBase64)
                    })
                })
            }
            parts.put(JSONObject().put("text", prompt))

            val genConfig = JSONObject().apply {
                put("temperature", 0.1)
                put("maxOutputTokens", 512)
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
