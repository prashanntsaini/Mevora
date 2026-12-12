package com.myassistant.agent

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Chat Completions client for Gemini, Groq and OpenRouter (all accept the OpenAI format). */
class OpenAiClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    suspend fun send(baseUrl: String, apiKey: String, body: JSONObject): JSONObject = suspendCancellableCoroutine { cont ->
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val call = http.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        val text = it.body?.string().orEmpty()
                        if (!it.isSuccessful) throw ApiException(it.code, "API error ${it.code}: ${detail(text)}")
                        val json = JSONObject(text)
                        // OpenRouter can answer 200 with an error body.
                        if (json.has("error") && !json.has("choices")) {
                            val error = json.optJSONObject("error")
                            throw ApiException(error?.optInt("code", 500) ?: 500, "API error: ${detail(text)}")
                        }
                        if (cont.isActive) cont.resume(json)
                    }
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        })
    }

    private fun detail(text: String): String {
        runCatching { return JSONObject(text).getJSONObject("error").getString("message") }
        runCatching { return JSONArray(text).getJSONObject(0).getJSONObject("error").getString("message") }
        return text.take(200)
    }
}
