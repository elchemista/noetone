package io.noetone.radio

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.noetone.radio.data.Episode
import io.noetone.radio.data.ImportConflictException
import io.noetone.radio.data.JobState
import io.noetone.radio.data.PlaybackPosition
import io.noetone.radio.playback.EPISODE_ID
import io.noetone.radio.playback.CHAPTER_ID
import io.noetone.radio.playback.MINUTES
import io.noetone.radio.playback.NIGHT
import io.noetone.radio.playback.PLAY_EPISODE
import io.noetone.radio.playback.PLAY_RADIO
import io.noetone.radio.playback.PlaybackService
import io.noetone.radio.playback.SEGMENT_ID
import io.noetone.radio.playback.SET_TIMER
import io.noetone.radio.playback.SET_NIGHT
import io.noetone.radio.playback.SKIP_RADIO
import io.noetone.radio.playback.STOP_CHAPTER
import io.noetone.radio.playback.readyForRadio
import io.noetone.radio.speech.KokoroModelStore
import io.noetone.radio.speech.SpeechLanguage
import io.noetone.radio.studio.LocalServerService
import io.noetone.radio.ui.ChapterUi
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
    private val speechPreferences = app.getSharedPreferences("speech-settings", Context.MODE_PRIVATE)
    private val importer = ContentFileImporter(app)
    private var revisionUri: Uri? = null
    private val screen = MutableStateFlow(RadioUiState(
        speechLanguage = speechPreferences.getString(SPEECH_LANGUAGE, null)
            ?.let(SpeechLanguage::fromTag) ?: SpeechLanguage.ITALIAN,
        modelInstalled = app.models.isInstalled,
        modelBundled = app.models.isBundled,
        modelDownloadSize = "295 MB",
        modelFilename = KokoroModelStore.MODEL_NAME,
    ))
    private val controller = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java)))
        .buildAsync()

    private val podcasts = combine(repo.episodes.map { it.map(Episode::toUi) }, repo.positions) { episodes, positions ->
        episodes.map { episode -> positions[episode.id]?.let(episode::withPosition) ?: episode }
    }
    private val extraSettings = combine(app.openRouter.state, LocalServerService.state, ::Pair)
    val state = combine(podcasts, app.playback, app.generation, screen, extraSettings) { episodes, playback, generation, current, extra ->
        current.copy(
            episodes = episodes,
            playingEpisodeId = playback.episodeId,
            playingSegmentId = playback.segmentId,
            isPlaying = playback.playing,
            isRadioPlayback = playback.radio,
            playbackEnded = playback.ended,
            radioResumeEpisodeId = playback.radioResumeEpisodeId,
            radioResumeChapter = playback.radioResumeChapter,
            lastPodcastEpisodeId = playback.lastPodcastEpisodeId,
            positionMs = playback.positionMs,
            durationMs = playback.durationMs,
            playbackSpeed = playback.speed,
            timerMinutes = playback.timerMinutes,
            nightMode = playback.night,
            playingVoice = playback.voice,
            playingLabel = playback.label,
            isGenerating = generation.episodeId != null,
            generatingEpisodeId = generation.episodeId,
            generationProgressMessage = generation.progressMessage,
            studio = extra.second,
            openRouterModel = extra.first.modelId.takeIf { extra.first.configured },
            openRouterRecipeKey = extra.first.recipeKey,
            openRouterPrice = app.openRouter.priceLabelFor(localizedContext(app)),
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, screen.value)

    init {
        viewModelScope.launch {
            app.playback.map { it.error }.distinctUntilChanged().collect { it?.let(::message) }
        }
        viewModelScope.launch {
            app.generation.map { it.message }.distinctUntilChanged().collect { it?.let(::message) }
        }
        runAction { app.recoverQueueOnce() }
        if (screen.value.modelBundled && !screen.value.modelInstalled) prepareModel()
    }

    fun handle(action: RadioAction) {
        when (action) {
            is RadioAction.ImportText -> runAction {
                imported(repo.importText(action.title, action.text, action.radioEligible, action.language))
            }
            is RadioAction.SetSpeechLanguage -> {
                speechPreferences.edit().putString(SPEECH_LANGUAGE, action.language.tag).apply()
                screen.update { it.copy(speechLanguage = action.language) }
            }
            is RadioAction.SelectEpisode -> select(action.id)
            is RadioAction.Generate -> generate(action.id, false)
            is RadioAction.Retry -> generate(action.id, true)
            is RadioAction.GenerateCloud -> generate(action.id, retry = true, cloudRecipe = action.recipeKey)
            is RadioAction.DeleteChapter -> runAction {
                if (app.playback.value.episodeId == action.episodeId) {
                    val result = awaitController().sendCustomCommand(
                        SessionCommand(STOP_CHAPTER, Bundle.EMPTY),
                        Bundle().apply { putString(CHAPTER_ID, action.chapterId) },
                    ).awaitValue()
                    check(result.resultCode == SessionResult.RESULT_SUCCESS) { localized(R.string.vm_pause_before_delete) }
                }
                if (repo.deleteChapter(action.episodeId, action.chapterId)) message(localized(R.string.vm_chapter_deleted))
            }
            RadioAction.StartStudio -> runAction { LocalServerService.start(app) }
            RadioAction.StopStudio -> runAction { LocalServerService.stop(app) }
            RadioAction.PauseGeneration -> runAction { GenerationService.pause(app) }
            is RadioAction.Play -> command(PLAY_EPISODE, Bundle().apply {
                putString(EPISODE_ID, action.id)
                putString(SEGMENT_ID, action.segmentId)
            })
            RadioAction.PlayRadio -> command(PLAY_RADIO)
            RadioAction.SkipRadio -> command(SKIP_RADIO)
            RadioAction.TogglePlayback -> runAction {
                val player = awaitController()
                val playback = app.playback.value
                val episodeId = playback.episodeId
                when {
                    player.playbackState == Player.STATE_ENDED && playback.radio ->
                        player.sendCustomCommand(SessionCommand(SKIP_RADIO, Bundle.EMPTY), Bundle.EMPTY)
                    player.playbackState == Player.STATE_ENDED && episodeId != null ->
                        player.sendCustomCommand(
                            SessionCommand(PLAY_EPISODE, Bundle.EMPTY),
                            Bundle().apply { putString(EPISODE_ID, episodeId) },
                        )
                    player.playWhenReady -> player.pause()
                    else -> player.play()
                }
            }
            is RadioAction.SetSpeed -> runAction { awaitController().setPlaybackSpeed(action.speed) }
            is RadioAction.SetTimer -> command(SET_TIMER, Bundle().apply { putInt(MINUTES, action.minutes ?: 0) })
            is RadioAction.SetNight -> command(SET_NIGHT, Bundle().apply { putBoolean(NIGHT, action.enabled) })
            RadioAction.PrepareModel -> prepareModel()
            RadioAction.DismissMessage -> screen.update { it.copy(message = null) }
            RadioAction.ConfirmRevision -> {
                revisionUri?.let { uri -> runAction { imported(importer.import(uri, replaceConflicts = true)) } }
                clearRevision()
            }
            RadioAction.CancelRevision -> clearRevision()
            is RadioAction.ImportExample -> runAction {
                val filename = if (action.language == SpeechLanguage.ENGLISH) "english.json" else "italiano.json"
                val json = withContext(Dispatchers.IO) {
                    app.assets.open("examples/$filename").bufferedReader().use { it.readText() }
                }
                imported(repo.importJson(json))
            }
            is RadioAction.CopyEditorialPrompt -> runAction {
                val prompt = withContext(Dispatchers.IO) {
                    fun readAsset(name: String) = app.assets.open(name).bufferedReader().use { it.readText().trim() }
                    readAsset("prompt-${action.language.tag}.txt") + "\n\n" + readAsset("schema-v1.json")
                }
                app.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText(localized(R.string.vm_prompt_title), prompt))
                message(localized(R.string.vm_prompt_copied))
            }
            is RadioAction.PickContent, is RadioAction.SetAppLanguage, RadioAction.PickModel -> Unit
        }
    }

    fun updateAppLanguage(tag: String) {
        screen.update { current ->
            if (current.appLanguage == tag) current
            else current.copy(appLanguage = tag, message = null, modelMessage = null)
        }
    }

    fun importFile(uri: Uri, language: SpeechLanguage) = runAction {
        try {
            imported(importer.import(uri, language = language))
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

    private fun prepareModel() = provision { onProgress ->
        if (screen.value.modelBundled) app.models.installBundled(onProgress)
        else app.models.download(onProgress)
    }

    private fun provision(install: suspend ((Float) -> Unit) -> Unit) {
        if (screen.value.modelInstalling) return
        screen.update { it.copy(modelInstalling = true, modelProgress = 0f, modelMessage = null) }
        viewModelScope.launch {
            var status: String? = null
            try {
                install { progress -> screen.update { it.copy(modelProgress = progress) } }
                status = localized(R.string.vm_kokoro_ready)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.localizedMessage ?: localized(R.string.vm_kokoro_setup_failed)
            } finally {
                screen.update { it.copy(modelInstalling = false, modelProgress = null,
                    modelInstalled = app.models.isInstalled, modelMessage = status) }
            }
        }
    }

    private fun generate(id: String, retry: Boolean, cloudRecipe: String? = null) = runAction {
        if (cloudRecipe != null) {
            check(app.openRouter.state.value.configured) { localized(R.string.vm_openrouter_settings) }
        } else {
            check(app.models.isInstalled) { localized(R.string.vm_kokoro_settings) }
        }
        check(app.generation.value.episodeId == null) { localized(R.string.vm_pause_before_generating) }
        GenerationService.start(app, id, cloudRecipe, retry)
    }

    private fun select(id: String) = screen.update { it.copy(selectedEpisodeId = id) }

    private fun imported(id: String) = screen.update {
        it.copy(selectedEpisodeId = id, importSequence = it.importSequence + 1)
    }

    private fun message(text: String) = screen.update { it.copy(message = text) }

    private fun command(name: String, args: Bundle = Bundle.EMPTY) = runAction {
        awaitController().sendCustomCommand(SessionCommand(name, Bundle.EMPTY), args)
    }

    private suspend fun awaitController(): MediaController = controller.awaitValue()

    private suspend fun <T> ListenableFuture<T>.awaitValue(): T = suspendCancellableCoroutine { continuation ->
        addListener({
            try {
                continuation.resume(get())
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
                message(error.localizedMessage ?: localized(R.string.vm_action_failed))
            }
        }
    }

    private fun localized(id: Int): String = localizedContext(app).getString(id)

    override fun onCleared() {
        MediaController.releaseFuture(controller)
        super.onCleared()
    }

    private companion object {
        const val SPEECH_LANGUAGE = "default_speech_language"
    }
}

private fun Episode.toUi(): PodcastUi {
    val host = transitions.filter { segments.isNotEmpty() && !it.pending }
    return PodcastUi(
        id = id, title = title, description = description,
        segments = segments.map { SegmentUi(it.id, it.title, it.audioPath != null, it.durationMs, it.chapterTitle, it.chapterId) },
        chapters = chapters.map { ChapterUi(it.id, it.title) },
        ready = segments.count { it.audioPath != null } + host.count { it.audioPath != null },
        total = segments.size + host.size,
        failed = segments.count { it.state == JobState.FAILED } + host.count { it.state == JobState.FAILED },
        generationInProgress = segments.any { it.state == JobState.RUNNING } || host.any { it.state == JobState.RUNNING },
        estimatedDurationMs = segments.sumOf {
            if (it.audioPath != null) it.durationMs else it.text.wordCount() * 500L
        },
        durationMs = segments.sumOf { it.durationMs },
        radioReady = readyForRadio.isNotEmpty(),
        narratorName = segments.firstOrNull()?.let { segment ->
            if (segment.generatedWithCloud) "OpenRouter"
            else segment.voiceId?.let { SpeechLanguage.fromVoiceId(it)?.voiceName(it) }
        },
        language = SpeechLanguage.fromTag(languageTag) ?: SpeechLanguage.ITALIAN,
    )
}

private fun PodcastUi.withPosition(saved: PlaybackPosition): PodcastUi {
    val index = segments.indexOfFirst { it.id == saved.segmentId && it.ready }
    if (index < 0 || (index == 0 && saved.positionMs <= 0)) return this
    val remaining = if (segments.all { it.ready }) {
        (durationMs - segments.take(index).sumOf { it.durationMs } - saved.positionMs).takeIf { it > 0 }
    } else null
    return copy(canResume = true, resumeRemainingMs = remaining)
}

private val words = Regex("\\S+")
private fun String.wordCount(): Int = words.findAll(this).count()
