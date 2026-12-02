package io.noetone.radio.ui

import io.noetone.radio.speech.SpeechLanguage
import io.noetone.radio.studio.StudioState

data class RadioUiState(
    val appLanguage: String = "it",
    val speechLanguage: SpeechLanguage = SpeechLanguage.ITALIAN,
    val episodes: List<PodcastUi> = emptyList(),
    val selectedEpisodeId: String? = null,
    val importSequence: Int = 0,
    val playingEpisodeId: String? = null,
    val playingSegmentId: String? = null,
    val playingVoice: String? = null,
    val playingLabel: String? = null,
    val isPlaying: Boolean = false,
    val isRadioPlayback: Boolean = false,
    val playbackEnded: Boolean = false,
    val radioResumeEpisodeId: String? = null,
    val radioResumeChapter: String? = null,
    val lastPodcastEpisodeId: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playbackSpeed: Float = 1f,
    val timerMinutes: Int? = null,
    val nightMode: Boolean = false,
    val modelInstalled: Boolean = false,
    val modelBundled: Boolean = false,
    val modelInstalling: Boolean = false,
    val modelProgress: Float? = null,
    val modelMessage: String? = null,
    val modelDownloadSize: String? = null,
    val modelFilename: String? = null,
    val isGenerating: Boolean = false,
    val generatingEpisodeId: String? = null,
    val generationProgressMessage: String? = null,
    val message: String? = null,
    val revisionMessage: String? = null,
    val studio: StudioState = StudioState(),
    val openRouterModel: String? = null,
    val openRouterRecipeKey: String? = null,
    val openRouterPrice: String? = null,
)

data class PodcastUi(
    val id: String,
    val title: String,
    val description: String = "",
    val segments: List<SegmentUi> = emptyList(),
    val chapters: List<ChapterUi> = emptyList(),
    val ready: Int = 0,
    val total: Int = 0,
    val failed: Int = 0,
    val generationInProgress: Boolean = false,
    val estimatedDurationMs: Long = 0,
    val durationMs: Long = 0,
    val radioReady: Boolean = false,
    val canResume: Boolean = false,
    val resumeRemainingMs: Long? = null,
    val narratorName: String? = null,
    val language: SpeechLanguage = SpeechLanguage.ITALIAN,
) {
    val canPlay: Boolean get() = canResume || segments.firstOrNull()?.ready == true
    val allSegmentsReady: Boolean get() = total > 0 && ready == total
}

data class SegmentUi(
    val id: String,
    val title: String,
    val ready: Boolean,
    val durationMs: Long = 0,
    val chapter: String? = null,
    val chapterId: String? = null,
)

data class ChapterUi(val id: String, val title: String)

sealed interface RadioAction {
    data class PickContent(val language: SpeechLanguage) : RadioAction
    data class CopyEditorialPrompt(val language: SpeechLanguage) : RadioAction
    data object PickModel : RadioAction
    data object PrepareModel : RadioAction
    data class ImportExample(val language: SpeechLanguage) : RadioAction
    data object PlayRadio : RadioAction
    data object SkipRadio : RadioAction
    data object TogglePlayback : RadioAction
    data object PauseGeneration : RadioAction
    data object DismissMessage : RadioAction
    data object ConfirmRevision : RadioAction
    data object CancelRevision : RadioAction
    data object StartStudio : RadioAction
    data object StopStudio : RadioAction
    data class SetAppLanguage(val tag: String) : RadioAction
    data class SetSpeechLanguage(val language: SpeechLanguage) : RadioAction
    data class ImportText(
        val title: String,
        val text: String,
        val radioEligible: Boolean = false,
        val language: SpeechLanguage = SpeechLanguage.ITALIAN,
    ) : RadioAction
    data class SelectEpisode(val id: String) : RadioAction
    data class Play(val id: String, val segmentId: String? = null) : RadioAction
    data class Generate(val id: String) : RadioAction
    data class Retry(val id: String) : RadioAction
    data class GenerateCloud(val id: String, val recipeKey: String) : RadioAction
    data class DeleteChapter(val episodeId: String, val chapterId: String) : RadioAction
    data class SetSpeed(val speed: Float) : RadioAction
    data class SetTimer(val minutes: Int?) : RadioAction
    data class SetNight(val enabled: Boolean) : RadioAction
}
