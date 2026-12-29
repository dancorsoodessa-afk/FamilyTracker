package ru.moyasemya.familytracker

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.Locale

/**
 * Starts turn-by-turn navigation in an installed navigation app.
 * The route preview and turn instructions are calculated by the protected
 * family-route Edge Function; this helper hands the final destination to Maps.
 */
fun openFamilyTurnByTurnNavigation(
    context: Context,
    latitude: Double,
    longitude: Double,
    mode: String = "auto"
): Boolean {
    require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    val navigationMode = when (mode) {
        "auto" -> "d"
        "pedestrian" -> "w"
        "bicycle" -> "b"
        else -> throw IllegalArgumentException("Неподдерживаемый способ передвижения")
    }
    val coordinates = String.format(Locale.US, "%.6f,%.6f", latitude, longitude)
    val navigationIntent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("google.navigation:q=$coordinates&mode=$navigationMode")
    )
    val fallbackIntent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("geo:$coordinates?q=$coordinates")
    )
    return try {
        context.startActivity(navigationIntent)
        true
    } catch (_: ActivityNotFoundException) {
        try {
            context.startActivity(fallbackIntent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
