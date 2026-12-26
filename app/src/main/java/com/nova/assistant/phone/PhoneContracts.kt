package com.nova.assistant.phone

/**
 * Contracts reserved for future contact, lock-state, SIM, and simulated phone actions.
 * No Android contacts, Telecom, or SMS adapters exist in Phase 1A.
 */
interface ContactDirectory

interface LockStateProvider {
    fun isDeviceLocked(): Boolean
}

interface SimSelector

interface PhoneActions
