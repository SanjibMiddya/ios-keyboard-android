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
 * Removes filler words (um, uh, like), fixes punctuation/capitalization/grammar,
 * and returns clean natural text without altering meaning or language.
 */
object RamblerVoiceCleaner {

    suspend fun clean(apiKey: String, model: String, rawText: String): String = withContext(Dispatchers.IO) {
        val trimmed = rawText.trim()
        if (apiKey.isBlank() || trimmed.isEmpty()) return@withContext rawText

        val prompt = """
            Clean up this voice-dictated text: remove filler words (um, uh, ah, er, you know), fix punctuation, capitalization, and obvious speech-to-text grammar mistakes.
            Keep the exact same language, tone, and meaning. Do not add explanations, quotes, or markdown. Return ONLY the cleaned text.

            Text:
            $trimmed
        """.trimIndent()

        try {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/${model.ifBlank { "gemini-2.5-flash" }}:generateContent?key=$apiKey"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 8000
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
                return@withContext rawText
            }

            val response = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()

            val json = JSONObject(response)
            val cleaned = json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.trim()
                ?.removePrefix("\"")
                ?.removeSuffix("\"")
                ?.trim()

            if (!cleaned.isNullOrBlank()) {
                // Preserve leading space if rawText started with one
                val leadingSpace = if (rawText.startsWith(" ") && !cleaned.startsWith(" ")) " " else ""
                leadingSpace + cleaned
            } else {
                rawText
            }
        } catch (_: Throwable) {
            rawText
        }
    }
}
