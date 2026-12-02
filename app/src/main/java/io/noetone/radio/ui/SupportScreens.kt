package io.noetone.radio.ui

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.noetone.radio.R
import io.noetone.radio.speech.SpeechLanguage
import io.noetone.radio.studio.StudioState
import java.text.NumberFormat

@Composable
internal fun ImportPage(
    title: String,
    text: String,
    radioEligible: Boolean,
    speechLanguage: SpeechLanguage,
    onTitle: (String) -> Unit,
    onText: (String) -> Unit,
    onRadioEligible: (Boolean) -> Unit,
    onSpeechLanguage: (SpeechLanguage) -> Unit,
    onPickFile: () -> Unit,
    onLoadExample: () -> Unit,
    onCopyPrompt: () -> Unit,
    onImport: () -> Unit,
) {
    val radioLabel = stringResource(R.string.ui_import_use_in_radio)
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = pagePadding,
    ) {
        item {
            Text(stringResource(R.string.ui_import_paste_script), style = MaterialTheme.typography.headlineLarge)
        }
        item {
            Text(stringResource(R.string.ui_language_script), style = MaterialTheme.typography.titleMedium)
            LanguageChips(speechLanguage, onSpeechLanguage)
        }
        item {
            OutlinedButton(onClick = onPickFile, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ui_import_select_file)) }
            TextButton(onClick = onLoadExample, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ui_import_load_example))
            }
        }
        item {
            OutlinedTextField(
                title,
                onTitle,
                label = { Text(stringResource(R.string.ui_import_title)) },
                singleLine = true,
                shape = RoundedCornerShape(15.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                text,
                onText,
                label = { Text(stringResource(R.string.ui_import_script)) },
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
                    Text(radioLabel, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.ui_import_use_in_radio_hint), color = Muted)
                }
                Switch(
                    checked = radioEligible,
                    onCheckedChange = onRadioEligible,
                    modifier = Modifier.semantics { contentDescription = radioLabel },
                )
            }
        }
        item {
            Button(onClick = onImport, enabled = text.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ui_import_add_to_library))
            }
        }
        item {
            TextButton(onClick = onCopyPrompt) { Text(stringResource(R.string.ui_import_copy_prompt)) }
        }
    }
}

@Composable
internal fun ModelPage(
    state: RadioUiState,
    onPrepare: () -> Unit,
    onPick: () -> Unit,
    onOpenRouter: () -> Unit,
    onLanguage: () -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Text(stringResource(R.string.ui_audio_voices_on_device), style = MaterialTheme.typography.headlineLarge) }
        item {
            Surface(color = Panel, shape = cardShape, border = BorderStroke(1.dp, Line)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.ui_brand_kokoro), style = MaterialTheme.typography.headlineMedium)
                    Text(
                        when {
                            state.modelInstalling && state.modelBundled -> stringResource(R.string.ui_audio_preparing_bundled_model)
                            state.modelInstalling -> stringResource(R.string.ui_audio_installing)
                            state.modelInstalled -> stringResource(R.string.ui_audio_installed)
                            state.modelBundled -> stringResource(R.string.ui_audio_bundled)
                            else -> stringResource(R.string.ui_audio_install_hint)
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
                        Button(onClick = onPrepare, modifier = Modifier.fillMaxWidth()) {
                            Text(if (state.modelBundled) stringResource(R.string.ui_audio_prepare_offline) else
                                listOfNotNull(stringResource(R.string.ui_audio_download_kokoro), state.modelDownloadSize).joinToString(" · "))
                        }
                        if (!state.modelBundled) {
                            OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.ui_audio_import_litertlm))
                            }
                            state.modelFilename?.let {
                                Text(it, color = Muted, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        items(SpeechLanguage.entries) { language ->
            val label = when (language) {
                SpeechLanguage.ITALIAN -> R.string.ui_audio_italian_voices
                SpeechLanguage.ENGLISH -> R.string.ui_audio_english_voices
            }
            Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.ui_audio_narrator_name, language.narratorName), modifier = Modifier.padding(top = 8.dp))
            Text(stringResource(R.string.ui_audio_host_name, language.hostName), modifier = Modifier.padding(top = 5.dp))
        }
        item {
            OutlinedButton(onClick = onLanguage, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ui_section_language))
            }
            OutlinedButton(onClick = onOpenRouter, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ui_action_configure_openrouter))
            }
        }
    }
}

@Composable
internal fun StudioPage(
    state: StudioState,
    episodes: List<PodcastUi>,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenEpisode: (String) -> Unit,
    onOpenPodcast: () -> Unit,
) {
    val context = LocalContext.current
    val clipLabel = stringResource(R.string.ui_studio_address)
    val address = state.address
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(stringResource(R.string.ui_brand_studio), style = MaterialTheme.typography.headlineLarge)
        }
        item {
            Text(stringResource(R.string.ui_studio_network_hint), color = Muted)
        }
        if (state.starting) {
            item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        } else if (address != null) {
            item {
                Surface(color = Panel, shape = cardShape, border = BorderStroke(1.dp, Line)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.ui_studio_open_address), color = Muted)
                        Text(address, style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = {
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText(clipLabel, address))
                        }) { Text(stringResource(R.string.ui_studio_copy_address)) }
                        Text(stringResource(R.string.ui_studio_pairing_code), color = Muted)
                        Text(state.code.orEmpty(), style = MaterialTheme.typography.headlineMedium)
                    }
                }
            }
            item {
                OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ui_studio_stop_server)) }
            }
        } else {
            item {
                Text(stringResource(R.string.ui_studio_trusted_network), color = Muted)
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text(stringResource(R.string.ui_studio_start_server))
                }
            }
        }
        state.message?.let { message -> item { Text(message, color = Muted) } }
        item {
            Text(
                stringResource(R.string.ui_studio_recent_episodes),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = onOpenPodcast) { Text(stringResource(R.string.ui_action_open_podcast)) }
        }
        if (episodes.isEmpty()) {
            item { Text(stringResource(R.string.ui_studio_episode_hint), color = Muted) }
        }
        items(episodes.take(3), key = PodcastUi::id) { episode ->
            LibraryRow(episode, onClick = { onOpenEpisode(episode.id) })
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
                    state.isGenerating || episodes.any { it.generationInProgress } -> stringResource(R.string.ui_queue_in_progress)
                    episodes.isEmpty() -> stringResource(R.string.ui_queue_empty)
                    !state.modelInstalled -> stringResource(R.string.ui_queue_waiting_model)
                    else -> stringResource(R.string.ui_queue_ready)
                },
                style = MaterialTheme.typography.headlineLarge,
            )
        }
        if (state.isGenerating) {
            item {
                state.generationProgressMessage?.let { Text(it, color = Muted) }
                OutlinedButton(onClick = onPause, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.ui_action_pause_generation))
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
                                !state.modelInstalled -> stringResource(R.string.ui_action_prepare_kokoro)
                                episode.failed > 0 -> stringResource(R.string.ui_action_retry)
                                episode.ready > 0 -> stringResource(R.string.ui_action_resume_generation)
                                else -> stringResource(R.string.ui_action_generate_audio)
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
    val nightLabel = stringResource(R.string.ui_listening_night_mode)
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
                    Text(nightLabel, style = MaterialTheme.typography.headlineMedium)
                    Text(stringResource(R.string.ui_listening_night_hint), color = Muted)
                }
                Switch(
                    checked = state.nightMode,
                    onCheckedChange = { onAction(RadioAction.SetNight(it)) },
                    modifier = Modifier.semantics { contentDescription = nightLabel },
                )
            }
        }
        item {
            Text(stringResource(R.string.ui_listening_speed), style = MaterialTheme.typography.headlineMedium)
            val number = NumberFormat.getNumberInstance(appLocale())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(.8f, .9f, 1f, 1.15f, 1.3f, 1.5f).forEach { speed ->
                    FilterChip(
                        selected = state.playbackSpeed == speed,
                        onClick = { onAction(RadioAction.SetSpeed(speed)) },
                        label = { Text(stringResource(R.string.ui_listening_speed_value, number.format(speed))) },
                    )
                }
            }
        }
        item {
            Text(stringResource(R.string.ui_listening_sleep_timer), style = MaterialTheme.typography.headlineMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null, 15, 30, 60, 120).forEach { minutes ->
                    FilterChip(
                        selected = state.timerMinutes == minutes,
                        onClick = { onAction(RadioAction.SetTimer(minutes)) },
                        label = {
                            Text(if (minutes == null) stringResource(R.string.ui_listening_timer_off)
                            else stringResource(R.string.ui_listening_minutes_value, minutes))
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun LanguagePage(state: RadioUiState, onAction: (RadioAction) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        item {
            Text(stringResource(R.string.ui_language_interface), style = MaterialTheme.typography.headlineMedium)
            LanguageChips(
                selected = SpeechLanguage.fromTag(state.appLanguage) ?: SpeechLanguage.ITALIAN,
                onSelect = { onAction(RadioAction.SetAppLanguage(it.tag)) },
            )
        }
        item {
            Text(stringResource(R.string.ui_language_speech_default), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.ui_language_speech_default_hint), color = Muted)
            LanguageChips(state.speechLanguage) { onAction(RadioAction.SetSpeechLanguage(it)) }
        }
    }
}

@Composable
private fun LanguageChips(selected: SpeechLanguage, onSelect: (SpeechLanguage) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (language in SpeechLanguage.entries) {
            FilterChip(
                selected = selected == language,
                onClick = { if (selected != language) onSelect(language) },
                label = {
                    val name = when (language) {
                        SpeechLanguage.ITALIAN -> R.string.ui_language_italian
                        SpeechLanguage.ENGLISH -> R.string.ui_language_english
                    }
                    Text(stringResource(name))
                },
            )
        }
    }
}
