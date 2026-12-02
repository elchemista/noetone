package io.noetone.radio

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import io.noetone.radio.speech.SpeechLanguage
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class ContentFileImporter(
    private val app: RadioApplication,
    private val requestContext: Context? = null,
) {
    private val messages get() = requestContext ?: localizedContext(app)

    private fun message(resource: Int): String = messages.getString(resource)

    suspend fun import(
        uri: Uri,
        replaceConflicts: Boolean = false,
        language: SpeechLanguage = SpeechLanguage.ITALIAN,
    ): String = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { message(R.string.import_android_picker_required) }
        val resolver = app.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }.orEmpty()
        val title = name.substringBeforeLast('.', name)
        val mime = resolver.getType(uri).orEmpty()
        val isAudio = mime.startsWith("audio/") || name.substringAfterLast('.').lowercase() in audioExtensions
        resolver.openInputStream(uri)?.use { input ->
            if (isAudio) importAudio(input, title, name) else {
                val buffer = java.io.ByteArrayOutputStream()
                copy(input, buffer, MAX_TEXT_BYTES)
                val contents = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(buffer.toByteArray()))
                    .toString().removePrefix("\uFEFF")
                if (name.endsWith(".json", true) || mime == "application/json") {
                    app.repository.importJson(contents, replaceConflicts, messageContext = messages)
                } else {
                    app.repository.importText(title, contents, language = language, messageContext = messages)
                }
            }
        } ?: error(message(R.string.import_file_unreadable))
    }

    internal suspend fun importAudio(input: InputStream, title: String, name: String): String {
        val directory = File(app.filesDir, "audio").apply { mkdirs() }
        val extension = name.substringAfterLast('.').lowercase().takeIf { it in audioExtensions } ?: "audio"
        val file = File(directory, "import-${UUID.randomUUID()}.$extension")
        var saved = false
        try {
            file.outputStream().use { output ->
                copy(input, output, directory.usableSpace - 16L * 1024 * 1024)
                output.fd.sync()
            }
            val length = durationMs(file)
            return withContext(NonCancellable) {
                app.repository.importAudio(title, file.absolutePath, length, messageContext = messages).also { saved = true }
            }
        } finally {
            if (!saved) file.delete()
        }
    }

    private fun durationMs(file: File): Long {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (index in 0 until extractor.trackCount) {
                val track = extractor.getTrackFormat(index)
                if (track.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") != true) continue
                if (!track.containsKey(MediaFormat.KEY_DURATION)) continue
                val duration = track.getLong(MediaFormat.KEY_DURATION) / 1000
                extractor.selectTrack(index)
                if (duration > 0 && extractor.sampleTrackIndex != -1) return duration
                extractor.unselectTrack(index)
            }
        } finally {
            extractor.release()
        }
        error(message(R.string.import_audio_track_unreadable))
    }

    private suspend fun copy(input: InputStream, output: OutputStream, limit: Long) {
        val bytes = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(bytes)
            if (count < 0) break
            total += count
            check(total <= limit) { message(R.string.import_file_too_large) }
            output.write(bytes, 0, count)
        }
    }

    private companion object {
        const val MAX_TEXT_BYTES = 8L * 1024 * 1024
        val audioExtensions = setOf("m4a", "mp3", "wav", "aac", "ogg", "opus", "flac")
    }
}
