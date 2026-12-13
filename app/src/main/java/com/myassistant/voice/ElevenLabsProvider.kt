package com.myassistant.voice

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** ElevenLabs instant voice cloning and streaming text-to-speech (raw PCM, so playback can start at once). */
class ElevenLabsProvider : VoiceProvider {
    override val label = "ElevenLabs"
    override val sampleRate = 24000

    /** Non-null means server mode: requests go to the owner's server, which adds the real ElevenLabs key. */
    @Volatile var routeProvider: () -> com.myassistant.agent.ClaudeRoute? = { null }

    private val base: String get() {
        val route = routeProvider() ?: return "https://api.elevenlabs.io"
        return route.baseUrl.trimEnd('/') + "/elevenlabs"
    }

    /** Adds the right sign-in header: the server token in server mode, otherwise the ElevenLabs key. */
    private fun Request.Builder.auth(apiKey: String): Request.Builder {
        val route = routeProvider()
        return if (route != null) header("Authorization", "Bearer ${route.token}") else header("xi-api-key", apiKey)
    }
    private val json = "application/json".toMediaType()
    private val wav = "audio/wav".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // Uploading a few MB and cloning takes longer than speaking a sentence.
    private val uploadClient = client.newBuilder()
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    override suspend fun createVoice(apiKey: String, displayName: String, samples: List<File>): CreatedVoice {
        if (samples.isEmpty()) throw VoiceException("Koi sample nahi hai.")
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("name", displayName)
            .addFormDataPart("description", "Owner's own voice, recorded inside the app.")
        samples.forEach { form.addFormDataPart("files", it.name, it.asRequestBody(wav)) }
        val request = Request.Builder()
            .url("$base/v1/voices/add")
            .auth(apiKey)
            .post(form.build())
            .build()
        return runCall(uploadClient.newCall(request)) { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw VoiceException(describe(response.code, body))
            val parsed = try { JSONObject(body) } catch (e: Exception) { throw VoiceException("Samajh nahi aaya: ElevenLabs ka jawab padha nahi ja saka.") }
            val id = parsed.optString("voice_id")
            if (id.isBlank()) throw VoiceException("ElevenLabs ne voice id nahi di.")
            val note = if (parsed.optBoolean("requires_verification", false)) {
                "ElevenLabs is voice ko use karne se pehle verification maang raha hai. elevenlabs.io par Voices mein jaakar verify karo."
            } else null
            CreatedVoice(id, note)
        }
    }

    override suspend fun deleteVoice(apiKey: String, voiceId: String) {
        val url = "$base/v1/voices/".toHttpUrl().newBuilder().addPathSegment(voiceId).build()
        val request = Request.Builder().url(url).auth(apiKey).delete().build()
        runCall(client.newCall(request)) { response ->
            val body = response.body?.string().orEmpty()
            // 404 means it is already gone, which is what the owner wants.
            if (!response.isSuccessful && response.code != 404) throw VoiceException(describe(response.code, body))
        }
    }

    override suspend fun synthesize(
        apiKey: String,
        voiceId: String,
        text: String,
        tuning: VoiceTuning,
        onAudio: (ByteArray, Int) -> Unit
    ) {
        val url = "$base/v1/text-to-speech/".toHttpUrl().newBuilder()
            .addPathSegment(voiceId)
            .addPathSegment("stream")
            .addQueryParameter("output_format", "pcm_$sampleRate")
            .build()
        val payload = JSONObject()
            .put("text", text)
            .put("model_id", tuning.modelId)
            .put(
                "voice_settings",
                JSONObject()
                    .put("stability", tuning.stability.toDouble())
                    .put("similarity_boost", tuning.similarity.toDouble())
                    .put("use_speaker_boost", true)
            )
        val request = Request.Builder()
            .url(url)
            .auth(apiKey)
            .post(payload.toString().toRequestBody(json))
            .build()
        val newCall = client.newCall(request)
        withContext(Dispatchers.IO) {
            val job = this.coroutineContext[Job]
            val handle = job?.invokeOnCompletion { cause -> if (cause != null) newCall.cancel() }
            try {
                val response = try {
                    newCall.execute()
                } catch (e: IOException) {
                    ensureActive()
                    throw VoiceException(networkText(e))
                }
                response.use { r ->
                    if (!r.isSuccessful) throw VoiceException(describe(r.code, r.body?.string().orEmpty()))
                    val stream = r.body?.byteStream() ?: throw VoiceException("ElevenLabs ne audio nahi bheji.")
                    val buffer = ByteArray(8192)
                    var leftover = ByteArray(0) // PCM samples are 2 bytes; a chunk can end in the middle of one.
                    while (true) {
                        ensureActive()
                        val n = try {
                            stream.read(buffer, 0, buffer.size)
                        } catch (e: IOException) {
                            ensureActive()
                            throw VoiceException(networkText(e))
                        }
                        if (n < 0) break
                        if (n == 0) continue
                        val data = if (leftover.isEmpty()) buffer.copyOf(n) else leftover + buffer.copyOf(n)
                        val even = data.size and 1.inv()
                        if (even > 0) onAudio(data, even)
                        leftover = data.copyOfRange(even, data.size)
                    }
                }
            } finally {
                handle?.dispose()
            }
        }
    }

    /** Runs a blocking OkHttp call off the main thread and cancels it when the coroutine is cancelled. */
    private suspend fun <T> runCall(call: Call, block: (Response) -> T): T = withContext(Dispatchers.IO) {
        val handle = this.coroutineContext[Job]?.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
        try {
            try {
                call.execute().use(block)
            } catch (e: IOException) {
                ensureActive()
                throw VoiceException(networkText(e))
            }
        } finally {
            handle?.dispose()
        }
    }

    private fun networkText(e: IOException): String =
        "Internet ya ElevenLabs se connection nahi hua (${e.javaClass.simpleName})."

    /** Turns an ElevenLabs error body into one readable line. The server's own message is kept because it names the real cause. */
    private fun describe(code: Int, body: String): String {
        val server = serverMessage(body)
        val hint = when (code) {
            401 -> "Key galat hai ya is key ke plan mein ye feature nahi hai."
            402, 429 -> "Quota ya limit khatam ho gayi lagti hai."
            422 -> "ElevenLabs ne request nahi maani (sample ya settings galat)."
            else -> "ElevenLabs error."
        }
        return "$hint (HTTP $code)" + if (server.isNotBlank()) ": $server" else ""
    }

    private fun serverMessage(body: String): String {
        if (body.isBlank()) return ""
        return try {
            val root = JSONObject(body)
            when (val detail = root.opt("detail")) {
                is JSONObject -> detail.optString("message").ifBlank { detail.optString("status") }
                is JSONArray -> (0 until detail.length()).joinToString("; ") {
                    detail.optJSONObject(it)?.optString("msg") ?: detail.optString(it)
                }
                is String -> detail
                else -> ""
            }
        } catch (e: Exception) {
            body.take(160)
        }
    }
}
