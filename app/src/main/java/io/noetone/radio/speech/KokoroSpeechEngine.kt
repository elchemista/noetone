package io.noetone.radio.speech

import android.content.Context
import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import io.noetone.radio.R
import io.noetone.radio.localizedContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException

class KokoroSpeechEngine(private val store: KokoroModelStore) : Closeable {
    private val synthesisLock = Mutex()
    private val lifecycleLock = Any()
    private var closed = false
    private var running = false
    private var session: Session? = null

    suspend fun synthesize(
        text: String,
        voiceId: String,
        destination: File,
        speed: Float = DEFAULT_SPEED,
        pauseAfterMs: Int = DEFAULT_PAUSE_MS,
        onProgress: (Progress) -> Unit = {},
    ): Long = withContext(Dispatchers.IO) {
        val context = localizedContext(store.appContext)
        require(text.isNotBlank()) { context.getString(R.string.speech_segment_empty) }
        require(voiceId in VOICE_IDS) { context.getString(R.string.speech_voice_unavailable) }
        require(speed > 0f && speed <= 4f) { context.getString(R.string.speech_speed_invalid) }
        require(pauseAfterMs in 0..5000) { context.getString(R.string.speech_pause_invalid) }
        synthesisLock.withLock {
            synchronized(lifecycleLock) {
                checkOpen(context)
                running = true
            }
            try {
                if (!store.isInstalled) throw IOException(context.getString(R.string.speech_model_required))
                val task = sessionFor(speed, context) { onProgress(Progress.LoadingModel) }
                val parent = destination.absoluteFile.parentFile
                    ?: throw IOException(context.getString(R.string.speech_audio_destination))
                parent.mkdirs()
                val pcm = File.createTempFile("kokoro-", ".pcm", parent)
                try {
                    if (parent.usableSpace < MIN_AUDIO_SPACE) {
                        throw IOException(context.getString(R.string.speech_audio_storage_low))
                    }
                    var renderedSamples = 0L
                    onProgress(Progress.Synthesizing)
                    val gain = PcmSegmentWriter(pcm, context).use { writer ->
                        task.synthesizeStream(text, SynthesisOptions(voiceId = voiceId)).collect { chunk ->
                            currentCoroutineContext().ensureActive()
                            synchronized(lifecycleLock) { checkOpen(context) }
                            check(chunk.sampleRateHz == KokoroAudio.SAMPLE_RATE) {
                                context.getString(R.string.speech_sample_rate)
                            }
                            writer.write(chunk.samples)
                            if (chunk.samples.isNotEmpty()) {
                                renderedSamples += chunk.samples.size
                                onProgress(Progress.RenderedAudio(renderedSamples * 1000 / KokoroAudio.SAMPLE_RATE))
                            }
                        }
                        currentCoroutineContext().ensureActive()
                        synchronized(lifecycleLock) { checkOpen(context) }
                        writer.finish(pauseAfterMs)
                    }
                    onProgress(Progress.Encoding)
                    KokoroAudio.encode(pcm, destination, gain, context)
                } finally {
                    pcm.delete()
                }
            } finally {
                val taskToClose = synchronized(lifecycleLock) {
                    running = false
                    if (closed) detachSession() else null
                }
                taskToClose?.close()
            }
        }
    }

    private fun sessionFor(speed: Float, context: Context, onLoading: () -> Unit): TextToSpeech {
        val previous = synchronized(lifecycleLock) {
            checkOpen(context)
            session?.takeIf { it.speed == speed }?.let { return it.task }
            detachSession()
        }
        previous?.close()
        onLoading()
        val cacheDirectory = File(context.cacheDir, "kokoro/${KokoroModelStore.MODEL_REVISION}/$REVISION")
        val cachePath = cacheDirectory.takeIf { it.isDirectory || it.mkdirs() }?.absolutePath.orEmpty()
        val task = openKokoro(store.modelFile, speed, context, cachePath)
        synchronized(lifecycleLock) {
            session = Session(speed, task)
            checkOpen(context)
        }
        return task
    }

    private fun detachSession(): TextToSpeech? {
        val task = session?.task
        session = null
        return task
    }

    private fun checkOpen(context: Context) {
        check(!closed) { context.getString(R.string.speech_engine_closed) }
    }

    override fun close() {
        val taskToClose = synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            if (running) {
                session?.task?.cancel()
                null
            } else {
                detachSession()
            }
        }
        taskToClose?.close()
    }

    private data class Session(val speed: Float, val task: TextToSpeech)

    sealed interface Progress {
        data object LoadingModel : Progress
        data object Synthesizing : Progress
        data class RenderedAudio(val durationMs: Long) : Progress
        data object Encoding : Progress
    }

    companion object {
        const val REVISION = "mediapipe-1.2.3-cpu-aac-v1"
        val DEFAULT_VOICE_ID = SpeechLanguage.ITALIAN.narratorVoiceId
        val HOST_VOICE_ID = SpeechLanguage.ITALIAN.hostVoiceId
        const val DEFAULT_SPEED = 0.95f
        const val DEFAULT_PAUSE_MS = 400
        private const val MIN_AUDIO_SPACE = 5 * 1024 * 1024L
    }
}

private val VOICE_IDS = SpeechLanguage.entries.flatMap { it.voiceIds }.toSet()

internal suspend fun verifyKokoroBundle(bundle: File, appContext: Context) {
    val context = localizedContext(appContext)
    openKokoro(bundle, KokoroSpeechEngine.DEFAULT_SPEED, context).use { task ->
        for (language in SpeechLanguage.entries) {
            currentCoroutineContext().ensureActive()
            val sample = when (language) {
                SpeechLanguage.ITALIAN -> "La radio personale è pronta per raccontare una nuova storia."
                SpeechLanguage.ENGLISH -> "Personal Radio is ready to tell a new story."
            }
            val result = task.synthesize(
                sample,
                SynthesisOptions(voiceId = language.narratorVoiceId),
            )
            if (result.sampleRateHz != KokoroAudio.SAMPLE_RATE ||
                result.samples.size < KokoroAudio.SAMPLE_RATE ||
                result.samples.none { it.isFinite() && kotlin.math.abs(it) > 0.001f }
            ) {
                throw IOException(context.getString(R.string.speech_sample_invalid, language.tag))
            }
        }
    }
}

private fun openKokoro(bundle: File, speed: Float, context: Context, cachePath: String = ""): TextToSpeech {
    val task = try {
        TextToSpeech.create(
            TextToSpeechOptions(
                baseOptions = BaseOptions.builder()
                    .setModelAssetPath(bundle.absolutePath)
                    .setDelegate(Delegate.CPU)
                    .build(),
                defaultVoiceId = KokoroSpeechEngine.DEFAULT_VOICE_ID,
                speakingRate = speed,
                cacheDir = cachePath,
            ),
        )
    } catch (error: LinkageError) {
        throw IOException(context.getString(R.string.speech_runtime_unavailable), error)
    }
    try {
        val voices = task.listVoices().map { it.voiceId }.toSet()
        if (!voices.containsAll(VOICE_IDS)) {
            throw IOException(context.getString(R.string.speech_voice_pack_incomplete))
        }
        return task
    } catch (error: Exception) {
        task.close()
        throw error
    }
}
