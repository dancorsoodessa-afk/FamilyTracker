package ru.moyasemya.familytracker

/**
 * Resolves location sharing with a device-local opt-out taking precedence over
 * an older server value. A missing local choice may inherit the existing
 * server consent once, preserving existing installations.
 */
internal object SharingConsentPolicy {
    fun resolve(localDecision: Boolean?, remoteEnabled: Boolean): Boolean =
        remoteEnabled && (localDecision ?: true)
}
