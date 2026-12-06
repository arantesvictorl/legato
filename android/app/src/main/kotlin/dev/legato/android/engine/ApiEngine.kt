package dev.legato.android.engine

import android.content.Context
import dev.legato.android.R
import dev.legato.core.Wav
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Any service that speaks the OpenAI transcription API: Groq, OpenAI, or a server of your own. */
class ApiEngine(context: Context, private val client: OkHttpClient) {
    private val context = context.applicationContext

    suspend fun transcribe(
        samples: FloatArray, baseURL: String, model: String, key: String, language: String, vocabulary: List<String>,
    ): String {
        val url = endpoint(baseURL, "audio/transcriptions")
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("response_format", "json")
            .apply {
                if (language != "auto") addFormDataPart("language", language)
                if (vocabulary.isNotEmpty()) addFormDataPart("prompt", vocabulary.joinToString(", "))
            }
            .addFormDataPart("file", "dictation.wav", Wav.encode(samples).toRequestBody("audio/wav".toMediaType()))
            .build()
        val request = Request.Builder().url(url).post(body).authorized(key).build()
        val json = send(request, TRANSCRIBE_TIMEOUT_SECONDS)
        return (json["text"] as? JsonPrimitive)?.contentOrNull ?: ""
    }

    /** Optional pass through a chat model to tidy the transcript. */
    suspend fun cleanUp(text: String, baseURL: String, model: String, key: String, prompt: String): String {
        val url = endpoint(baseURL, "chat/completions")
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", 0)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", prompt)
                }
                addJsonObject {
                    put("role", "user")
                    put("content", text)
                }
            }
        }
        val body = payload.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(url).post(body).authorized(key).build()
        val json = send(request, CLEANUP_TIMEOUT_SECONDS)
        val choice = (json["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        val message = choice?.get("message") as? JsonObject
        val cleaned = (message?.get("content") as? JsonPrimitive)?.contentOrNull?.trim() ?: ""
        return cleaned.ifEmpty { text }
    }

    private fun endpoint(baseURL: String, path: String): HttpUrl =
        (baseURL.trim().trimEnd('/') + "/" + path).toHttpUrlOrNull()
            ?: throw EngineException(context.getString(R.string.engine_bad_url))

    private fun Request.Builder.authorized(key: String): Request.Builder =
        if (key.isEmpty()) this else header("Authorization", "Bearer $key")

    private suspend fun send(request: Request, timeoutSeconds: Long): JsonObject {
        val call = client.newBuilder()
            .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .build()
            .newCall(request)
        val (status, text) = suspendCancellableCoroutine<Pair<Int, String>> { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val content = response.use { it.body?.string() ?: "" }
                        if (continuation.isActive) continuation.resume(response.code to content)
                    } catch (e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }
        val parsed = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: Exception) {
            null
        }
        if (status !in 200..299) {
            val detail = ((parsed?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull
            throw EngineException(detail ?: "HTTP $status")
        }
        // An answer that is not the expected JSON is a failure to retry, not silence.
        return parsed ?: throw EngineException(context.getString(R.string.engine_unexpected_answer))
    }

    private companion object {
        const val TRANSCRIBE_TIMEOUT_SECONDS = 60L
        const val CLEANUP_TIMEOUT_SECONDS = 8L
    }
}
