package com.fairshare.data.ai

import android.os.SystemClock
import android.util.Log
import com.fairshare.BuildConfig
import com.fairshare.data.sync.ApiException
import com.fairshare.data.sync.FairShareApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Text models through our server (api.php?action=gemini with a purpose, docs/ai.md): the server adds the key and
 * allows only that purpose's models, with daily limits. The models are tried in order: when one is overloaded,
 * over its free limit, missing or too slow, the next one answers.
 */
class AiClient(private val api: FairShareApi) {

    class Answer(val text: String, val model: String)

    /** No model answered; the message lists why, model by model. */
    open class AiUnavailable(message: String) : Exception(message)

    /** Google: HTTP 503, "This model is currently experiencing high demand". Usually over in a few minutes. */
    private class Overloaded(message: String) : AiUnavailable(message)

    private class BadRequest(message: String) : Exception(message)

    /** Every model would fail the same way (Google refuses our server, our daily limit is used up): stop trying. */
    private class Stop(message: String) : Exception(message)

    /**
     * The text answer of the first of [models] that answers [prompt]. [json]: the answer should be JSON (asked for
     * in the prompt; Gemini models also get JSON mode). A model that rejects the request (HTTP 400, e.g. a setting
     * it does not take) gets it once more in the plainest form: no thinking setting, instructions inside the prompt.
     * When Google refuses the server itself or our server refuses this purpose, no other model is tried: each try
     * would fail the same way and use up the daily limit.
     */
    suspend fun generate(
        purpose: String,
        models: List<String>,
        system: String,
        prompt: String,
        json: Boolean,
        timeoutMs: Int,
        temperature: Double,
    ): Answer {
        val errors = mutableListOf<String>()
        var allOverloaded = true
        for (model in models) {
            for (plain in listOf(false, true)) {
                val started = SystemClock.elapsedRealtime()
                val form = if (plain) " (prosta forma)" else ""
                try {
                    val text = ask(purpose, model, request(model, system, prompt, json, temperature, plain), timeoutMs)
                    Log.i(TAG, "$purpose: $model odpowiedział$form w ${SystemClock.elapsedRealtime() - started} ms")
                    // the whole answer only in debug builds (scripts\zapisz-log.bat → phone-log.txt)
                    if (BuildConfig.DEBUG) Log.d(TAG, "$purpose: $model: ${text.take(3500)}")
                    return Answer(text, model)
                } catch (e: BadRequest) {
                    Log.w(TAG, "$purpose: $model odrzucił zapytanie$form: ${e.message}")
                    errors += "$model: ${e.message}"
                    allOverloaded = false
                } catch (e: AiUnavailable) {
                    Log.w(TAG, "$purpose: ${e.message} (po ${SystemClock.elapsedRealtime() - started} ms)")
                    errors += e.message.orEmpty()
                    if (e !is Overloaded) allOverloaded = false
                    break
                } catch (e: Stop) {
                    Log.w(TAG, "$purpose: $model: ${e.message}; kolejnych modeli nie próbuję")
                    throw AiUnavailable(e.message.orEmpty())
                }
            }
        }
        // every model busy: one short sentence for the screen, the details are in the log above
        if (allOverloaded && errors.isNotEmpty()) throw AiUnavailable(OVERLOADED)
        throw AiUnavailable(errors.joinToString("; ").ifEmpty { "Nie ustawiono modeli" })
    }

    private fun request(model: String, system: String, prompt: String, json: Boolean, temperature: Double, plain: Boolean): JSONObject {
        val config = JSONObject().put("temperature", temperature)
        if (json && model.startsWith("gemini")) config.put("response_mime_type", "application/json")
        val body = JSONObject()
        val text = if (plain) {
            "$system\n\n$prompt"
        } else {
            body.put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            // fast answers: Gemma does not need to think to tidy names, Gemini only a little for the summary;
            // flash-lite (the fallback) keeps its own default, like in the scanner
            when {
                model.startsWith("gemma") -> config.put("thinking_config", JSONObject().put("thinking_level", "minimal"))
                !model.contains("flash-lite") -> config.put("thinking_config", JSONObject().put("thinking_level", "low"))
            }
            prompt
        }
        return body
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("generation_config", config)
    }

    private suspend fun ask(purpose: String, model: String, body: JSONObject, timeoutMs: Int): String {
        val proxied = try {
            api.call(
                "gemini",
                JSONObject()
                    .put("purpose", purpose)
                    .put("model", model)
                    .put("request_json", body.toString())
                    .put("timeout_ms", timeoutMs),
                readTimeoutMs = timeoutMs + 10_000,
            )
        } catch (e: ApiException) {
            // the server refused. Not logged in, AI off, daily limit used up: the same for every model.
            // Model not allowed there (400): only this one.
            if (e.status in STOP_STATUSES) throw Stop(e.message.orEmpty())
            throw AiUnavailable("$model: ${e.message}")
        } catch (e: IOException) {
            throw AiUnavailable("$model: brak połączenia z serwerem")
        }
        val code = proxied.getInt("status")
        val response = proxied.optString("response")
        if (code == 400) {
            if (locationRefused(response)) throw Stop(LOCATION_REFUSED)
            throw BadRequest(errorMessage(response))
        }
        if (code == 503) throw Overloaded("$model: HTTP 503 ${errorMessage(response)}")
        if (code != 200) throw AiUnavailable("$model: HTTP $code ${errorMessage(response)}")
        val parts = JSONObject(response).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")
            ?.optJSONArray("parts") ?: throw AiUnavailable("$model: pusta odpowiedź")
        val text = buildString {
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                // the model's thinking is not part of the answer
                if (!part.optBoolean("thought")) append(part.optString("text"))
            }
        }
        if (text.isBlank()) throw AiUnavailable("$model: pusta odpowiedź")
        return text
    }

    /** Google's error body is JSON; its "message" is enough for the log. */
    private fun errorMessage(body: String): String =
        runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrNull()?.take(150) ?: body.take(150)

    companion object {
        const val TAG = "FairShareAI"

        /** Shown to the user: Google's free tier refused the server's address (docs/ai.md, "Lokalizacja"). */
        const val LOCATION_REFUSED =
            "Google nie przyjmuje teraz zapytań z serwera FairShare (ograniczenie lokalizacji w darmowym planie Gemini API)"

        const val OVERLOADED = "Modele Google są teraz przeciążone (HTTP 503), spróbuj za kilka minut"

        private val STOP_STATUSES = setOf(401, 403, 429, 503)

        /**
         * Google's 400 for a server it does not serve: FAILED_PRECONDITION, "User location is not supported for the
         * API use." Not a problem with the request, so the plain form would not help either.
         */
        fun locationRefused(body: String): Boolean {
            val status = runCatching { JSONObject(body).getJSONObject("error").optString("status") }.getOrNull()
            return status == "FAILED_PRECONDITION" || body.contains("location is not supported", ignoreCase = true)
        }

        /** The JSON in a model's answer, without ``` fences or words around it; null when there is none. */
        fun jsonPart(text: String, open: Char, close: Char): String? {
            val start = text.indexOf(open)
            val end = text.lastIndexOf(close)
            return if (start >= 0 && end > start) text.substring(start, end + 1) else null
        }
    }
}
