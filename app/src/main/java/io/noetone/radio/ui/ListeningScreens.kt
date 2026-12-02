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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    val next = current ?: state.episodes.firstOrNull { it.radioReady }
    val playing = current != null && state.isPlaying
    val segment = current?.segments?.firstOrNull { it.id == state.playingSegmentId }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Radio", style = MaterialTheme.typography.displaySmall)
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
                                    playing -> "IN RIPRODUZIONE"
                                    current != null -> "IN PAUSA"
                                    else -> "PRONTA ALL’ASCOLTO"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (playing) Gold else Muted,
                            )
                        }
                    }
                    StationDial(
                        playing = playing,
                        canPlay = next != null,
                        onPlay = onPlay,
                        modifier = Modifier.widthIn(max = 245.dp).fillMaxWidth(.83f).aspectRatio(1f),
                    )
                    Text(
                        state.playingLabel?.takeIf { current != null } ?: segment?.chapter ?: next?.title
                            ?: "Nessun capitolo pronto",
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(7.dp))
                    Text(
                        when {
                            current != null -> state.playingVoice ?: "Narratrice · Sara"
                            next?.narratorName != null -> next.narratorName
                            state.episodes.isEmpty() -> "Importa un testo e genera l’audio."
                            else -> "Genera un capitolo abilitato alla Radio dalla libreria."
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
                    Text("Prossimo capitolo")
                }
            }
        }
        if (next != null) {
            item {
                TextButton(onClick = onListening) {
                    Text(if (state.nightMode) "Opzioni di ascolto · Notte attiva" else "Opzioni di ascolto")
                }
            }
        }
        if (next == null) {
            item {
                Button(
                    onClick = if (state.episodes.isEmpty()) onImport else onLibrary,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (state.episodes.isEmpty()) "Importa contenuto" else "Apri Podcast") }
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
    val current = state.episodes.firstOrNull { it.id == state.playingEpisodeId && !state.isRadioPlayback }
    val episodes = state.episodes.filter {
        it.title.contains(query.trim(), ignoreCase = true) ||
            it.description.contains(query.trim(), ignoreCase = true) ||
            it.segments.any { segment -> segment.chapter?.contains(query.trim(), ignoreCase = true) == true }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("Podcast", style = MaterialTheme.typography.displaySmall) }
        if (state.episodes.isEmpty()) {
            item {
                EmptyLibrary(onImport)
            }
        } else {
            if (current != null && query.isBlank()) {
                item {
                    Text("Continua ad ascoltare", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(9.dp))
                    LibraryRow(
                        current,
                        onClick = { onOpen(current.id) },
                        continueListening = true,
                        remainingMs = (state.durationMs - state.positionMs).takeIf { current.allSegmentsReady && it > 0 },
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
                    label = { Text("Cerca nella libreria") },
                    singleLine = true,
                )
            }
            item {
                Text(
                    if (query.isBlank()) "La tua libreria" else "Risultati",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 3.dp),
                )
            }
            if (episodes.isEmpty()) {
                item { Text("Nessun episodio trovato.", color = Muted) }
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
            Text("Il tuo primo episodio", style = MaterialTheme.typography.headlineMedium)
            Text("Incolla un copione o scegli un file per aggiungerlo alla libreria.", color = Muted)
            Button(onClick = onImport) { Text("Importa contenuto") }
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
                    remainingMs?.let { "${clockText(it)} rimanenti" } ?: episodeStatus(episode),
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
    onPauseGeneration: () -> Unit,
    onListening: () -> Unit,
) {
    val current = episode.id == state.playingEpisodeId && !state.isRadioPlayback
    val incomplete = episode.ready < episode.total
    val playing = current && state.isPlaying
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
            Text(listOfNotNull(episode.narratorName, episodeStatus(episode)).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium, color = Muted)
            if (episode.description.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(episode.description, color = Muted)
            }
        }
        if (episode.canPlay || current) {
            item {
                Button(onClick = { onPlay(null) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (playing) "Metti in pausa" else if (current) "Riprendi l’ascolto" else "Ascolta")
                }
                if (current) PlaybackTimeline(state, Modifier.padding(top = 11.dp))
                TextButton(onClick = onListening) {
                    Text(if (state.nightMode) "Opzioni di ascolto · Notte attiva" else "Opzioni di ascolto")
                }
            }
        }
        if (incomplete) {
            item {
                val label = when {
                    !state.modelInstalled -> "Prepara Kokoro"
                    episode.failed > 0 -> "Riprova"
                    episode.ready > 0 -> "Genera i segmenti rimanenti"
                    else -> "Genera audio"
                }
                if (state.generatingEpisodeId == episode.id) {
                    OutlinedButton(onClick = onPauseGeneration, modifier = Modifier.fillMaxWidth()) {
                        Text("Metti in pausa la generazione")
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
                if (state.isGenerating) {
                    Text(
                        if (state.generatingEpisodeId == episode.id) {
                            "Generazione in corso · ${episode.ready} di ${episode.total} segmenti pronti"
                        } else {
                            "È già in corso la generazione di un episodio."
                        },
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
        if (episode.segments.isNotEmpty()) {
            item { Text("Segmenti", style = MaterialTheme.typography.titleMedium) }
        }
        itemsIndexed(episode.segments, key = { _, segment -> segment.id }) { index, segment ->
            val newChapter = segment.chapter?.takeIf { it != episode.segments.getOrNull(index - 1)?.chapter }
            if (newChapter != null) {
                Text(newChapter, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 6.dp))
            }
            val active = current && segment.id == state.playingSegmentId
            SegmentRow(segment, active = active, onPlay = { onPlay(segment.id) })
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
                        active -> "Selezionato"
                        segment.durationMs > 0 -> clockText(segment.durationMs)
                        segment.ready -> "Pronto"
                        else -> "Audio da generare"
                    },
                    color = Muted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (active) {
                Icon(Icons.Default.Check, contentDescription = null, tint = Gold, modifier = Modifier.padding(12.dp))
            } else if (segment.ready) {
                IconButton(onClick = onPlay) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Ascolta ${segment.title}", tint = Gold)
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
                Text(if (state.isPlaying) "In riproduzione" else "In pausa", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = onOptions) {
                Icon(Icons.Default.Settings, contentDescription = "Opzioni di ascolto")
            }
            PlayControl(state.isPlaying, if (state.isPlaying) "Metti in pausa" else "Riprendi l’ascolto", onToggle, 48.dp)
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

internal fun episodeStatus(episode: PodcastUi): String = when {
    episode.allSegmentsReady && episode.durationMs > 0 -> clockText(episode.durationMs)
    episode.allSegmentsReady -> "Pronto"
    episode.failed > 0 -> "${episode.failed} segmenti da riprovare"
    episode.ready > 0 -> "${episode.ready} di ${episode.total} segmenti pronti"
    episode.estimatedDurationMs > 0 -> "Circa ${clockText(episode.estimatedDurationMs)} · Da generare"
    episode.total > 0 -> "${episode.total} segmenti · Da generare"
    else -> "In attesa di contenuti"
}

internal fun clockText(durationMs: Long): String {
    val seconds = durationMs.coerceAtLeast(0) / 1000
    val hours = seconds / 3600
    return if (hours > 0) String.format(Locale.ITALY, "%d:%02d:%02d", hours, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ITALY, "%d:%02d", seconds / 60, seconds % 60)
}
