package io.noetone.radio.openrouter

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.noetone.radio.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun OpenRouterScreen(store: OpenRouterStore) {
    val context = LocalContext.current
    val settings by store.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var keyDraft by remember { mutableStateOf("") }
    var catalog by remember { mutableStateOf(emptyList<OpenRouterRoute>()) }
    var route by remember { mutableStateOf<OpenRouterRoute?>(null) }
    var narrator by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<OpenRouterPicker?>(null) }

    fun perform(task: suspend () -> String) {
        if (busy) return
        busy = true
        feedback = null
        scope.launch {
            try {
                feedback = task()
                isError = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                feedback = if (error is java.io.IOException || error is IllegalArgumentException) {
                    error.localizedMessage ?: context.getString(R.string.ui_openrouter_op_failed)
                } else {
                    context.getString(R.string.ui_openrouter_op_failed)
                }
                isError = true
            } finally {
                busy = false
            }
        }
    }

    val chosen = route
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(stringResource(R.string.ui_brand_openrouter), style = MaterialTheme.typography.headlineLarge)
            Text(
                stringResource(R.string.ui_openrouter_intro),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Text(stringResource(R.string.ui_openrouter_api_key), style = MaterialTheme.typography.titleLarge)
            if (settings.hasKey) {
                Text(
                    settings.remainingLimitUsd?.let {
                        stringResource(R.string.ui_openrouter_available_limit, it.toBigDecimalOrNull()?.usd() ?: it)
                    }
                        ?: if (settings.keyVerified) stringResource(R.string.ui_openrouter_key_verified_no_cap)
                        else stringResource(R.string.ui_openrouter_key_saved),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            OutlinedTextField(
                value = keyDraft,
                onValueChange = { keyDraft = it },
                label = { Text(if (settings.hasKey) stringResource(R.string.ui_openrouter_replace_key) else stringResource(R.string.ui_openrouter_key_field)) },
                enabled = !busy,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Button(
                onClick = {
                    perform {
                        store.verifyKey(keyDraft)
                        keyDraft = ""
                        if (store.state.value.remainingLimitUsd == null) {
                            context.getString(R.string.ui_openrouter_key_verified_detail_no_cap)
                        } else {
                            context.getString(R.string.ui_openrouter_key_verified_detail)
                        }
                    }
                },
                enabled = !busy && (keyDraft.isNotBlank() || settings.hasKey),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (keyDraft.isBlank() && settings.hasKey) stringResource(R.string.ui_openrouter_verify_key) else stringResource(R.string.ui_openrouter_verify_and_save)) }
            if (settings.hasKey) {
                TextButton(
                    onClick = {
                        perform {
                            store.removeKey()
                            keyDraft = ""
                            context.getString(R.string.ui_openrouter_key_removed)
                        }
                    },
                    enabled = !busy,
                ) { Text(stringResource(R.string.ui_openrouter_remove_key)) }
            }
        }
        item {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            feedback?.let {
                Text(it, color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        }
        item {
            Text(stringResource(R.string.ui_openrouter_model_voices), style = MaterialTheme.typography.titleLarge)
            if (settings.modelId != null) {
                Text(
                    listOfNotNull(settings.modelId, settings.provider).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.ui_openrouter_selected_voices, settings.narratorVoice.orEmpty(), settings.hostVoice.orEmpty()),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            OutlinedButton(
                onClick = {
                    perform {
                        catalog = store.catalog()
                        val configured = store.state.value
                        val saved = catalog.firstOrNull {
                            it.modelId == configured.modelId && it.provider == configured.provider &&
                                configured.narratorVoice in it.voices && configured.hostVoice in it.voices
                        }
                        route = saved
                        narrator = if (saved != null) configured.narratorVoice.orEmpty() else ""
                        host = if (saved != null) configured.hostVoice.orEmpty() else ""
                        context.getString(if (catalog.isNotEmpty()) R.string.ui_openrouter_catalog_refreshed
                        else R.string.ui_openrouter_catalog_no_models)
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.ui_openrouter_refresh_catalog)) }
        }
        if (catalog.isNotEmpty()) {
            item {
                OutlinedButton(
                    onClick = { picker = OpenRouterPicker.Model },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(chosen?.displayName ?: stringResource(R.string.ui_openrouter_select_model)) }
            }
        }
        if (chosen != null) {
            item {
                Text(
                    chosen.catalogPriceLabel(context),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                OutlinedButton(
                    onClick = { picker = OpenRouterPicker.Narrator },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.ui_openrouter_selected_narrator, narrator)) }
                OutlinedButton(
                    onClick = { picker = OpenRouterPicker.Host },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.ui_openrouter_selected_host, host)) }
                Button(
                    onClick = {
                        perform {
                            store.select(chosen, narrator, host)
                            context.getString(R.string.ui_openrouter_saved_model_voices)
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.ui_openrouter_save_model_voices)) }
            }
        } else {
            store.priceLabelFor(context)?.let { price ->
                item { Text(price, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }

    when (picker) {
        OpenRouterPicker.Model -> OpenRouterChoice(
            title = stringResource(R.string.ui_openrouter_select_model),
            entries = catalog,
            label = OpenRouterRoute::displayName,
            supportingLabel = { it.catalogPriceLabel(context) },
            onDismiss = { picker = null },
            onSelect = { selected ->
                route = selected
                narrator = selected.voices.firstOrNull { it == "if_sara" } ?: selected.voices.first()
                host = selected.voices.firstOrNull { it == "im_nicola" } ?: selected.voices.firstOrNull { it != narrator } ?: narrator
                picker = null
            },
        )
        OpenRouterPicker.Narrator, OpenRouterPicker.Host -> if (chosen != null) {
            val isNarration = picker == OpenRouterPicker.Narrator
            OpenRouterChoice(
                title = if (isNarration) stringResource(R.string.ui_openrouter_narrator_voice) else stringResource(R.string.ui_openrouter_host_voice),
                entries = chosen.voices,
                label = { it },
                onDismiss = { picker = null },
                onSelect = { voice ->
                    if (isNarration) narrator = voice else host = voice
                    picker = null
                },
            )
        }
        null -> Unit
    }
}

private enum class OpenRouterPicker { Model, Narrator, Host }

private fun OpenRouterRoute.catalogPriceLabel(context: Context): String =
    priceLabel(context) ?: context.getString(R.string.ui_openrouter_catalog_price_unavailable)

@Composable
private fun <T> OpenRouterChoice(
    title: String,
    entries: List<T>,
    label: (T) -> String,
    supportingLabel: ((T) -> String)? = null,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    var search by remember(title) { mutableStateOf("") }
    val shown = entries.filter { label(it).contains(search, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (entries.size > 6) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        label = { Text(stringResource(R.string.ui_action_search)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(shown) { entry ->
                        TextButton(onClick = { onSelect(entry) }, modifier = Modifier.fillMaxWidth()) {
                            if (supportingLabel == null) {
                                Text(label(entry))
                            } else {
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(label(entry))
                                    Text(
                                        supportingLabel(entry),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_action_close)) } },
    )
}
