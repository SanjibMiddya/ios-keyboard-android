package org.iosclone.keyboard.dictation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Rambler-style AI voice dictation cleaner using the configured Gemini API key.
 * Supports both clean English polishing and natural Romanized Benglish (e.g. "ami khaini")
 * conversion from Bengali/mixed speech, with automatic model & local phonetic fallback.
 */
object RamblerVoiceCleaner {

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
            You are a smart voice-typing assistant for an Indian Bengali user who types in English and Romanized Bengali (Benglish, using ONLY English/Latin letters).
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

        val candidates = listOf(model.trim(), "gemini-2.5-flash")
            .filter { it.isNotBlank() }
            .distinct()

        for (candidateModel in candidates) {
            val cleaned = requestGemini(apiKey, candidateModel, prompt)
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

    private fun requestGemini(apiKey: String, model: String, prompt: String): String? {
        return try {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4500
                readTimeout = 7500
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }

            val body = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().apply {
                        put("text", prompt)
                    }))
                }))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.1)
                    put("maxOutputTokens", 512)
                })
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }

            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return null
            }

            val response = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()

            val json = JSONObject(response)
            json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.trim()
                ?.removePrefix("\"")
                ?.removeSuffix("\"")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }
}
