package io.noetone.radio.speech

import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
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
    ): Long = withContext(Dispatchers.IO) {
        require(text.isNotBlank()) { "Il segmento è vuoto." }
        require(voiceId in VOICE_IDS) { "Voce Kokoro non disponibile." }
        require(speed > 0f && speed <= 4f) { "Velocità Kokoro non valida." }
        require(pauseAfterMs in 0..5000) { "La pausa Kokoro deve essere tra 0 e 5000 ms." }
        synthesisLock.withLock {
            synchronized(lifecycleLock) {
                checkOpen()
                running = true
            }
            try {
                if (!store.isInstalled) throw IOException("Installa il modello Kokoro prima di generare.")
                val task = sessionFor(speed)
                val parent = destination.absoluteFile.parentFile
                    ?: throw IOException("Destinazione audio non disponibile.")
                parent.mkdirs()
                val pcm = File.createTempFile("kokoro-", ".pcm", parent)
                try {
                    if (parent.usableSpace < MIN_AUDIO_SPACE) {
                        throw IOException("Spazio insufficiente per sintetizzare il segmento.")
                    }
                    val gain = PcmSegmentWriter(pcm).use { writer ->
                        task.synthesizeStream(text, SynthesisOptions(voiceId = voiceId)).collect { chunk ->
                            currentCoroutineContext().ensureActive()
                            synchronized(lifecycleLock) { checkOpen() }
                            check(chunk.sampleRateHz == KokoroAudio.SAMPLE_RATE) {
                                "Frequenza audio Kokoro inattesa."
                            }
                            writer.write(chunk.samples)
                        }
                        currentCoroutineContext().ensureActive()
                        synchronized(lifecycleLock) { checkOpen() }
                        writer.finish(pauseAfterMs)
                    }
                    KokoroAudio.encode(pcm, destination, gain)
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

    private fun sessionFor(speed: Float): TextToSpeech {
        val previous = synchronized(lifecycleLock) {
            checkOpen()
            session?.takeIf { it.speed == speed }?.let { return it.task }
            detachSession()
        }
        previous?.close()
        val task = openKokoro(store.modelFile, speed)
        synchronized(lifecycleLock) {
            session = Session(speed, task)
            checkOpen()
        }
        return task
    }

    private fun detachSession(): TextToSpeech? {
        val task = session?.task
        session = null
        return task
    }

    private fun checkOpen() {
        check(!closed) { "Il motore Kokoro è stato chiuso." }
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

    companion object {
        const val REVISION = "mediapipe-1.2.3-cpu-aac-v1"
        const val DEFAULT_VOICE_ID = "if_sara"
        const val HOST_VOICE_ID = "im_nicola"
        const val DEFAULT_SPEED = 0.95f
        const val DEFAULT_PAUSE_MS = 400
        private const val MIN_AUDIO_SPACE = 5 * 1024 * 1024L
    }
}

private val VOICE_IDS = setOf(KokoroSpeechEngine.DEFAULT_VOICE_ID, KokoroSpeechEngine.HOST_VOICE_ID)

internal suspend fun verifyKokoroBundle(bundle: File) {
    openKokoro(bundle, KokoroSpeechEngine.DEFAULT_SPEED).use { task ->
        for (voiceId in VOICE_IDS) {
            currentCoroutineContext().ensureActive()
            val result = task.synthesize(
                "La radio personale è pronta per raccontare una nuova storia.",
                SynthesisOptions(voiceId = voiceId),
            )
            if (result.sampleRateHz != KokoroAudio.SAMPLE_RATE ||
                result.samples.size < KokoroAudio.SAMPLE_RATE ||
                result.samples.none { it.isFinite() && kotlin.math.abs(it) > 0.001f }
            ) {
                throw IOException("La prova audio italiana di Kokoro non è riuscita.")
            }
        }
    }
}

private fun openKokoro(bundle: File, speed: Float): TextToSpeech {
    val task = try {
        TextToSpeech.create(
            TextToSpeechOptions(
                baseOptions = BaseOptions.builder()
                    .setModelAssetPath(bundle.absolutePath)
                    .setDelegate(Delegate.CPU)
                    .build(),
                defaultVoiceId = KokoroSpeechEngine.DEFAULT_VOICE_ID,
                speakingRate = speed,
            ),
        )
    } catch (error: LinkageError) {
        throw IOException("Il runtime Kokoro non è disponibile per questo dispositivo.", error)
    }
    try {
        val voices = task.listVoices().map { it.voiceId }.toSet()
        if (!voices.containsAll(VOICE_IDS)) {
            throw IOException("Il modello Kokoro non include Sara e Nicola.")
        }
        return task
    } catch (error: Exception) {
        task.close()
        throw error
    }
}
