package com.myassistant.agent

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ApiException(val status: Int, message: String) : IOException(message)

/** Where Claude requests go when the owner uses their own proxy instead of calling Anthropic directly. */
class ClaudeRoute(val baseUrl: String, val token: String)

class ClaudeClient {
    /** Asked for on every request, so a change in Settings applies at once. Null means direct mode. */
    @Volatile var routeProvider: () -> ClaudeRoute? = { null }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    /** Sends one Messages API request. Cancelling the coroutine cancels the HTTP call. */
    suspend fun send(apiKey: String, body: JSONObject): JSONObject = suspendCancellableCoroutine { cont ->
        val route = routeProvider()
        if (route != null && !route.baseUrl.startsWith("https://")) {
            cont.resumeWithException(ApiException(0, "Proxy URL https:// se shuru hona chahiye."))
            return@suspendCancellableCoroutine
        }
        val builder = Request.Builder()
            .header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        if (route != null) {
            builder.url(route.baseUrl.trimEnd('/') + "/v1/messages")
            builder.header("Authorization", "Bearer ${route.token}")
        } else {
            builder.url("https://api.anthropic.com/v1/messages")
            builder.header("x-api-key", apiKey)
        }
        val request = builder.build()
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
                        if (!it.isSuccessful) {
                            val detail = runCatching { JSONObject(text).getJSONObject("error").getString("message") }
                                .getOrDefault(text.take(200))
                            throw ApiException(it.code, "API error ${it.code}: $detail")
                        }
                        val json = JSONObject(text)
                        if (cont.isActive) cont.resume(json)
                    }
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        })
    }
}
