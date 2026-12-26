package com.nova.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nova.assistant.diagnostics.AndroidDiagnosticsProvider
import com.nova.assistant.diagnostics.DiagnosticsViewModel
import com.nova.assistant.ui.screens.DiagnosticsScreen
import com.nova.assistant.ui.theme.NovaTheme

class MainActivity : ComponentActivity() {

    private val diagnosticsViewModel: DiagnosticsViewModel by viewModels {
        DiagnosticsViewModel.Factory(
            provider = AndroidDiagnosticsProvider(applicationContext),
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            NovaTheme {
                val uiState by diagnosticsViewModel.uiState.collectAsStateWithLifecycle()
                DiagnosticsScreen(
                    uiState = uiState,
                    onRefreshClick = diagnosticsViewModel::refreshDiagnostics
                )
            }
        }
    }
}
