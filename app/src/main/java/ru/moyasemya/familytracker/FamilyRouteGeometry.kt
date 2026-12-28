package ru.moyasemya.familytracker

/**
 * Valhalla encodes route shapes as Google-style polyline6 (six decimal places).
 * Kept pure so decoding and map-flight interpolation can be unit tested.
 */
object FamilyRouteGeometry {
    fun decodePolyline6(encoded: String): List<Pair<Double, Double>> {
        if (encoded.isBlank()) return emptyList()
        var cursor = 0
        var latitude = 0L
        var longitude = 0L
        val points = ArrayList<Pair<Double, Double>>()

        fun readSignedDelta(): Long? {
            var shift = 0
            var value = 0L
            while (true) {
                if (cursor >= encoded.length || shift > 60) return null
                val chunk = encoded[cursor++].code - 63
                if (chunk !in 0..63) return null
                value = value or ((chunk and 0x1f).toLong() shl shift)
                shift += 5
                if (chunk < 0x20) break
            }
            return if ((value and 1L) != 0L) -(value shr 1) - 1L else value shr 1
        }

        while (cursor < encoded.length) {
            val latitudeDelta = readSignedDelta() ?: return emptyList()
            val longitudeDelta = readSignedDelta() ?: return emptyList()
            latitude += latitudeDelta
            longitude += longitudeDelta
            val lat = latitude / 1_000_000.0
            val lon = longitude / 1_000_000.0
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return emptyList()
            points.add(lat to lon)
        }
        return points
    }

    fun decodeGeometry(shapes: List<String>): List<Pair<Double, Double>> =
        shapes.flatMap(::decodePolyline6).distinct()

    fun distanceMeters(first: Pair<Double, Double>, second: Pair<Double, Double>): Double {
        val earthRadius = 6_371_000.0
        val lat1 = Math.toRadians(first.first)
        val lat2 = Math.toRadians(second.first)
        val deltaLat = Math.toRadians(second.first - first.first)
        val deltaLon = Math.toRadians(second.second - first.second)
        val a = kotlin.math.sin(deltaLat / 2).let { it * it } +
            kotlin.math.cos(lat1) * kotlin.math.cos(lat2) *
            kotlin.math.sin(deltaLon / 2).let { it * it }
        return earthRadius * 2 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1 - a))
    }

    fun nearestPointIndex(path: List<Pair<Double, Double>>, location: Pair<Double, Double>): Int? =
        path.indices.minByOrNull { index -> distanceMeters(path[index], location) }

    fun remainingDistanceKm(path: List<Pair<Double, Double>>, location: Pair<Double, Double>): Double {
        if (path.isEmpty()) return 0.0
        val nearest = nearestPointIndex(path, location) ?: return 0.0
        var meters = distanceMeters(location, path[nearest])
        for (index in nearest until path.lastIndex) {
            meters += distanceMeters(path[index], path[index + 1])
        }
        return meters / 1000.0
    }

    fun interpolate(
        path: List<Pair<Double, Double>>,
        progress: Float
    ): Pair<Double, Double>? {
        if (path.isEmpty()) return null
        if (path.size == 1) return path.first()
        val scaled = progress.coerceIn(0f, 1f) * (path.size - 1)
        val segment = scaled.toInt().coerceIn(0, path.lastIndex - 1)
        val fraction = (scaled - segment).toDouble()
        val start = path[segment]
        val end = path[segment + 1]
        return (start.first + (end.first - start.first) * fraction) to
            (start.second + (end.second - start.second) * fraction)
    }
}
