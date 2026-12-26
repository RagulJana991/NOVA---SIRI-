package com.nova.assistant.core

/**
 * Readiness status for local assistant subsystems.
 * Phase 1A keeps all AI/audio engines unimplemented ([NOT_CONFIGURED]).
 */
enum class EngineStatus(val label: String) {
    NOT_CONFIGURED("Not configured"),
    UNAVAILABLE("Unavailable"),
    READY("Ready"),
    ERROR("Error")
}

/**
 * High-level runtime mode shown persistently on screen.
 */
enum class AppRuntimeMode(val badgeLabel: String) {
    SIMULATION("SIMULATION")
}
