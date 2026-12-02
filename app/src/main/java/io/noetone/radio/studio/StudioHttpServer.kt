package io.noetone.radio.studio

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Configuration
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.IStatus
import fi.iki.elonen.NanoHTTPD.Response.Status
import androidx.annotation.StringRes
import io.noetone.radio.ContentFileImporter
import io.noetone.radio.R
import io.noetone.radio.RadioApplication
import io.noetone.radio.data.ImportConflictException
import io.noetone.radio.data.JobState
import io.noetone.radio.localizedContext
import io.noetone.radio.runtimeString
import io.noetone.radio.speech.KokoroModelStore
import io.noetone.radio.speech.SpeechLanguage
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class StudioHttpServer(
    private val app: RadioApplication,
    ipv4: String,
    port: Int,
) : NanoHTTPD(ipv4, port) {
    private val host = "$ipv4:$port"
    val address = "http://$host"
    private val repository = app.repository
    private val client = StudioSession(repository, app)
    val pairingCode: String get() = client.code
    private val requests = SupervisorJob()
    private val socketLifecycle = Any()

    init {
        setAsyncRunner(object : DefaultAsyncRunner() {
            override fun exec(handler: ClientHandler) {
                if (running.size >= 16) handler.close()
                else super.exec(handler)
            }
        })
    }

    override fun start() = synchronized(socketLifecycle) {
        requests.ensureActive()
        require(app.assets.list("studio")?.contains("index.html") == true) { app.runtimeString(R.string.studio_assets_missing) }
        super.start(15_000)
    }

    fun cancelRequests() { requests.cancel() }

    suspend fun shutdown() {
        synchronized(socketLifecycle) { stop() }
        client.close()
    }

    suspend fun expireLeases() = client.expire()

    override fun serve(request: IHTTPSession): Response {
        val requestContext = messageContext(request)
        val result = try {
            runBlocking(requests) { route(request, requestContext) }
        } catch (_: CancellationException) {
            errorResponse(Status.SERVICE_UNAVAILABLE, requestContext.getString(R.string.studio_stopped))
        } catch (error: StudioProblem) {
            errorResponse(error.status, requestContext.getString(error.stringRes))
        } catch (error: ImportConflictException) {
            errorResponse(Status.CONFLICT, error.message.orEmpty())
        } catch (error: IllegalArgumentException) {
            errorResponse(InvalidContent, error.message.orEmpty())
        } catch (_: JSONException) {
            errorResponse(Status.BAD_REQUEST, requestContext.getString(R.string.studio_invalid_json_request))
        } catch (_: EOFException) {
            errorResponse(Status.BAD_REQUEST, requestContext.getString(R.string.studio_upload_interrupted))
        } catch (_: IOException) {
            errorResponse(Status.BAD_REQUEST, requestContext.getString(R.string.studio_unreadable_upload))
        } catch (_: Exception) {
            errorResponse(Status.INTERNAL_ERROR, requestContext.getString(R.string.studio_request_failed))
        }
        return result.apply {
            // Every request ends after its declared body. Unsupported bodies are never read by NanoHTTPD.
            closeConnection(true)
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader("Cache-Control", "no-store")
            addHeader("Content-Security-Policy", CSP)
        }
    }

    private fun messageContext(request: IHTTPSession): Context {
        val language = request.headers["x-studio-language"]?.takeIf { it == "it" || it == "en" }
            ?: return localizedContext(app)
        val configuration = Configuration(app.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language))
        }
        return app.createConfigurationContext(configuration)
    }

    private suspend fun route(request: IHTTPSession, requestContext: Context): Response {
        val origin = request.headers["origin"]
        val fetchSite = request.headers["sec-fetch-site"]
        if (request.headers["host"] != host || (origin != null && origin != address) ||
            (fetchSite != null && fetchSite != "none" && fetchSite != "same-origin")
        ) fail(Status.FORBIDDEN, R.string.studio_unknown_address)

        val path = request.uri
        val method = request.method
        if (method == Method.GET || method == Method.HEAD) {
            if (path == "/") return embedded("studio/index.html", "text/html; charset=utf-8")
            if (path == "/assets/${KokoroModelStore.MODEL_NAME}") return model()
            if (path.startsWith("/assets/")) return studioAsset(path)
        }
        if (method == Method.POST || method == Method.PUT) {
            // Studio only writes from its page and verifies the explicit Origin sent by a browser fetch.
            if (origin != address) fail(Status.FORBIDDEN, R.string.studio_invalid_origin)
        }
        if (method == Method.POST && path == "/api/v1/pair") {
            val code = request.jsonBody(1024).getString("code")
            if (code.length != 6 || code.any { it !in '0'..'9' }) fail(Status.BAD_REQUEST, R.string.studio_enter_six_digits)
            return json(JSONObject().put("token", client.pair(code)))
        }
        if (!path.startsWith("/api/v1/")) fail(Status.NOT_FOUND, R.string.studio_unknown_resource)
        val header = request.headers["authorization"].orEmpty()
        if (!header.startsWith("Bearer ")) fail(Status.UNAUTHORIZED, R.string.studio_pair_browser)
        val bearer = header.removePrefix("Bearer ")
        client.authenticate(bearer)
        return when {
            method == Method.GET && path == "/api/v1/status" -> json(JSONObject()
                .put("modelAvailable", app.models.isBundled || app.models.isInstalled))
            method == Method.GET && path == "/api/v1/episodes" -> episodes()
            method == Method.POST && path == "/api/v1/import" -> importContent(request, requestContext)
            method == Method.POST && path == "/api/v1/audio/import" -> importAudio(request, requestContext)
            method == Method.POST && path == "/api/v1/jobs/claim" -> claim(request, bearer)
            method == Method.POST && path == "/api/v1/jobs/retry" -> retry(request)
            else -> {
                val match = JOB_PATH.matchEntire(path) ?: fail(Status.NOT_FOUND, R.string.studio_unknown_resource)
                val (id, operation) = match.destructured
                jobOperation(request, requestContext, bearer, id, operation)
            }
        }
    }

    private fun model(): Response {
        if (app.models.isInstalled) {
            val file = app.models.modelFile
            return newFixedLengthResponse(Status.OK, BINARY, file.inputStream().buffered(), file.length())
        }
        if (app.models.isBundled) return embedded("kokoro/${KokoroModelStore.MODEL_NAME}", BINARY)
        fail(Status.NOT_FOUND, R.string.studio_prepare_kokoro)
    }

    private fun studioAsset(path: String): Response {
        if (!ASSET_PATH.matches(path) || path.split('/').any { it == "." || it == ".." }) {
            fail(Status.NOT_FOUND, R.string.studio_unknown_resource)
        }
        val mime = when (path.substringAfterLast('.')) {
            "js", "mjs" -> "text/javascript; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "wasm" -> "application/wasm"
            "json" -> "application/json"
            "woff2" -> "font/woff2"
            else -> BINARY
        }
        return embedded("studio$path", mime)
    }

    private fun embedded(path: String, mime: String): Response {
        val open = try { app.assets.open(path, AssetManager.ACCESS_STREAMING) }
        catch (_: IOException) { fail(Status.NOT_FOUND, R.string.studio_file_unavailable) }
        return try { newFixedLengthResponse(Status.OK, mime, open, open.available().toLong()) }
        catch (error: Exception) { open.close(); throw error }
    }

    private suspend fun episodes(): Response {
        val entries = JSONArray()
        for (episode in repository.episodes.first()) {
            val jobs = episode.segments.map { it.state } + episode.transitions.filterNot { it.pending }.map { it.state }
            entries.put(JSONObject().put("id", episode.id).put("title", episode.title)
                .put("ready", jobs.count { it == JobState.READY }).put("total", jobs.size)
                .put("queued", jobs.count { it == JobState.QUEUED }).put("running", jobs.count { it == JobState.RUNNING })
                .put("failed", jobs.count { it == JobState.FAILED }))
        }
        return json(JSONObject().put("episodes", entries))
    }

    private suspend fun importContent(request: IHTTPSession, requestContext: Context): Response {
        val body = request.jsonBody(MAX_IMPORT_BYTES)
        val text = body.getString("text")
        val id = when (body.getString("format")) {
            "text" -> {
                val language = SpeechLanguage.fromTag(body.optString("language", "it"))
                    ?: fail(InvalidContent, R.string.studio_invalid_speech_language)
                repository.importText(
                    body.optString("title").take(200), text, body.optBoolean("radioEligible"), language,
                    messageContext = requestContext,
                )
            }
            "json" -> repository.importJson(text, body.optBoolean("replaceConflicts"), messageContext = requestContext)
            else -> fail(Status.BAD_REQUEST, R.string.studio_choose_text_or_json)
        }
        return json(JSONObject().put("episodeId", id))
    }

    private suspend fun importAudio(request: IHTTPSession, requestContext: Context): Response {
        if (!request.mimeType.startsWith("audio/") && request.mimeType != BINARY) {
            fail(Status.UNSUPPORTED_MEDIA_TYPE, R.string.studio_expected_audio_file)
        }
        val length = request.contentLength(MAX_AUDIO_IMPORT_BYTES)
        if (length == 0L) fail(InvalidContent, R.string.studio_empty_audio_file)
        val title = request.parameters["title"]?.firstOrNull().orEmpty().take(200)
        val name = request.parameters["name"]?.firstOrNull().orEmpty().take(200)
        val audio = ExactBody(request.inputStream, length)
        val id = ContentFileImporter(app, requestContext).importAudio(audio, title, name)
        return json(JSONObject().put("episodeId", id))
    }

    private suspend fun claim(request: IHTTPSession, bearer: String): Response {
        val episode = request.jsonBody(512).getString("episodeId")
        if (app.generation.value.episodeId == episode) {
            fail(Status.CONFLICT, R.string.studio_pause_phone_synthesis)
        }
        val job = client.claim(bearer, episode) ?: return empty()
        return json(JSONObject().put("id", job.id).put("attempt", job.attempt).put("text", job.text)
            .put("voiceId", job.voiceId).put("speed", job.speed.toDouble()).put("pauseAfterMs", job.pauseAfterMs))
    }

    private suspend fun retry(request: IHTTPSession): Response {
        val episode = request.jsonBody(512).getString("episodeId")
        return json(JSONObject().put("queued", repository.retryFailed(episode)))
    }

    private suspend fun jobOperation(
        request: IHTTPSession,
        requestContext: Context,
        bearer: String,
        id: String,
        operation: String,
    ): Response {
        when {
            request.method == Method.PUT && operation == "audio" -> uploadWave(request, requestContext, bearer, id)
            request.method == Method.POST && operation == "heartbeat" -> {
                client.heartbeat(bearer, id, request.jsonBody(1024).getString("attempt"))
            }
            request.method == Method.POST && operation == "fail" -> {
                val body = request.jsonBody(4096)
                client.reportFailure(bearer, id, body.getString("attempt"), body.optBoolean("retry"))
            }
            else -> fail(Status.METHOD_NOT_ALLOWED, R.string.studio_method_not_supported)
        }
        return empty()
    }

    private suspend fun uploadWave(request: IHTTPSession, requestContext: Context, bearer: String, id: String) {
        if (request.mimeType !in setOf("audio/wav", "audio/wave", "audio/x-wav")) {
            fail(Status.UNSUPPORTED_MEDIA_TYPE, R.string.studio_expected_wav)
        }
        val length = request.contentLength(MAX_AUDIO_BYTES)
        val attempt = request.headers["x-job-attempt"].orEmpty()
        val job = client.beginUpload(bearer, id, attempt) ?: return
        val directory = File(app.filesDir, "audio").apply { mkdirs() }
        val temp = File(directory, "${job.attempt}.partial.m4a")
        val asset = File(directory, "${job.attempt}.m4a")
        var published = false
        try {
            val duration = encodeBrowserWave(
                request.inputStream, length, directory, job.attempt, job.pauseAfterMs, temp, requestContext,
            )
            withContext(NonCancellable) {
                if (!temp.renameTo(asset)) throw IOException(requestContext.getString(R.string.studio_segment_save_failed))
                client.publish(bearer, job, asset.absolutePath, duration)
                published = true
            }
        } finally {
            if (!published) asset.delete()
            temp.delete()
            withContext(NonCancellable) { client.endUpload(job) }
        }
    }

    private val IHTTPSession.mimeType: String get() = headers["content-type"].orEmpty().substringBefore(';').trim().lowercase()

    private fun IHTTPSession.contentLength(limit: Long): Long {
        if (headers.containsKey("transfer-encoding")) fail(Status.LENGTH_REQUIRED, R.string.studio_exact_body_length_required)
        val length = headers["content-length"]?.toLongOrNull() ?: fail(Status.LENGTH_REQUIRED, R.string.studio_exact_body_length_required)
        if (length < 0) fail(Status.BAD_REQUEST, R.string.studio_invalid_body_length)
        if (length > limit) fail(Status.PAYLOAD_TOO_LARGE, R.string.studio_upload_too_large)
        return length
    }

    private fun IHTTPSession.jsonBody(limit: Long): JSONObject {
        if (mimeType != "application/json") fail(Status.UNSUPPORTED_MEDIA_TYPE, R.string.studio_expected_json_request)
        val bytes = ByteArray(contentLength(limit).toInt())
        DataInputStream(inputStream).readFully(bytes)
        val data = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        return JSONObject(data)
    }

    private fun json(body: JSONObject, status: IStatus = Status.OK): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", body.toString())

    private fun errorResponse(status: IStatus, message: String): Response = json(JSONObject().put("error", message), status)
    private fun empty(): Response = newFixedLengthResponse(Status.NO_CONTENT, "text/plain", "")

    companion object {
        private val ASSET_PATH = Regex("/assets/[a-zA-Z0-9._/-]{1,250}")
        private val JOB_PATH = Regex("/api/v1/jobs/([a-f0-9]{64})/(heartbeat|fail|audio)")
        private const val BINARY = "application/octet-stream"
        private const val CSP = "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self' blob:; style-src 'self'; connect-src 'self'; img-src 'self' data:; font-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"
        private const val MAX_IMPORT_BYTES = 8L * 1024 * 1024
        private const val MAX_AUDIO_BYTES = 32L * 1024 * 1024
        private const val MAX_AUDIO_IMPORT_BYTES = 1024L * 1024 * 1024
    }
}

private class ExactBody(input: InputStream, private var remaining: Long) : FilterInputStream(input) {
    override fun read(): Int {
        if (remaining == 0L) return -1
        val read = super.read()
        if (read < 0) throw EOFException()
        remaining--
        return read
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return -1
        val read = super.read(bytes, offset, minOf(length.toLong(), remaining).toInt())
        if (read < 0) throw EOFException()
        remaining -= read
        return read
    }
}

internal class StudioProblem(val status: IStatus, @StringRes val stringRes: Int) : IOException()
internal fun fail(status: IStatus, @StringRes stringRes: Int): Nothing = throw StudioProblem(status, stringRes)

internal object InvalidContent : IStatus {
    override fun getDescription(): String = "422 Unprocessable Content"
    override fun getRequestStatus(): Int = 422
}

internal object StorageFull : IStatus {
    override fun getDescription(): String = "507 Insufficient Storage"
    override fun getRequestStatus(): Int = 507
}
