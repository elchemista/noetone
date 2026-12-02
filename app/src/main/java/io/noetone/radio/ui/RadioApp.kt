package io.noetone.radio.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.noetone.radio.R
import io.noetone.radio.speech.SpeechLanguage

private enum class LibraryTab(@StringRes val label: Int) {
    Radio(R.string.ui_brand_radio),
    Podcast(R.string.ui_brand_podcast),
}

private enum class Section(@StringRes val title: Int) {
    Import(R.string.ui_action_import_content),
    Queue(R.string.ui_section_queue),
    Model(R.string.ui_section_audio),
    OpenRouter(R.string.ui_brand_openrouter),
    Studio(R.string.ui_section_studio),
    Listening(R.string.ui_section_listening),
    Language(R.string.ui_section_language),
}

@Composable
fun RadioApp(
    state: RadioUiState,
    onAction: (RadioAction) -> Unit,
    showIntroduction: Boolean,
    onIntroductionDismiss: () -> Unit,
    openRouterSettings: @Composable () -> Unit,
) {
    RadioTheme {
        var introductionOpen by rememberSaveable { mutableStateOf(showIntroduction) }
        var tab by rememberSaveable { mutableStateOf(LibraryTab.Radio) }
        var section by rememberSaveable { mutableStateOf<Section?>(null) }
        var episodeId by rememberSaveable { mutableStateOf<String?>(null) }
        var lastSelectedId by rememberSaveable { mutableStateOf<String?>(null) }
        var lastImportSequence by rememberSaveable { mutableStateOf(state.importSequence) }
        var search by rememberSaveable { mutableStateOf("") }
        var draftTitle by remember { mutableStateOf("") }
        var draftText by remember { mutableStateOf("") }
        var draftSpeechLanguage by rememberSaveable { mutableStateOf<SpeechLanguage?>(null) }
        var radioEligible by rememberSaveable { mutableStateOf(false) }
        var cloudEpisode by remember { mutableStateOf<String?>(null) }
        val snackbar = remember { SnackbarHostState() }
        val keyboard = LocalSoftwareKeyboardController.current
        val episode = state.episodes.firstOrNull { it.id == episodeId }
        val current = state.episodes.firstOrNull { it.id == state.playingEpisodeId }
        val viewingEpisode = tab == LibraryTab.Podcast && episode != null
        val speechLanguage = draftSpeechLanguage ?: state.speechLanguage

        if (introductionOpen) {
            OnboardingScreen(
                appLanguage = state.appLanguage,
                onChangeLanguage = { onAction(RadioAction.SetAppLanguage(it)) },
                onDismiss = {
                    onIntroductionDismiss()
                    introductionOpen = false
                },
            )
            return@RadioTheme
        }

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
                    draftSpeechLanguage = null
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

        fun openPodcastLibrary() {
            keyboard?.hide()
            search = ""
            episodeId = null
            tab = LibraryTab.Podcast
            section = null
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
                title = { Text(stringResource(R.string.ui_dialog_revision)) },
                text = { Text(conflict) },
                confirmButton = {
                    TextButton(onClick = { onAction(RadioAction.ConfirmRevision) }) {
                        Text(stringResource(R.string.ui_action_import_revision))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { onAction(RadioAction.CancelRevision) }) {
                        Text(stringResource(R.string.ui_action_keep_revision))
                    }
                },
            )
        }
        val cloudModel = state.openRouterModel
        val cloudRecipe = state.openRouterRecipeKey
        val cloudTarget = cloudEpisode
        if (cloudTarget != null && cloudModel != null && cloudRecipe != null) {
            AlertDialog(
                onDismissRequest = { cloudEpisode = null },
                title = { Text(stringResource(R.string.ui_dialog_cloud_title)) },
                text = {
                    Text(listOfNotNull(
                        stringResource(R.string.ui_dialog_cloud_message, cloudModel),
                        state.openRouterPrice,
                        stringResource(R.string.ui_dialog_cloud_cost),
                    ).joinToString("\n\n"))
                },
                confirmButton = {
                    TextButton(onClick = {
                        cloudEpisode = null
                        onAction(RadioAction.GenerateCloud(cloudTarget, cloudRecipe))
                    }) { Text(stringResource(R.string.ui_action_generate_openrouter)) }
                },
                dismissButton = { TextButton(onClick = { cloudEpisode = null }) { Text(stringResource(R.string.ui_action_cancel)) } },
            )
        }

        Scaffold(
            containerColor = Ink,
            topBar = {
                val currentSection = section
                when {
                    currentSection != null -> AppHeader(stringResource(currentSection.title), onBack = { section = null })
                    viewingEpisode -> AppHeader(stringResource(R.string.ui_section_episode), onBack = { episodeId = null })
                    else -> AppHeader(
                        onImport = { section = Section.Import },
                        onStudio = { section = Section.Studio },
                        onQueue = { section = Section.Queue },
                        onModel = { section = Section.Model },
                        onOpenRouter = { section = Section.OpenRouter },
                        onLanguage = { section = Section.Language },
                        onIntroduction = { introductionOpen = true },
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
                            speechLanguage = speechLanguage,
                            onTitle = { draftTitle = it },
                            onText = { draftText = it },
                            onRadioEligible = { radioEligible = it },
                            onSpeechLanguage = { draftSpeechLanguage = it },
                            onPickFile = { onAction(RadioAction.PickContent(speechLanguage)) },
                            onLoadExample = { onAction(RadioAction.ImportExample(speechLanguage)) },
                            onCopyPrompt = { onAction(RadioAction.CopyEditorialPrompt(speechLanguage)) },
                            onImport = {
                                onAction(
                                    RadioAction.ImportText(
                                        draftTitle.trim(),
                                        draftText,
                                        radioEligible,
                                        speechLanguage,
                                    )
                                )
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
                            onPrepare = { onAction(RadioAction.PrepareModel) },
                            onPick = { onAction(RadioAction.PickModel) },
                            onOpenRouter = { section = Section.OpenRouter },
                            onLanguage = { section = Section.Language },
                        )
                        Section.OpenRouter -> openRouterSettings()
                        Section.Studio -> StudioPage(
                            state = state.studio,
                            episodes = state.episodes,
                            onStart = { onAction(RadioAction.StartStudio) },
                            onStop = { onAction(RadioAction.StopStudio) },
                            onOpenEpisode = ::openEpisode,
                            onOpenPodcast = ::openPodcastLibrary,
                        )
                        Section.Listening -> ListeningPage(state, onAction)
                        Section.Language -> LanguagePage(state, onAction)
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
                                onLibrary = ::openPodcastLibrary,
                                onListening = { section = Section.Listening },
                                onSkip = { onAction(RadioAction.SkipRadio) },
                            )
                            LibraryTab.Podcast -> if (episode != null) {
                                EpisodePage(
                                    episode = episode,
                                    state = state,
                                    onPlay = { segment ->
                                        val switchingItem = segment != null &&
                                            (state.playbackEnded || segment != state.playingSegmentId)
                                        onAction(
                                            if (episode.id == state.playingEpisodeId &&
                                                !state.isRadioPlayback && !switchingItem
                                            ) RadioAction.TogglePlayback
                                            else RadioAction.Play(episode.id, segment),
                                        )
                                    },
                                    onGenerate = { generate(episode, retry = episode.failed > 0) },
                                    onGenerateCloud = {
                                        if (state.openRouterModel == null) section = Section.OpenRouter
                                        else cloudEpisode = episode.id
                                    },
                                    onDeleteChapter = { onAction(RadioAction.DeleteChapter(episode.id, it)) },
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
    onStudio: (() -> Unit)? = null,
    onQueue: (() -> Unit)? = null,
    onModel: (() -> Unit)? = null,
    onOpenRouter: (() -> Unit)? = null,
    onLanguage: (() -> Unit)? = null,
    onIntroduction: (() -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var addOpen by remember { mutableStateOf(false) }
    Surface(color = Ink, modifier = Modifier.statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.ui_action_back))
                }
            } else {
                Box(Modifier.size(38.dp).background(PanelHigh, CircleShape), contentAlignment = Alignment.Center) {
                    SignalIcon(Gold, Modifier.size(21.dp))
                }
            }
            Text(
                title ?: stringResource(R.string.ui_brand_app),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onImport != null && onStudio != null) {
                Box {
                    IconButton(onClick = { addOpen = true }) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.ui_action_add_content), tint = Gold)
                    }
                    DropdownMenu(expanded = addOpen, onDismissRequest = { addOpen = false }) {
                        DropdownMenuItem(text = { Text(stringResource(Section.Import.title)) }, onClick = {
                            addOpen = false
                            onImport()
                        })
                        DropdownMenuItem(text = { Text(stringResource(Section.Studio.title)) }, onClick = {
                            addOpen = false
                            onStudio()
                        })
                    }
                }
            }
            if (onQueue != null && onModel != null) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.ui_action_menu))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text(stringResource(Section.Queue.title)) }, onClick = {
                            menuOpen = false
                            onQueue()
                        })
                        DropdownMenuItem(text = { Text(stringResource(Section.Model.title)) }, onClick = {
                            menuOpen = false
                            onModel()
                        })
                        if (onOpenRouter != null) {
                            DropdownMenuItem(text = { Text(stringResource(Section.OpenRouter.title)) }, onClick = {
                                menuOpen = false
                                onOpenRouter()
                            })
                        }
                        if (onLanguage != null) {
                            DropdownMenuItem(text = { Text(stringResource(Section.Language.title)) }, onClick = {
                                menuOpen = false
                                onLanguage()
                            })
                        }
                        if (onIntroduction != null) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.intro_menu_entry)) }, onClick = {
                                menuOpen = false
                                onIntroduction()
                            })
                        }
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
                label = { Text(stringResource(destination.label)) },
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
