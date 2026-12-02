package io.noetone.radio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.noetone.radio.R
import io.noetone.radio.speech.SpeechLanguage
import java.util.Locale

internal val pagePadding = PaddingValues(start = 22.dp, top = 14.dp, end = 22.dp, bottom = 24.dp)
internal val cardShape = RoundedCornerShape(22.dp)

@Composable
internal fun RadioPage(
    state: RadioUiState,
    current: PodcastUi?,
    onPlay: () -> Unit,
    onImport: () -> Unit,
    onLibrary: () -> Unit,
    onListening: () -> Unit,
    onSkip: () -> Unit,
) {
    val saved = state.episodes.firstOrNull { it.id == state.radioResumeEpisodeId }
    val next = current ?: saved ?: state.episodes.firstOrNull { it.radioReady }
    val playing = current != null && state.isPlaying
    val segment = current?.segments?.firstOrNull { it.id == state.playingSegmentId }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(stringResource(R.string.ui_brand_radio), style = MaterialTheme.typography.displaySmall)
        }
        item {
            Surface(
                shape = cardShape,
                border = BorderStroke(1.dp, Line),
                color = Panel,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.background(
                        Brush.verticalGradient(listOf(PanelHigh, Panel, Ink)),
                    ).padding(horizontal = 18.dp, vertical = 17.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (next != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(6.dp).background(if (playing) Gold else Muted, CircleShape))
                            Text(
                                when {
                                    playing -> stringResource(R.string.ui_radio_playing_label)
                                    current != null -> stringResource(R.string.ui_radio_paused_label)
                                    saved != null -> stringResource(R.string.ui_action_resume)
                                    else -> stringResource(R.string.ui_radio_ready_label)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (playing) Gold else Muted,
                            )
                        }
                    }
                    StationDial(
                        playing = playing,
                        canPlay = next != null,
                        canResume = current != null || saved != null,
                        onPlay = onPlay,
                        modifier = Modifier.widthIn(max = 245.dp).fillMaxWidth(.83f).aspectRatio(1f),
                    )
                    Text(
                        state.playingLabel?.takeIf { current != null } ?: segment?.chapter
                            ?: state.radioResumeChapter?.takeIf { saved != null } ?: next?.title
                            ?: stringResource(R.string.ui_radio_no_chapter),
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(7.dp))
                    Text(
                        when {
                            current != null -> state.playingVoice ?: current.narratorName.orEmpty()
                            next != null -> next.narratorName.orEmpty()
                            state.episodes.isEmpty() -> stringResource(R.string.ui_radio_import_hint)
                            else -> stringResource(R.string.ui_radio_generate_hint)
                        },
                        color = Muted,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
        if (current != null) {
            item {
                PlaybackTimeline(state)
                OutlinedButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.ui_action_next_chapter))
                }
            }
        }
        if (next != null) {
            item {
                TextButton(onClick = onListening) {
                    Text(if (state.nightMode) stringResource(R.string.ui_section_listening_night) else stringResource(R.string.ui_section_listening))
                }
            }
        }
        if (next == null) {
            item {
                Button(
                    onClick = if (state.episodes.isEmpty()) onImport else onLibrary,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (state.episodes.isEmpty()) stringResource(R.string.ui_action_import_content) else stringResource(R.string.ui_action_open_podcast)) }
            }
        }
    }
}

@Composable
internal fun PodcastPage(
    state: RadioUiState,
    query: String,
    onQuery: (String) -> Unit,
    onOpen: (String) -> Unit,
    onImport: () -> Unit,
) {
    val current = state.episodes.firstOrNull {
        it.id == state.playingEpisodeId && !state.isRadioPlayback && !state.playbackEnded
    }
    val continued = current ?: state.episodes.firstOrNull { it.id == state.lastPodcastEpisodeId && it.canResume }
    val term = query.trim()
    val episodes = state.episodes.filter {
        it.title.contains(term, ignoreCase = true) ||
            it.description.contains(term, ignoreCase = true) ||
            it.chapters.any { chapter -> chapter.title.contains(term, ignoreCase = true) }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.ui_brand_podcast), style = MaterialTheme.typography.displaySmall) }
        if (state.episodes.isEmpty()) {
            item {
                EmptyLibrary(onImport)
            }
        } else {
            if (continued != null && query.isBlank()) {
                item {
                    Text(stringResource(R.string.ui_podcast_continue_listening), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(9.dp))
                    LibraryRow(
                        continued,
                        onClick = { onOpen(continued.id) },
                        continueListening = true,
                        remainingMs = current?.let {
                            (state.durationMs - state.positionMs).takeIf { remaining -> it.allSegmentsReady && remaining > 0 }
                        } ?: continued.resumeRemainingMs,
                    )
                }
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQuery,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(15.dp),
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { onQuery("") }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.ui_action_clear_search))
                            }
                        }
                    } else null,
                    label = { Text(stringResource(R.string.ui_podcast_search_library)) },
                    singleLine = true,
                )
            }
            item {
                Text(
                    if (query.isBlank()) stringResource(R.string.ui_podcast_your_library) else stringResource(R.string.ui_podcast_results),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 3.dp),
                )
            }
            if (episodes.isEmpty()) {
                item { Text(stringResource(R.string.ui_podcast_no_results), color = Muted) }
            }
            items(episodes, key = { it.id }) { episode ->
                LibraryRow(episode, onClick = { onOpen(episode.id) })
            }
        }
    }
}

@Composable
private fun EmptyLibrary(onImport: () -> Unit) {
    Surface(
        color = Panel,
        shape = cardShape,
        border = BorderStroke(1.dp, Line),
    ) {
        Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EpisodeCover("library", Modifier.size(65.dp))
            Text(stringResource(R.string.ui_podcast_first_episode), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.ui_podcast_first_episode_hint), color = Muted)
            Button(onClick = onImport) { Text(stringResource(R.string.ui_action_import_content)) }
        }
    }
}

@Composable
internal fun LibraryRow(
    episode: PodcastUi,
    onClick: () -> Unit,
    continueListening: Boolean = false,
    remainingMs: Long? = null,
) {
    Surface(
        onClick = onClick,
        color = if (continueListening) PanelHigh else Panel,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EpisodeCover(episode.id, Modifier.size(58.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    episode.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    remainingMs?.let { stringResource(R.string.ui_episode_remaining, clockText(it)) }
                        ?: episodeStatus(episode),
                    style = MaterialTheme.typography.bodySmall,
                    color = Muted,
                )
            }
            Icon(
                if (continueListening) Icons.Default.PlayArrow else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = Gold,
            )
        }
    }
}

@Composable
internal fun EpisodePage(
    episode: PodcastUi,
    state: RadioUiState,
    onPlay: (String?) -> Unit,
    onGenerate: () -> Unit,
    onGenerateCloud: () -> Unit,
    onDeleteChapter: (String) -> Unit,
    onPauseGeneration: () -> Unit,
    onListening: () -> Unit,
) {
    val current = episode.id == state.playingEpisodeId && !state.isRadioPlayback
    val incomplete = episode.ready < episode.total
    val playing = current && state.isPlaying
    val generatingOnPhone = state.generatingEpisodeId == episode.id
    val segmentsByChapter = remember(episode.segments) { episode.segments.groupBy { it.chapterId } }
    var pendingDeletion by remember { mutableStateOf<ChapterUi?>(null) }
    pendingDeletion?.let { chapter ->
        AlertDialog(
            onDismissRequest = { pendingDeletion = null },
            title = { Text(stringResource(R.string.ui_dialog_delete_chapter)) },
            text = { Text(stringResource(R.string.ui_dialog_delete_chapter_message, chapter.title)) },
            confirmButton = {
                TextButton(onClick = { pendingDeletion = null; onDeleteChapter(chapter.id) }) {
                    Text(stringResource(R.string.ui_action_delete_chapter), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { pendingDeletion = null }) { Text(stringResource(R.string.ui_action_cancel)) } },
        )
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            EpisodeCover(episode.id, Modifier.size(88.dp))
            Spacer(Modifier.height(14.dp))
            Text(episode.title, style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(6.dp))
            val language = when (episode.language) {
                SpeechLanguage.ITALIAN -> R.string.ui_language_italian
                SpeechLanguage.ENGLISH -> R.string.ui_language_english
            }
            Text(listOfNotNull(episode.narratorName, stringResource(language), episodeStatus(episode, generatingOnPhone)).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium, color = Muted)
            if (episode.description.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(episode.description, color = Muted)
            }
        }
        if (episode.canPlay || current) {
            item {
                Button(onClick = { onPlay(null) }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        when {
                            playing -> stringResource(R.string.ui_action_pause)
                            episode.canResume || (current && !state.playbackEnded) -> stringResource(R.string.ui_action_resume)
                            else -> stringResource(R.string.ui_action_play)
                        }
                    )
                }
                if (current) PlaybackTimeline(state, Modifier.padding(top = 11.dp))
                TextButton(onClick = onListening) {
                    Text(if (state.nightMode) stringResource(R.string.ui_section_listening_night) else stringResource(R.string.ui_section_listening))
                }
            }
        }
        if (incomplete) {
            item {
                val label = when {
                    !state.modelInstalled -> stringResource(R.string.ui_action_prepare_kokoro)
                    episode.failed > 0 -> stringResource(R.string.ui_action_retry)
                    episode.ready > 0 -> stringResource(R.string.ui_action_generate_remaining)
                    else -> stringResource(R.string.ui_action_generate_audio)
                }
                if (generatingOnPhone) {
                    OutlinedButton(onClick = onPauseGeneration, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.ui_action_pause_generation))
                    }
                } else if (episode.canPlay) {
                    OutlinedButton(
                        onClick = onGenerate, enabled = !state.isGenerating, modifier = Modifier.fillMaxWidth(),
                    ) { Text(label) }
                } else {
                    Button(
                        onClick = onGenerate, enabled = !state.isGenerating, modifier = Modifier.fillMaxWidth(),
                    ) { Text(label) }
                }
                if (!state.isGenerating) {
                    TextButton(onClick = onGenerateCloud, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.openRouterModel == null) stringResource(R.string.ui_action_configure_openrouter) else stringResource(R.string.ui_action_generate_openrouter))
                    }
                }
                val progress = when {
                    generatingOnPhone -> state.generationProgressMessage
                    state.isGenerating && !episode.generationInProgress -> stringResource(R.string.ui_episode_other_generating)
                    else -> null
                }
                if (progress != null) {
                    Text(
                        progress,
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
        if (episode.chapters.isEmpty()) {
            item { Text(stringResource(R.string.ui_episode_no_chapters), color = Muted) }
        }
        for (chapter in episode.chapters) {
            item(key = "chapter-${chapter.id}") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(chapter.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    IconButton(onClick = { pendingDeletion = chapter }) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.ui_episode_delete_named, chapter.title), tint = Muted)
                    }
                }
            }
            items(segmentsByChapter[chapter.id].orEmpty(), key = { it.id }) { segment ->
                val active = current && segment.id == state.playingSegmentId
                SegmentRow(segment, active = active, onPlay = { onPlay(segment.id) })
            }
        }
    }
}

@Composable
private fun SegmentRow(segment: SegmentUi, active: Boolean, onPlay: () -> Unit) {
    Surface(color = if (active) PanelHigh else Panel, shape = RoundedCornerShape(12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
                Text(segment.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        active -> stringResource(R.string.ui_episode_selected)
                        segment.durationMs > 0 -> clockText(segment.durationMs)
                        segment.ready -> stringResource(R.string.ui_episode_ready)
                        else -> stringResource(R.string.ui_episode_audio_pending)
                    },
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (active) {
                Icon(Icons.Default.Check, contentDescription = null, tint = Gold, modifier = Modifier.padding(12.dp))
            } else if (segment.ready) {
                IconButton(onClick = onPlay) {
                    Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.ui_episode_play_named, segment.title), tint = Gold)
                }
            }
        }
    }
}

@Composable
internal fun MiniPlayer(current: PodcastUi, state: RadioUiState, onOptions: () -> Unit, onToggle: () -> Unit) {
    Surface(color = PanelHigh, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 15.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EpisodeCover(current.id, Modifier.size(43.dp))
            Column(Modifier.weight(1f).clickable(onClick = onOptions).padding(vertical = 7.dp)) {
                Text(
                    current.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(if (state.isPlaying) stringResource(R.string.ui_episode_playing) else stringResource(R.string.ui_episode_paused), color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = onOptions) {
                Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.ui_section_listening))
            }
            PlayControl(state.isPlaying, if (state.isPlaying) stringResource(R.string.ui_action_pause) else stringResource(R.string.ui_action_resume), onToggle, 48.dp)
        }
    }
}

@Composable
internal fun PlaybackTimeline(state: RadioUiState, modifier: Modifier = Modifier) {
    if (state.durationMs <= 0) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LinearProgressIndicator(
            progress = { (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = Gold,
            trackColor = Line,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clockText(state.positionMs), style = MaterialTheme.typography.bodySmall, color = Muted)
            Text(clockText(state.durationMs), style = MaterialTheme.typography.bodySmall, color = Muted)
        }
    }
}

@Composable
internal fun episodeStatus(episode: PodcastUi, generatingOnPhone: Boolean = false): String = when {
    episode.allSegmentsReady && episode.durationMs > 0 -> clockText(episode.durationMs)
    episode.allSegmentsReady -> stringResource(R.string.ui_episode_ready)
    generatingOnPhone || episode.generationInProgress ->
        stringResource(R.string.ui_episode_generating_progress, episode.ready, episode.total)
    episode.failed > 0 -> pluralStringResource(R.plurals.ui_episode_retry_segments, episode.failed, episode.failed)
    episode.ready > 0 -> stringResource(R.string.ui_episode_segments_ready, episode.ready, episode.total)
    episode.estimatedDurationMs > 0 -> stringResource(R.string.ui_episode_estimated_pending, clockText(episode.estimatedDurationMs))
    episode.total > 0 -> pluralStringResource(R.plurals.ui_episode_pending_segments, episode.total, episode.total)
    else -> stringResource(R.string.ui_episode_waiting_content)
}

@Composable
internal fun clockText(durationMs: Long): String {
    val seconds = durationMs.coerceAtLeast(0) / 1000
    val hours = seconds / 3600
    val locale = appLocale()
    return if (hours > 0) String.format(locale, "%d:%02d:%02d", hours, seconds / 60 % 60, seconds % 60)
    else String.format(locale, "%d:%02d", seconds / 60, seconds % 60)
}

@Composable
internal fun appLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.ITALIAN
