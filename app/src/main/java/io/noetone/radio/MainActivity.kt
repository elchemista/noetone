package io.noetone.radio

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import io.noetone.radio.openrouter.OpenRouterScreen
import io.noetone.radio.speech.SpeechLanguage
import io.noetone.radio.ui.RadioAction
import io.noetone.radio.ui.RadioApp

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {
    private val radio: RadioViewModel by viewModels()
    private var pendingFileLanguage: SpeechLanguage? = null
    private val contentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val language = pendingFileLanguage ?: radio.state.value.speechLanguage
        pendingFileLanguage = null
        if (uri != null) radio.importFile(uri, language)
    }
    private val modelPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(radio::importModel)
    }
    private var pendingGeneration: RadioAction? = null
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingGeneration?.let(radio::handle)
        pendingGeneration = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingFileLanguage = savedInstanceState?.getString(PICKED_FILE_LANGUAGE)?.let(SpeechLanguage::fromTag)
        val preferences = getPreferences(MODE_PRIVATE)
        val showIntroduction = !preferences.getBoolean(INTRODUCTION_DISMISSED, false)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val state by radio.state.collectAsStateWithLifecycle()
            val locales = LocalConfiguration.current.locales
            val language = (0 until locales.size()).firstNotNullOfOrNull { index ->
                locales[index].language.takeIf { it == "it" || it == "en" }
            } ?: "it"
            LaunchedEffect(language) { radio.updateAppLanguage(language) }
            RadioApp(
                state = state.copy(appLanguage = language),
                onAction = ::handle,
                showIntroduction = showIntroduction,
                onIntroductionDismiss = {
                    preferences.edit().putBoolean(INTRODUCTION_DISMISSED, true).apply()
                },
            ) {
                OpenRouterScreen((application as RadioApplication).openRouter)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(PICKED_FILE_LANGUAGE, pendingFileLanguage?.tag)
        super.onSaveInstanceState(outState)
    }

    private fun handle(action: RadioAction) {
        when (action) {
            is RadioAction.SetAppLanguage -> {
                if (action.tag in setOf("it", "en")) {
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(action.tag))
                }
            }
            is RadioAction.PickContent -> {
                pendingFileLanguage = action.language
                contentPicker.launch(arrayOf("text/*", "application/json", "audio/*"))
            }
            RadioAction.PickModel -> modelPicker.launch(arrayOf("*/*"))
            is RadioAction.Generate, is RadioAction.Retry, is RadioAction.GenerateCloud, RadioAction.StartStudio -> {
                val preferences = getPreferences(MODE_PRIVATE)
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                    !preferences.getBoolean("asked_notifications", false)
                ) {
                    pendingGeneration = action
                    preferences.edit().putBoolean("asked_notifications", true).apply()
                    notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else radio.handle(action)
            }
            else -> radio.handle(action)
        }
    }

    private companion object {
        const val INTRODUCTION_DISMISSED = "introduction_dismissed"
        const val PICKED_FILE_LANGUAGE = "picked_file_language"
    }
}
