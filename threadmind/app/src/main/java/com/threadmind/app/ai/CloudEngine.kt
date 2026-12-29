package com.threadmind.app.ai

import android.graphics.Bitmap
import android.util.Base64
import com.threadmind.app.ai.AiException.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/** Optional: Gemini over the internet with the user's own key. Used only when they switch to it in Settings. */
class CloudEngine(
    private val apiKey: () -> String,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta/models",
) : AiEngine {

    override suspend fun promptBudget(maxOutputTokens: Int) = 100_000

    override fun stream(request: AiRequest): Flow<String> = flow {
        if (apiKey().isBlank()) throw AiException(Kind.NOT_READY, "Add your Gemini API key in Settings, or switch back to on-device AI.")
        for ((i, model) in MODELS.withIndex()) {
            val text = StringBuilder()
            try {
                call(model, request) { text.append(it); emit(text.toString()) }
                if (text.isBlank()) throw AiException(Kind.BLOCKED, "Gemini returned an empty answer. Try rephrasing.")
                return@flow
            } catch (e: HttpFailure) {
                val canFallBack = text.isEmpty() && i < MODELS.lastIndex && (e.code in setOf(404, 429) || e.code >= 500)
                if (!canFallBack) throw e.explain()
            } catch (e: IOException) {
                throw AiException(Kind.OTHER, "Couldn't reach Gemini. Check your connection and retry.", e)
            } catch (e: JSONException) {
                throw AiException(Kind.OTHER, "Gemini sent an answer ThreadMind couldn't read. Retry.", e)
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun call(model: String, request: AiRequest, onText: suspend (String) -> Unit) {
        val parts = JSONArray()
        request.image?.let {
            parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", it.toJpegBase64())))
        }
        parts.put(JSONObject().put("text", request.prompt))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
        val conn = URL("$baseUrl/$model:streamGenerateContent?alt=sse").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 45_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", apiKey())
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (conn.responseCode != 200) throw HttpFailure(conn.responseCode, conn.errorStream?.bufferedReader()?.readText().orEmpty())
            conn.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    coroutineContext.ensureActive()
                    if (line.startsWith("data:")) textOf(line.removePrefix("data:")).takeIf { it.isNotEmpty() }?.let { onText(it) }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun textOf(json: String): String {
        val parts = JSONObject(json).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        return (0 until parts.length()).map { parts.getJSONObject(it) }.filterNot { it.optBoolean("thought") }.joinToString("") { it.optString("text") }
    }

    private class HttpFailure(val code: Int, val body: String) : Exception() {
        fun explain(): AiException {
            val detail = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrDefault("")
            return when {
                code == 429 -> AiException(Kind.QUOTA, "Your Gemini key hit its rate limit. Wait a minute and retry.")
                code in 400..403 && detail.contains("api key", true) -> AiException(Kind.NOT_READY, "Gemini rejected the API key. Check it in Settings.")
                else -> AiException(Kind.OTHER, "Gemini error $code. ${detail.take(200)}".trim())
            }
        }
    }

    private fun Bitmap.toJpegBase64(): String =
        ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray().let { Base64.encodeToString(it, Base64.NO_WRAP) }

    private companion object {
        val MODELS = listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite")
    }
}
