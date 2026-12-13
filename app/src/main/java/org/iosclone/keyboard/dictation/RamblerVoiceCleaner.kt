package org.iosclone.keyboard.dictation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Rambler-style AI voice dictation cleaner using the configured Gemini API key.
 * Minimizes thinking latency on reasoning models (e.g. Gemini 2.5 / 3 / 4),
 * skips internal thought parts, and supports natural Romanized Benglish output.
 */
object RamblerVoiceCleaner {

    private enum class ThinkStyle { BUDGET_ZERO, LEVEL_MINIMAL, NONE }

    private val modelThinkCache = ConcurrentHashMap<String, ThinkStyle>()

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
            You are a fast voice-typing assistant for an Indian Bengali user who types in English and Romanized Bengali (Benglish, using ONLY English/Latin letters).
            Task:
            1. If the dictated text is Bengali or mixed Bengali+English (even if transcribed in Bengali script), write it in natural, everyday Romanized Benglish using ONLY Latin/English letters (for example: "আমি খাইনি" -> "Ami khaini", "কাল অফিসে মিটিং আছে" -> "Kal office e meeting ache", "হ্যালো কেমন আছো" -> "Hello, kemon acho?").
            2. If the user actually spoke English words (even if the recognizer wrote them in Bengali script like "হ্যালো হাউ আর ইউ"), write them in proper English ("Hello, how are you?").
            3. Remove filler words (um, uh, er) and fix obvious punctuation/capitalization.
            4. Return ONLY the final text — no quotes, no explanation, no Bengali script characters.

            Dictated text:
            $trimmed
            """.trimIndent()
        } else {
            """
            Clean up this voice-dictated text: remove filler words (um, uh, ah, er, you know), fix punctuation, capitalization, and obvious speech-to-text grammar mistakes.
            Keep the exact same language, tone, and meaning. Do not add explanations, quotes, or markdown. Return ONLY the cleaned text.

            Text:
            $trimmed
            """.trimIndent()
        }

        val candidates = listOf(model.trim(), "gemini-2.5-flash-lite", "gemini-2.5-flash")
            .filter { it.isNotBlank() }
            .distinct()

        for (candidateModel in candidates) {
            val cleaned = requestGeminiFast(apiKey, candidateModel, prompt)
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

    private fun requestGeminiFast(apiKey: String, model: String, prompt: String): String? {
        val cached = modelThinkCache[model]
        val styles = if (cached != null) listOf(cached) else listOf(
            ThinkStyle.BUDGET_ZERO,
            ThinkStyle.LEVEL_MINIMAL,
            ThinkStyle.NONE
        )
        for (style in styles) {
            val (code, text, errBody) = executeOnce(apiKey, model, prompt, style)
            if (code in 200..299 && !text.isNullOrBlank()) {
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

    private fun executeOnce(apiKey: String, model: String, prompt: String, style: ThinkStyle): Triple<Int, String?, String> {
        var conn: HttpURLConnection? = null
        return try {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("x-goog-api-key", apiKey)
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }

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
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().apply {
                        put("text", prompt)
                    }))
                }))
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

    private fun extractNonThoughtText(response: String): String? {
        val json = JSONObject(response)
        val parts = json.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?: return null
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
            .takeIf { it.isNotBlank() }
    }
}
