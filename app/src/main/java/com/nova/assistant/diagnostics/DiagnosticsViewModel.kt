package com.nova.assistant.diagnostics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds immutable diagnostics dashboard state and delegates hardware reads
 * to [DiagnosticsProvider].
 */
class DiagnosticsViewModel(
    private val provider: DiagnosticsProvider,
    private val appVersionName: String,
    private val appVersionCode: Int
) : ViewModel() {

    private var refreshCounter: Int = 0

    private val _uiState = MutableStateFlow(captureNextState())
    val uiState: StateFlow<DiagnosticsUiState> = _uiState.asStateFlow()

    fun refreshDiagnostics() {
        _uiState.value = _uiState.value.copy(isRefreshing = true)
        _uiState.value = captureNextState()
    }

    private fun captureNextState(): DiagnosticsUiState {
        val snapshot = provider.capture()
        refreshCounter += 1
        return DiagnosticsUiState.fromSnapshot(
            snapshot = snapshot,
            appVersionName = appVersionName,
            appVersionCode = appVersionCode,
            refreshCount = refreshCounter
        )
    }

    class Factory(
        private val provider: DiagnosticsProvider,
        private val appVersionName: String,
        private val appVersionCode: Int
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(DiagnosticsViewModel::class.java)) {
                "Unsupported ViewModel class: ${modelClass.name}"
            }
            return DiagnosticsViewModel(
                provider = provider,
                appVersionName = appVersionName,
                appVersionCode = appVersionCode
            ) as T
        }
    }
}
