package io.noetone.radio.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private enum class LibraryTab(val label: String) {
    Radio("Radio"),
    Podcast("Podcast"),
}

private enum class Section(val title: String) {
    Import("Importa contenuto"),
    Queue("Coda di generazione"),
    Model("Impostazioni audio"),
    Listening("Opzioni di ascolto"),
}

@Composable
fun RadioApp(state: RadioUiState, onAction: (RadioAction) -> Unit) {
    RadioTheme {
        var tab by rememberSaveable { mutableStateOf(LibraryTab.Radio) }
        var section by rememberSaveable { mutableStateOf<Section?>(null) }
        var episodeId by rememberSaveable { mutableStateOf<String?>(null) }
        var lastSelectedId by rememberSaveable { mutableStateOf<String?>(null) }
        var lastImportSequence by rememberSaveable { mutableStateOf(state.importSequence) }
        var search by rememberSaveable { mutableStateOf("") }
        var draftTitle by remember { mutableStateOf("") }
        var draftText by remember { mutableStateOf("") }
        var radioEligible by rememberSaveable { mutableStateOf(false) }
        val snackbar = remember { SnackbarHostState() }
        val keyboard = LocalSoftwareKeyboardController.current
        val episode = state.episodes.firstOrNull { it.id == episodeId }
        val current = state.episodes.firstOrNull { it.id == state.playingEpisodeId }
        val viewingEpisode = tab == LibraryTab.Podcast && episode != null

        LaunchedEffect(state.selectedEpisodeId, state.importSequence) {
            val selected = state.selectedEpisodeId
            val imported = state.importSequence != lastImportSequence
            lastImportSequence = state.importSequence
            if (selected != null && (imported || selected != lastSelectedId)) {
                lastSelectedId = selected
                episodeId = selected
                if (section == Section.Import) {
                    keyboard?.hide()
                    draftTitle = ""
                    draftText = ""
                    radioEligible = false
                    section = null
                }
                tab = LibraryTab.Podcast
            }
        }
        LaunchedEffect(state.message) {
            state.message?.let {
                snackbar.showSnackbar(it, withDismissAction = true)
                onAction(RadioAction.DismissMessage)
            }
        }

        fun openEpisode(id: String) {
            episodeId = id
            lastSelectedId = id
            tab = LibraryTab.Podcast
            section = null
            onAction(RadioAction.SelectEpisode(id))
        }

        fun generate(item: PodcastUi, retry: Boolean = false) {
            if (state.modelInstalled) {
                onAction(if (retry) RadioAction.Retry(item.id) else RadioAction.Generate(item.id))
            } else {
                section = Section.Model
            }
        }

        BackHandler(enabled = section != null || viewingEpisode) {
            if (section != null) section = null else episodeId = null
        }
        state.revisionMessage?.let { conflict ->
            AlertDialog(
                onDismissRequest = { onAction(RadioAction.CancelRevision) },
                title = { Text("Revisione del contenuto") },
                text = { Text(conflict) },
                confirmButton = {
                    TextButton(onClick = { onAction(RadioAction.ConfirmRevision) }) {
                        Text("Importa revisione")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { onAction(RadioAction.CancelRevision) }) {
                        Text("Mantieni versione")
                    }
                },
            )
        }

        Scaffold(
            containerColor = Ink,
            topBar = {
                when {
                    section != null -> AppHeader(section?.title, onBack = { section = null })
                    viewingEpisode -> AppHeader("Episodio", onBack = { episodeId = null })
                    else -> AppHeader(
                        onImport = { section = Section.Import },
                        onQueue = { section = Section.Queue },
                        onModel = { section = Section.Model },
                    )
                }
            },
            bottomBar = {
                if (section == null) {
                    Column {
                        if (current != null && (tab != LibraryTab.Radio || !state.isRadioPlayback) &&
                            (!viewingEpisode || episodeId != current.id)
                        ) {
                            MiniPlayer(current, state, { section = Section.Listening }) {
                                onAction(RadioAction.TogglePlayback)
                            }
                        }
                        MainNavigation(tab) { destination ->
                            if (destination == tab && destination == LibraryTab.Podcast) episodeId = null
                            tab = destination
                        }
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Box(
                Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                    when (section) {
                        Section.Import -> ImportPage(
                            title = draftTitle,
                            text = draftText,
                            radioEligible = radioEligible,
                            onTitle = { draftTitle = it },
                            onText = { draftText = it },
                            onRadioEligible = { radioEligible = it },
                            onPickFile = { onAction(RadioAction.PickContent) },
                            onCopyPrompt = { onAction(RadioAction.CopyEditorialPrompt) },
                            onImport = {
                                onAction(RadioAction.ImportText(draftTitle.trim(), draftText, radioEligible))
                            },
                        )
                        Section.Queue -> QueuePage(
                            state,
                            onOpen = ::openEpisode,
                            onGenerate = { generate(it, retry = it.failed > 0) },
                            onPause = { onAction(RadioAction.PauseGeneration) },
                        )
                        Section.Model -> ModelPage(
                            state,
                            onDownload = { onAction(RadioAction.DownloadModel) },
                            onPick = { onAction(RadioAction.PickModel) },
                        )
                        Section.Listening -> ListeningPage(state, onAction)
                        null -> when (tab) {
                            LibraryTab.Radio -> RadioPage(
                                state = state,
                                current = current?.takeIf { state.isRadioPlayback },
                                onPlay = {
                                    onAction(
                                        if (state.isRadioPlayback && current != null) RadioAction.TogglePlayback
                                        else RadioAction.PlayRadio,
                                    )
                                },
                                onImport = { section = Section.Import },
                                onLibrary = { tab = LibraryTab.Podcast },
                                onListening = { section = Section.Listening },
                                onSkip = { onAction(RadioAction.SkipRadio) },
                            )
                            LibraryTab.Podcast -> if (episode != null) {
                                EpisodePage(
                                    episode = episode,
                                    state = state,
                                    onPlay = { segment ->
                                        val switchingItem = segment != null && segment != state.playingSegmentId
                                        onAction(
                                            if (episode.id == state.playingEpisodeId &&
                                                !state.isRadioPlayback && !switchingItem
                                            ) RadioAction.TogglePlayback
                                            else RadioAction.Play(episode.id, segment),
                                        )
                                    },
                                    onGenerate = { generate(episode, retry = episode.failed > 0) },
                                    onPauseGeneration = { onAction(RadioAction.PauseGeneration) },
                                    onListening = { section = Section.Listening },
                                )
                            } else {
                                PodcastPage(
                                    state = state,
                                    query = search,
                                    onQuery = { search = it },
                                    onOpen = ::openEpisode,
                                    onImport = { section = Section.Import },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppHeader(
    title: String? = null,
    onBack: (() -> Unit)? = null,
    onImport: (() -> Unit)? = null,
    onQueue: (() -> Unit)? = null,
    onModel: (() -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Surface(color = Ink, modifier = Modifier.statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                }
            } else {
                Box(Modifier.size(38.dp).background(PanelHigh, CircleShape), contentAlignment = Alignment.Center) {
                    SignalIcon(Gold, Modifier.size(21.dp))
                }
            }
            Text(
                title ?: "Personal Radio",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onImport != null) {
                IconButton(onClick = onImport) {
                    Icon(Icons.Default.Add, contentDescription = "Importa contenuto", tint = Gold)
                }
            }
            if (onQueue != null && onModel != null) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text(Section.Queue.title) }, onClick = {
                            menuOpen = false
                            onQueue()
                        })
                        DropdownMenuItem(text = { Text(Section.Model.title) }, onClick = {
                            menuOpen = false
                            onModel()
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun MainNavigation(tab: LibraryTab, onSelect: (LibraryTab) -> Unit) {
    HorizontalDivider(color = Line)
    NavigationBar(containerColor = Ink) {
        LibraryTab.entries.forEach { destination ->
            NavigationBarItem(
                selected = tab == destination,
                onClick = { onSelect(destination) },
                icon = {
                    if (destination == LibraryTab.Radio) {
                        SignalIcon(if (tab == destination) Gold else Muted)
                    } else {
                        Icon(Icons.AutoMirrored.Filled.List, contentDescription = null)
                    }
                },
                label = { Text(destination.label) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Gold,
                    selectedTextColor = Gold,
                    indicatorColor = PanelHigh,
                    unselectedIconColor = Muted,
                    unselectedTextColor = Muted,
                ),
            )
        }
    }
}
