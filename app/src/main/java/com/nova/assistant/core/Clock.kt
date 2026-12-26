package com.nova.assistant.core

/**
 * Injectable time source for deterministic testing and timeout logic.
 */
interface Clock {
    fun currentTimeMillis(): Long
}

object SystemClockProvider : Clock {
    override fun currentTimeMillis(): Long = System.currentTimeMillis()
}
