package io.noetone.radio

import android.app.Application
import io.noetone.radio.data.RadioRepository
import io.noetone.radio.openrouter.OpenRouterStore
import io.noetone.radio.playback.PlaybackBookmarks
import io.noetone.radio.playback.PlaybackState
import io.noetone.radio.speech.KokoroModelStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RadioApplication : Application() {
    val repository by lazy { RadioRepository(this) }
    val models by lazy { KokoroModelStore(this) }
    val openRouter by lazy { OpenRouterStore(this) }
    val generation = MutableStateFlow(GenerationState())
    val generationLock = Mutex()
    val playback = MutableStateFlow(PlaybackState())
    internal val playbackBookmarks by lazy { PlaybackBookmarks(this, repository) }
    private val queueRecovery = Mutex()
    private var queueRecovered = false

    suspend fun recoverQueueOnce() = queueRecovery.withLock {
        if (!queueRecovered) {
            repository.recoverInterrupted()
            repository.pruneInterruptedAudio()
            queueRecovered = true
        }
    }
}

data class GenerationState(
    val episodeId: String? = null,
    val message: String? = null,
    val progressMessage: String? = null,
)
