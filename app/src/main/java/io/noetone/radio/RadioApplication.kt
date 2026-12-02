package io.noetone.radio

import android.app.Application
import io.noetone.radio.data.RadioRepository
import io.noetone.radio.playback.PlaybackState
import io.noetone.radio.speech.KokoroModelStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RadioApplication : Application() {
    val repository by lazy { RadioRepository(this) }
    val models by lazy { KokoroModelStore(this) }
    val generation = MutableStateFlow(GenerationState())
    val generationLock = Mutex()
    val playback = MutableStateFlow(PlaybackState())

    suspend fun restoreQueueIfIdle() = generationLock.withLock {
        if (generation.value.episodeId == null) {
            repository.recoverInterrupted()
            repository.pruneInterruptedAudio()
        }
    }
}

data class GenerationState(val episodeId: String? = null, val message: String? = null)
