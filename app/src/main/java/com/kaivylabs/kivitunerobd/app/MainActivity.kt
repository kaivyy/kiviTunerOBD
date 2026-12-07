package com.kaivylabs.kivitunerobd.app

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaivylabs.kivitunerobd.core.model.UserPreferences
import com.kaivylabs.kivitunerobd.design.theme.KiviTunerObdTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        val container = (application as KiviTunerObdApplication).container
        setContent {
            val userPrefs by container.userPreferencesStore.preferences
                .collectAsStateWithLifecycle(initialValue = UserPreferences())
            val appLanguage by container.appLanguage.collectAsStateWithLifecycle()
            val connectionState by container.connectionState.collectAsStateWithLifecycle()

            DisposableEffect(connectionState.isSessionActive) {
                if (connectionState.isSessionActive) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            KiviTunerObdTheme(
                accentPreset = userPrefs.accentPreset,
                language = appLanguage
            ) {
                KiviTunerObdRoot(
                    container = container,
                    userPreferences = userPrefs
                )
            }
        }
    }
}
