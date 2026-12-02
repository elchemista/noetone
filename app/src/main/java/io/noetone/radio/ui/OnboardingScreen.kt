package io.noetone.radio.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.noetone.radio.R

private data class GuidePoint(@StringRes val title: Int, @StringRes val description: Int)

private data class GuideStep(@StringRes val title: Int, val points: List<GuidePoint>)

private val guideSteps = listOf(
    GuideStep(
        R.string.intro_listen_title,
        listOf(
            GuidePoint(R.string.ui_brand_radio, R.string.intro_radio_body),
            GuidePoint(R.string.ui_brand_podcast, R.string.intro_podcast_body),
        ),
    ),
    GuideStep(
        R.string.intro_import_title,
        listOf(
            GuidePoint(R.string.ui_action_import_content, R.string.intro_import_body),
            GuidePoint(R.string.ui_import_load_example, R.string.intro_sample_body),
        ),
    ),
    GuideStep(
        R.string.intro_kokoro_title,
        listOf(
            GuidePoint(R.string.ui_brand_kokoro, R.string.intro_kokoro_body),
            GuidePoint(R.string.ui_action_generate_audio, R.string.intro_speech_body),
        ),
    ),
    GuideStep(
        R.string.intro_openrouter_title,
        listOf(
            GuidePoint(R.string.ui_action_configure_openrouter, R.string.intro_openrouter_body),
            GuidePoint(R.string.ui_action_generate_openrouter, R.string.intro_openrouter_generate_body),
        ),
    ),
    GuideStep(
        R.string.intro_studio_title,
        listOf(
            GuidePoint(R.string.intro_network_title, R.string.intro_network_body),
            GuidePoint(R.string.ui_studio_start_server, R.string.intro_server_body),
            GuidePoint(R.string.intro_browser_title, R.string.intro_browser_body),
        ),
    ),
)

@Composable
internal fun OnboardingScreen(
    appLanguage: String,
    onChangeLanguage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    val step = guideSteps[stepIndex]
    val lastStep = stepIndex == guideSteps.lastIndex
    val guideTitle = stringResource(R.string.intro_menu_entry)

    BackHandler {
        if (stepIndex > 0) stepIndex-- else onDismiss()
    }

    Surface(
        color = Ink,
        modifier = Modifier.fillMaxSize().semantics { paneTitle = guideTitle },
    ) {
        Box(
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 580.dp).fillMaxSize().padding(horizontal = 24.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SignalIcon(Gold, Modifier.size(24.dp))
                    Text(
                        stringResource(R.string.ui_brand_app),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.intro_skip)) }
                }

                key(stepIndex) {
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth()
                            .verticalScroll(rememberScrollState()).padding(top = 16.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        GuideLanguagePicker(appLanguage, onChangeLanguage)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(R.string.intro_step_progress, stepIndex + 1, guideSteps.size),
                                color = Gold,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                            LinearProgressIndicator(
                                progress = { (stepIndex + 1f) / guideSteps.size },
                                modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
                            )
                        }
                        Text(
                            stringResource(step.title),
                            style = MaterialTheme.typography.headlineLarge,
                            modifier = Modifier.semantics { heading() },
                        )
                        Surface(
                            color = Panel,
                            shape = cardShape,
                            border = BorderStroke(1.dp, Line),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                step.points.forEachIndexed { index, point ->
                                    if (index > 0) HorizontalDivider(color = Line)
                                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(
                                            stringResource(point.title),
                                            style = MaterialTheme.typography.titleMedium,
                                            modifier = Modifier.semantics { heading() },
                                        )
                                        Text(stringResource(point.description), color = Muted)
                                    }
                                }
                            }
                        }
                        if (lastStep) Text(stringResource(R.string.intro_reopen_body), color = Muted)
                    }
                }

                HorizontalDivider(color = Line)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (stepIndex > 0) {
                        OutlinedButton(onClick = { stepIndex-- }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.ui_action_back))
                        }
                    }
                    Button(
                        onClick = { if (lastStep) onDismiss() else stepIndex++ },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(if (lastStep) R.string.intro_start else R.string.intro_next))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuideLanguagePicker(appLanguage: String, onChangeLanguage: (String) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        for ((language, label) in listOf("it" to R.string.ui_language_italian, "en" to R.string.ui_language_english)) {
            val selected = appLanguage == language
            FilterChip(
                selected = selected,
                onClick = { if (!selected) onChangeLanguage(language) },
                label = { Text(stringResource(label)) },
            )
        }
    }
}
