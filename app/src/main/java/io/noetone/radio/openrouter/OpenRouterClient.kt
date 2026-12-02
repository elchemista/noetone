package io.noetone.radio.openrouter

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import io.noetone.radio.R
import io.noetone.radio.runtimeString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class OpenRouterApi(context: Context, private val http: Call.Factory = sharedHttpClient) {
    private val context = context.applicationContext

    suspend fun keyStatus(key: String): OpenRouterKeyStatus {
        val data = getJson("/key", key).optJSONObject("data")
            ?: throw IOException(context.runtimeString(R.string.openrouter_key_status_missing))
        if (data.optBoolean("is_management_key") || data.optBoolean("is_provisioning_key")) {
            throw IOException(context.runtimeString(R.string.openrouter_inference_key_required))
        }
        val remaining = data.optJSONObject("effective_budget")?.optString("remaining_usd")
            ?.toBigDecimalOrNull()
            ?: data.optString("limit_remaining").toBigDecimalOrNull()
        return OpenRouterKeyStatus(remaining)
    }

    suspend fun catalog(): List<OpenRouterRoute> = coroutineScope {
        val catalog = getJson("/audio/speech/models")
        val prices = try {
            getJson("/models?output_modalities=speech").parseSpeechPrices()
        } catch (_: IOException) {
            emptyMap()
        }
        val routes = catalog.parseSpeechCatalog(prices)
        val modelIds = catalog.speechModelIdsWithMultipleProviders().intersect(routes.map(OpenRouterRoute::modelId).toSet())
        val endpointPrices = modelIds.filter(MODEL_PATH::matches).map { id ->
            async {
                id to try {
                    getJson("/models/$id/endpoints").parseSpeechEndpointPrices()
                } catch (_: IOException) {
                    emptyMap()
                }
            }
        }.awaitAll().toMap()
        routes.map { route ->
            if (route.modelId in modelIds) {
                route.copy(price = endpointPrices[route.modelId]?.get(route.provider))
            } else route
        }
    }

    suspend fun speech(
        authorization: OpenRouterAuthorization,
        text: String,
        role: String,
        speed: Float,
        destination: File,
    ): Long {
        require(text.isNotBlank()) { context.runtimeString(R.string.openrouter_empty_segment) }
        require(text.length <= 16_000) { context.runtimeString(R.string.openrouter_segment_too_long) }
        val selection = authorization.selection
        val route = selection.route
        val voice = if (role == "im_nicola") selection.hostVoice else selection.narratorVoice
        val payload = JSONObject()
            .put("model", route.modelId)
            .put("voice", voice)
            .put("input", text)
            .put("response_format", route.format)
            .put("output_delivery", "stream")
            .put("provider", JSONObject()
                .put("only", JSONArray(listOf(route.provider)))
                .put("allow_fallbacks", false))
        val minSpeed = route.minSpeed
        val maxSpeed = route.maxSpeed
        if (minSpeed != null && maxSpeed != null && minSpeed <= maxSpeed && speed.isFinite()) {
            payload.put("speed", speed.toDouble().coerceIn(minSpeed, maxSpeed))
        }
        val request = request("/audio/speech", authorization.apiKey)
            .post(SpeechBody(payload.toString().toByteArray(Charsets.UTF_8)))
            .build()
        return try {
            http.newCall(request).consume(context, route) { response ->
                val body = response.body ?: throw IOException(context.runtimeString(R.string.openrouter_empty_response))
                val mime = body.contentType()
                if (mime != null && mime.type != "audio" && (mime.type != "application" || mime.subtype != "octet-stream")) {
                    throw IOException(context.runtimeString(R.string.openrouter_unexpected_audio_format))
                }
                destination.outputStream().use { output ->
                    body.byteStream().copyWithinLimit(output, MAX_AUDIO_BYTES, context)
                }
                verifyAudio(destination, route.format)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (rejected: OpenRouterRejected) {
            if (rejected.code < 500) throw rejected
            throw IOException(context.runtimeString(R.string.openrouter_incomplete_speech_response))
        } catch (_: IOException) {
            throw IOException(context.runtimeString(R.string.openrouter_invalid_speech_response))
        }
    }

    private suspend fun getJson(path: String, key: String? = null): JSONObject =
        http.newCall(request(path, key).get().build()).consume(context) { response ->
            val body = response.body ?: throw IOException(context.runtimeString(R.string.openrouter_empty_response))
            val bytes = ByteArrayOutputStream()
            body.byteStream().copyWithinLimit(bytes, MAX_JSON_BYTES, context)
            try {
                JSONObject(bytes.toString(Charsets.UTF_8.name()))
            } catch (_: JSONException) {
                throw IOException(context.runtimeString(R.string.openrouter_unexpected_json_response))
            }
        }

    private fun request(path: String, key: String?): Request.Builder =
        Request.Builder().url("https://openrouter.ai/api/v1$path").apply {
            if (key != null) header("Authorization", "Bearer $key")
        }

    private fun verifyAudio(file: File, format: String): Long {
        val header = ByteArray(12)
        val count = file.inputStream().use { it.read(header) }
        val containerValid = when (format) {
            "mp3" -> count >= 3 && (
                String(header, 0, 3, Charsets.US_ASCII) == "ID3" ||
                    (header[0].toInt() and 0xff) == 0xff && (header[1].toInt() and 0xe0) == 0xe0
                )
            "wav" -> count >= 12 && String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WAVE"
            else -> false
        }
        if (!containerValid) throw IOException(context.runtimeString(R.string.openrouter_audio_container_mismatch))
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (index in 0 until extractor.trackCount) {
                val track = extractor.getTrackFormat(index)
                if (track.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") != true) continue
                val duration = track.getLong(MediaFormat.KEY_DURATION, 0L)
                if (duration > 0) return duration / 1000
            }
        } catch (_: RuntimeException) {
            throw IOException(context.runtimeString(R.string.openrouter_audio_unreadable))
        } finally {
            extractor.release()
        }
        throw IOException(context.runtimeString(R.string.openrouter_audio_duration_unreadable))
    }

    companion object {
        private const val MAX_AUDIO_BYTES = 40L * 1024 * 1024
        private const val MAX_JSON_BYTES = 8L * 1024 * 1024
        private val MODEL_PATH = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*/[a-zA-Z0-9][a-zA-Z0-9._:-]*")
        private val sharedHttpClient = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(75, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(3, TimeUnit.MINUTES)
            .build()
    }
}

class OpenRouterSpeechEngine internal constructor(private val api: OpenRouterApi) {
    constructor(context: Context) : this(OpenRouterApi(context))

    suspend fun synthesize(
        authorization: OpenRouterAuthorization,
        text: String,
        voiceId: String,
        speed: Float,
        out: File,
    ): Long = api.speech(authorization, text, voiceId, speed, out)
}

private class SpeechBody(private val bytes: ByteArray) : RequestBody() {
    override fun contentType(): MediaType = "application/json".toMediaType()
    override fun contentLength(): Long = bytes.size.toLong()
    override fun isOneShot(): Boolean = true
    override fun writeTo(sink: BufferedSink) {
        sink.write(bytes)
    }
}

private suspend fun <T> Call.consume(
    context: Context,
    speechRoute: OpenRouterRoute? = null,
    block: (Response) -> T,
): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, error: IOException) {
            continuation.resumeWithException(IOException(context.runtimeString(R.string.openrouter_connection_failed)))
        }

        override fun onResponse(call: Call, response: Response) {
            response.use {
                val result = try {
                    if (!continuation.isActive) return
                    if (!it.isSuccessful) {
                        val detail = if (it.code == 400 && speechRoute != null) {
                            context.runtimeString(R.string.openrouter_speech_bad_request, speechRoute.modelId, speechRoute.provider) +
                                " " + context.runtimeString(it.speechRejectionReason())
                        } else null
                        throw OpenRouterRejected(it.code, context, detail)
                    }
                    Result.success(block(it))
                } catch (error: Exception) {
                    Result.failure(error)
                }
                continuation.resumeWith(result)
            }
        }
    })
}

private fun Response.speechRejectionReason(): Int {
    // Error details from providers can echo private input. Only display localized hints.
    val error = try {
        JSONObject(peekBody(16_384L).string()).optJSONObject("error")
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }
    val message = listOfNotNull(error?.optString("message"), error?.optJSONObject("metadata")?.optString("raw"))
        .joinToString(" ").lowercase(Locale.ROOT)
    return when {
        listOf("unknown voice", "invalid voice", "unsupported voice", "supported voices:", "voice_not_found")
            .any(message::contains) -> R.string.openrouter_rejected_voice
        listOf("too long", "max_input", "input limit", "text length", "character limit", "context length", "too many characters", "too many tokens")
            .any(message::contains) -> R.string.openrouter_rejected_text_length
        listOf("response_format", "unsupported format", "audio format").any(message::contains) ->
            R.string.openrouter_rejected_audio_format
        "speed" in message -> R.string.openrouter_rejected_speed
        else -> R.string.openrouter_rejected_configuration
    }
}

private fun InputStream.copyWithinLimit(destination: OutputStream, limit: Long, context: Context) {
    val buffer = ByteArray(64 * 1024)
    var received = 0L
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        received += count
        if (received > limit) throw IOException(context.runtimeString(R.string.openrouter_response_too_large))
        destination.write(buffer, 0, count)
    }
}

private class OpenRouterRejected(val code: Int, context: Context, detail: String? = null) : IOException(
    detail ?: when (code) {
        401, 403 -> context.runtimeString(R.string.openrouter_key_or_access_rejected)
        402 -> context.runtimeString(R.string.openrouter_credit_spent)
        429 -> context.runtimeString(R.string.openrouter_rate_limited)
        else -> context.runtimeString(R.string.openrouter_request_rejected, code)
    }
)
