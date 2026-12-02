package io.noetone.radio

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import io.noetone.radio.ui.RadioAction
import io.noetone.radio.ui.RadioApp

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val radio: RadioViewModel by viewModels()
    private val contentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(radio::importFile)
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
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val state by radio.state.collectAsStateWithLifecycle()
            RadioApp(state, ::handle)
        }
    }

    private fun handle(action: RadioAction) {
        when (action) {
            RadioAction.PickContent -> contentPicker.launch(arrayOf("text/*", "application/json", "audio/*"))
            RadioAction.PickModel -> modelPicker.launch(arrayOf("*/*"))
            is RadioAction.Generate, is RadioAction.Retry -> {
                val preferences = getPreferences(MODE_PRIVATE)
                if (radio.state.value.modelInstalled && Build.VERSION.SDK_INT >= 33 &&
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
}
