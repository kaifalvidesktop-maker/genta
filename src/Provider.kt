package com.codone.genta

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

// Add another provider later by implementing this interface.
interface AiProvider {
    var onWait: (String) -> Unit
    fun ask(system: String, prompt: String): Map<String, Any?>
    fun cancel()
}

class GeminiProvider(context: Context, private val key: String, model: String) : AiProvider {
    private val app = context.applicationContext
    private val modelId = model.trim().removePrefix("models/")
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var cancelled = false
    override var onWait: (String) -> Unit = {}

    override fun cancel() { cancelled = true; connection?.let { Thread { it.disconnect() }.start() } }

    private val blockedFinish = setOf("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII")
    private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key, "")

    private fun readAll(s: InputStream) = s.bufferedReader().use { it.readText() }

    private fun errorMessage(body: String): String = try {
        JSONObject(body).optJSONObject("error")?.str("message").orEmpty().replace('\n', ' ').take(140)
    } catch (e: JSONException) { "" }

    override fun ask(system: String, prompt: String): Map<String, Any?> {
        val wipeAtStart = Store.wipeCount
        fun parts(s: String) = JSONObject().put("parts", JSONArray().put(JSONObject().put("text", s)))
        val body = JSONObject()
            .put("systemInstruction", parts(system))
            .put("contents", JSONArray().put(parts(prompt).put("role", "user")))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 2048).put("temperature", 0.2))
            .toString().toByteArray(Charsets.UTF_8)
        val url = "https://generativelanguage.googleapis.com/v1beta/models/${URLEncoder.encode(modelId, "UTF-8")}:generateContent"
        var attempt = 0
        while (true) {
            if (cancelled) throw InterruptedException()
            var c: HttpURLConnection? = null
            var waitMs: Long
            var why: String
            var rateLimited = false
            var offline = false
            try {
                c = URL(url).openConnection() as HttpURLConnection
                connection = c
                if (cancelled) throw InterruptedException()
                c.requestMethod = "POST"
                c.connectTimeout = 15000
                c.readTimeout = 45000
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("x-goog-api-key", key)
                c.outputStream.use { it.write(body) }
                val code = c.responseCode
                if (code == 200) return parse(readAll(c.inputStream), wipeAtStart)
                val errBody = c.errorStream?.let { readAll(it) } ?: ""
                val msg = errorMessage(errBody)
                val detail = if (msg.isBlank()) "" else ": $msg"
                when (code) {
                    400 -> throw AiException(if (msg.contains("API key", true)) Kind.AUTH else Kind.MODEL, "Request rejected$detail")
                    401, 403 -> throw AiException(Kind.AUTH, "API key or access was refused ($code)$detail")
                    404 -> throw AiException(Kind.MODEL, "Model not found. Check the model name in Settings.")
                }
                if (!RetryPolicy.retryable(code)) throw AiException(Kind.OTHER, "Gemini error $code$detail")
                rateLimited = code == 429
                val retryAfter = c.getHeaderField("Retry-After")?.toIntOrNull() ?: RetryPolicy.retryDelayFromBody(errBody)
                waitMs = RetryPolicy.delayMs(attempt, retryAfter, rateLimited)
                why = if (rateLimited) "Rate limited" else "Gemini is busy"
            } catch (e: SocketTimeoutException) {
                if (cancelled) throw InterruptedException()
                waitMs = RetryPolicy.delayMs(attempt); why = "Timed out"
            } catch (e: UnknownHostException) {
                if (cancelled) throw InterruptedException()
                offline = true
                waitMs = RetryPolicy.delayMs(attempt); why = "No internet connection"
            } catch (e: IOException) {
                if (cancelled) throw InterruptedException()
                waitMs = RetryPolicy.delayMs(attempt); why = "Connection problem"
            } finally {
                c?.disconnect()
                connection = null
            }
            if (++attempt >= RetryPolicy.maxAttempts(rateLimited)) {
                throw when {
                    rateLimited -> AiException(Kind.QUOTA, "Free limit reached. Try again in a minute.")
                    offline -> AiException(Kind.NETWORK, "No internet connection")
                    else -> AiException(Kind.NETWORK, "Could not reach Gemini")
                }
            }
            onWait("$why, retrying in ${waitMs / 1000}s")
            Thread.sleep(waitMs)
        }
    }

    private fun parse(raw: String, wipeAtStart: Int): Map<String, Any?> {
        try {
            val json = JSONObject(raw)
            val u = json.optJSONObject("usageMetadata")
            Store.countRequest(app, u?.optInt("promptTokenCount") ?: 0, u?.optInt("candidatesTokenCount") ?: 0, wipeAtStart)
            val block = json.optJSONObject("promptFeedback")?.str("blockReason").orEmpty()
            if (block.isNotEmpty()) throw AiException(Kind.BLOCKED, "Gemini blocked this request ($block)")
            val candidates = json.optJSONArray("candidates")
            if (candidates == null || candidates.length() == 0) throw AiException(Kind.BLOCKED, "Gemini returned no answer")
            val candidate = candidates.getJSONObject(0)
            val finish = candidate.str("finishReason")
            val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
            if (parts == null) {
                if (finish in blockedFinish) throw AiException(Kind.BLOCKED, "Gemini blocked this reply ($finish)")
                throw AiException(Kind.FORMAT, "Empty AI reply ($finish)")
            }
            val text = (0 until parts.length()).mapNotNull {
                val p = parts.getJSONObject(it)
                if (p.optBoolean("thought", false)) null else p.str("text").takeIf { t -> t.isNotEmpty() }
            }.joinToString("")
            if (text.isEmpty() && finish in blockedFinish) throw AiException(Kind.BLOCKED, "Gemini blocked this reply ($finish)")
            val obj = Codec.parseReply(text)
                ?: throw AiException(Kind.FORMAT, if (finish == "MAX_TOKENS") "The AI reply was cut off" else "The AI sent a reply Genta could not read")
            return Codec.toMap(obj)
        } catch (e: JSONException) {
            throw AiException(Kind.FORMAT, "The AI sent a reply Genta could not read")
        }
    }
}
