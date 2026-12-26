package com.nova.assistant.diagnostics

/**
 * Abstraction separating Android hardware inspection from ViewModel/UI presentation.
 */
fun interface DiagnosticsProvider {
    fun capture(): HardwareDiagnosticsSnapshot
}
