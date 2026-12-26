package com.nova.assistant.chat

import com.nova.assistant.core.EngineStatus

/**
 * Text-only local chat engine contract.
 * Intentionally holds zero dependency on com.nova.assistant.phone.
 */
interface ChatEngine {
    val status: EngineStatus
}
