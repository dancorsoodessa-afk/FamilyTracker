package ru.moyasemya.familytracker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Gets a recent Android platform location without depending on Google Play Services.
 * A cached fix is preferred when it is recent; otherwise a one-shot listener is removed
 * on the first fix, timeout, or coroutine cancellation.
 */
suspend fun requestCurrentPlatformLocation(
    context: Context,
    timeoutMillis: Long = 20_000L,
    maxCacheAgeMillis: Long = 60_000L,
    allowStaleFallback: Boolean = true
): Location? {
    require(timeoutMillis in 1_000L..60_000L) { "Location timeout must be between 1 and 60 seconds" }
    require(maxCacheAgeMillis >= 0L) { "Maximum cache age cannot be negative" }
    val appContext = context.applicationContext
    val manager = appContext.getSystemService(LocationManager::class.java)
    val hasFine = ContextCompat.checkSelfPermission(
        appContext, Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    val hasCoarse = ContextCompat.checkSelfPermission(
        appContext, Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    if (!hasFine && !hasCoarse) return null

    val candidates = if (hasFine) {
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
    } else {
        listOf(LocationManager.NETWORK_PROVIDER)
    }
    val providers = candidates.filter { provider ->
        runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
    }
    if (providers.isEmpty()) return null

    val cached = providers.mapNotNull { provider ->
        runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
    }.maxByOrNull { it.time }
    if (cached != null && System.currentTimeMillis() - cached.time <= maxCacheAgeMillis) return cached

    val fresh = withTimeoutOrNull(timeoutMillis) {
        suspendCancellableCoroutine { continuation ->
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (continuation.isActive) continuation.resume(Location(location))
                    manager.removeUpdates(this)
                }

                @Suppress("DEPRECATION")
                override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit

                override fun onProviderEnabled(provider: String) = Unit

                override fun onProviderDisabled(provider: String) = Unit
            }
            continuation.invokeOnCancellation {
                runCatching { manager.removeUpdates(listener) }
            }

            var registered = false
            for (provider in providers) {
                if (!continuation.isActive) break
                try {
                    manager.requestLocationUpdates(
                        provider,
                        0L,
                        0f,
                        listener,
                        Looper.getMainLooper()
                    )
                    registered = true
                } catch (_: SecurityException) {
                    // Permission can be revoked while the request is being installed.
                } catch (_: IllegalArgumentException) {
                    // The provider may disappear between isProviderEnabled and registration.
                }
            }
            if (!registered && continuation.isActive) {
                continuation.resume(cached)
            }
        }
    }
    return fresh ?: if (allowStaleFallback) cached else null
}
