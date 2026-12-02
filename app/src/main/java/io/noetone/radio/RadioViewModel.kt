package io.noetone.radio

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import io.noetone.radio.data.Episode
import io.noetone.radio.data.ImportConflictException
import io.noetone.radio.data.JobState
import io.noetone.radio.playback.EPISODE_ID
import io.noetone.radio.playback.MINUTES
import io.noetone.radio.playback.NIGHT
import io.noetone.radio.playback.PLAY_EPISODE
import io.noetone.radio.playback.PLAY_RADIO
import io.noetone.radio.playback.PlaybackService
import io.noetone.radio.playback.SEGMENT_ID
import io.noetone.radio.playback.SET_TIMER
import io.noetone.radio.playback.SET_NIGHT
import io.noetone.radio.playback.SKIP_RADIO
import io.noetone.radio.playback.readyForRadio
import io.noetone.radio.speech.KokoroModelStore
import io.noetone.radio.speech.KokoroSpeechEngine
import io.noetone.radio.ui.PodcastUi
import io.noetone.radio.ui.RadioAction
import io.noetone.radio.ui.RadioUiState
import io.noetone.radio.ui.SegmentUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@UnstableApi
class RadioViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as RadioApplication
    private val repo = app.repository
    private val importer = ContentFileImporter(app)
    private var revisionUri: Uri? = null
    private val screen = MutableStateFlow(RadioUiState(
        modelInstalled = app.models.isInstalled,
        modelDownloadSize = "295 MB",
        modelFilename = KokoroModelStore.MODEL_NAME,
    ))
    private val controller = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java)))
        .buildAsync()

    private val podcasts = repo.episodes.map { episodes -> episodes.map(Episode::toUi) }
    val state = combine(podcasts, app.playback, app.generation, screen) { episodes, playback, generation, current ->
        current.copy(
            episodes = episodes,
            playingEpisodeId = playback.episodeId,
            playingSegmentId = playback.segmentId,
            isPlaying = playback.playing,
            isRadioPlayback = playback.radio,
            positionMs = playback.positionMs,
            durationMs = playback.durationMs,
            playbackSpeed = playback.speed,
            timerMinutes = playback.timerMinutes,
            nightMode = playback.night,
            playingVoice = playback.voice,
            playingLabel = playback.label,
            isGenerating = generation.episodeId != null,
            generatingEpisodeId = generation.episodeId,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, screen.value)

    init {
        viewModelScope.launch {
            app.playback.map { it.error }.distinctUntilChanged().collect { it?.let(::message) }
        }
        viewModelScope.launch {
            app.generation.map { it.message }.distinctUntilChanged().collect { it?.let(::message) }
        }
        runAction { app.restoreQueueIfIdle() }
    }

    fun handle(action: RadioAction) {
        when (action) {
            is RadioAction.ImportText -> runAction {
                imported(repo.importText(action.title, action.text, action.radioEligible))
            }
            is RadioAction.SelectEpisode -> select(action.id)
            is RadioAction.Generate -> generate(action.id, false)
            is RadioAction.Retry -> generate(action.id, true)
            RadioAction.PauseGeneration -> runAction { GenerationService.pause(app) }
            is RadioAction.Play -> command(PLAY_EPISODE, Bundle().apply {
                putString(EPISODE_ID, action.id)
                putString(SEGMENT_ID, action.segmentId)
            })
            RadioAction.PlayRadio -> command(PLAY_RADIO)
            RadioAction.SkipRadio -> command(SKIP_RADIO)
            RadioAction.TogglePlayback -> runAction {
                val player = awaitController()
                if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) player.pause()
                else {
                    if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition(0)
                    player.play()
                }
            }
            is RadioAction.SetSpeed -> runAction { awaitController().setPlaybackSpeed(action.speed) }
            is RadioAction.SetTimer -> command(SET_TIMER, Bundle().apply { putInt(MINUTES, action.minutes ?: 0) })
            is RadioAction.SetNight -> command(SET_NIGHT, Bundle().apply { putBoolean(NIGHT, action.enabled) })
            RadioAction.DownloadModel -> provision { app.models.download(it) }
            RadioAction.DismissMessage -> screen.update { it.copy(message = null) }
            RadioAction.ConfirmRevision -> {
                revisionUri?.let { uri -> runAction { imported(importer.import(uri, replaceConflicts = true)) } }
                clearRevision()
            }
            RadioAction.CancelRevision -> clearRevision()
            RadioAction.CopyEditorialPrompt -> runAction {
                val prompt = withContext(Dispatchers.IO) {
                    fun readAsset(name: String) = app.assets.open(name).bufferedReader().use { it.readText().trim() }
                    readAsset("prompt-it.txt") + "\n\n" + readAsset("schema-v1.json")
                }
                app.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Prompt Personal Radio", prompt))
                message("Prompt e schema copiati.")
            }
            RadioAction.PickContent, RadioAction.PickModel -> Unit
        }
    }

    fun importFile(uri: Uri) = runAction {
        try {
            imported(importer.import(uri))
        } catch (conflict: ImportConflictException) {
            revisionUri = uri
            screen.update { it.copy(revisionMessage = conflict.localizedMessage) }
        }
    }

    private fun clearRevision() {
        revisionUri = null
        screen.update { it.copy(revisionMessage = null) }
    }

    fun importModel(uri: Uri) = provision { app.models.install(uri, it) }

    private fun provision(install: suspend ((Float) -> Unit) -> Unit) {
        if (screen.value.modelInstalling) return
        screen.update { it.copy(modelInstalling = true, modelProgress = 0f, modelMessage = null) }
        viewModelScope.launch {
            var status: String? = null
            try {
                install { progress -> screen.update { it.copy(modelProgress = progress) } }
                status = "Kokoro è pronto per la sintesi offline."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.localizedMessage ?: "Installazione del modello non riuscita."
            } finally {
                screen.update { it.copy(modelInstalling = false, modelProgress = null,
                    modelInstalled = app.models.isInstalled, modelMessage = status) }
            }
        }
    }

    private fun generate(id: String, retry: Boolean) = runAction {
        check(app.models.isInstalled) { "Installa Kokoro dalle impostazioni audio." }
        check(app.generation.value.episodeId == null) { "Sospendi la generazione in corso per cambiare episodio." }
        if (retry) repo.retryFailed(id)
        GenerationService.start(app, id)
    }

    private fun select(id: String) = screen.update { it.copy(selectedEpisodeId = id) }

    private fun imported(id: String) = screen.update {
        it.copy(selectedEpisodeId = id, importSequence = it.importSequence + 1)
    }

    private fun message(text: String) = screen.update { it.copy(message = text) }

    private fun command(name: String, args: Bundle = Bundle.EMPTY) = runAction {
        awaitController().sendCustomCommand(SessionCommand(name, Bundle.EMPTY), args)
    }

    private suspend fun awaitController(): MediaController = suspendCancellableCoroutine { continuation ->
        controller.addListener({
            try {
                continuation.resume(controller.get())
            } catch (error: Exception) {
                continuation.resumeWithException(error)
            }
        }, app.mainExecutor)
    }

    private fun runAction(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message(error.localizedMessage ?: "Operazione non riuscita.")
            }
        }
    }

    override fun onCleared() {
        MediaController.releaseFuture(controller)
        super.onCleared()
    }
}

private fun Episode.toUi(): PodcastUi {
    val host = transitions.filterNot { it.pending }
    return PodcastUi(
        id = id, title = title, description = description,
        segments = segments.map { SegmentUi(it.id, it.title, it.audioPath != null, it.durationMs, it.chapterTitle) },
        ready = segments.count { it.audioPath != null } + host.count { it.audioPath != null },
        total = segments.size + host.size,
        failed = segments.count { it.state == JobState.FAILED } + host.count { it.state == JobState.FAILED },
        estimatedDurationMs = segments.sumOf {
            if (it.audioPath != null) it.durationMs else it.text.wordCount() * 500L
        },
        durationMs = segments.sumOf { it.durationMs },
        radioReady = readyForRadio.isNotEmpty(),
        narratorName = when (segments.firstOrNull()?.voiceId) {
            KokoroSpeechEngine.DEFAULT_VOICE_ID -> "Sara"
            KokoroSpeechEngine.HOST_VOICE_ID -> "Nicola"
            else -> null
        },
    )
}

private val words = Regex("\\S+")
private fun String.wordCount(): Int = words.findAll(this).count()
