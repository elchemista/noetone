package io.noetone.radio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale

@Composable
internal fun ImportPage(
    title: String,
    text: String,
    radioEligible: Boolean,
    onTitle: (String) -> Unit,
    onText: (String) -> Unit,
    onRadioEligible: (Boolean) -> Unit,
    onPickFile: () -> Unit,
    onCopyPrompt: () -> Unit,
    onImport: () -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = pagePadding,
    ) {
        item {
            Text("Incolla un copione", style = MaterialTheme.typography.headlineLarge)
        }
        item {
            OutlinedButton(onClick = onPickFile, modifier = Modifier.fillMaxWidth()) { Text("Scegli un file") }
        }
        item {
            OutlinedTextField(
                title,
                onTitle,
                label = { Text("Titolo") },
                singleLine = true,
                shape = RoundedCornerShape(15.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                text,
                onText,
                label = { Text("Testo del podcast") },
                minLines = 6,
                maxLines = 9,
                shape = RoundedCornerShape(15.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Usa anche in Radio", style = MaterialTheme.typography.titleMedium)
                    Text("Sceglilo se il testo si capisce da solo.", color = Muted)
                }
                Switch(
                    checked = radioEligible,
                    onCheckedChange = onRadioEligible,
                    modifier = Modifier.semantics { contentDescription = "Usa anche in Radio" },
                )
            }
        }
        item {
            Button(onClick = onImport, enabled = text.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text("Aggiungi alla libreria")
            }
        }
        item {
            TextButton(onClick = onCopyPrompt) { Text("Copia prompt e schema") }
        }
    }
}

@Composable
internal fun ModelPage(state: RadioUiState, onDownload: () -> Unit, onPick: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Text("Voci sul telefono", style = MaterialTheme.typography.headlineLarge) }
        item {
            Surface(color = Panel, shape = cardShape, border = BorderStroke(1.dp, Line)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Kokoro-82M", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        when {
                            state.modelInstalling -> "Installazione in corso"
                            state.modelInstalled -> "Installato · Generazione offline"
                            else -> "Scarica o importa il modello per generare sul telefono."
                        },
                        color = if (state.modelInstalled && !state.modelInstalling) Gold else Muted,
                    )
                    if (state.modelInstalling) {
                        val progress = state.modelProgress
                        if (progress == null) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    state.modelMessage?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = Muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!state.modelInstalled && !state.modelInstalling) {
                        Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
                            Text(listOfNotNull("Scarica Kokoro", state.modelDownloadSize).joinToString(" · "))
                        }
                        OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                            Text("Importa file .litertlm")
                        }
                        state.modelFilename?.let {
                            Text(it, color = Muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        item {
            Text("Voci italiane", style = MaterialTheme.typography.titleMedium)
            Text("Sara · Narrazione", modifier = Modifier.padding(top = 8.dp))
            Text("Nicola · Raccordi radiofonici", modifier = Modifier.padding(top = 5.dp))
        }
    }
}

@Composable
internal fun QueuePage(
    state: RadioUiState,
    onOpen: (String) -> Unit,
    onGenerate: (PodcastUi) -> Unit,
    onPause: () -> Unit,
) {
    val episodes = state.episodes.filter { it.total > it.ready }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                when {
                    state.isGenerating -> "In lavorazione"
                    episodes.isEmpty() -> "Coda vuota"
                    !state.modelInstalled -> "In attesa del modello"
                    else -> "Pronti a generare"
                },
                style = MaterialTheme.typography.headlineLarge,
            )
        }
        if (state.isGenerating) {
            item {
                OutlinedButton(onClick = onPause, modifier = Modifier.fillMaxWidth()) {
                    Text("Metti in pausa la generazione")
                }
            }
        }
        items(episodes, key = { it.id }) { episode ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LibraryRow(episode, onClick = { onOpen(episode.id) })
                if (!state.isGenerating) {
                    Button(onClick = { onGenerate(episode) }) {
                        Text(
                            when {
                                !state.modelInstalled -> "Prepara Kokoro"
                                episode.failed > 0 -> "Riprova"
                                episode.ready > 0 -> "Riprendi la generazione"
                                else -> "Genera audio"
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningPage(state: RadioUiState, onAction: (RadioAction) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Modalità notte", style = MaterialTheme.typography.headlineMedium)
                    Text("Ascolto più lento e a volume ridotto.", color = Muted)
                }
                Switch(
                    checked = state.nightMode,
                    onCheckedChange = { onAction(RadioAction.SetNight(it)) },
                    modifier = Modifier.semantics { contentDescription = "Modalità notte" },
                )
            }
        }
        item {
            Text("Velocità", style = MaterialTheme.typography.headlineMedium)
            val number = NumberFormat.getNumberInstance(Locale.ITALY)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(.8f, .9f, 1f, 1.15f, 1.3f, 1.5f).forEach { speed ->
                    FilterChip(
                        selected = state.playbackSpeed == speed,
                        onClick = { onAction(RadioAction.SetSpeed(speed)) },
                        label = { Text("${number.format(speed)}×") },
                    )
                }
            }
        }
        item {
            Text("Timer di spegnimento", style = MaterialTheme.typography.headlineMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null, 15, 30, 60, 120).forEach { minutes ->
                    FilterChip(
                        selected = state.timerMinutes == minutes,
                        onClick = { onAction(RadioAction.SetTimer(minutes)) },
                        label = { Text(if (minutes == null) "Disattivato" else "$minutes min") },
                    )
                }
            }
        }
    }
}
