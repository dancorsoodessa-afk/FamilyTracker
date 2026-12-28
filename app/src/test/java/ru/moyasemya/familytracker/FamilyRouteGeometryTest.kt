package ru.moyasemya.familytracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.roundToLong

class FamilyRouteGeometryTest {
    @Test
    fun decodesPolyline6Coordinates() {
        val expected = listOf(46.4825 to 30.7233, 46.4830 to 30.7240, 46.4840 to 30.7250)
        val encoded = encodePolyline6(expected)
        val actual = FamilyRouteGeometry.decodePolyline6(encoded)
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (want, got) ->
            assertEquals(want.first, got.first, 0.000001)
            assertEquals(want.second, got.second, 0.000001)
        }
    }

    @Test
    fun rejectsTruncatedOrOutOfRangeGeometry() {
        assertEquals(emptyList<Pair<Double, Double>>(), FamilyRouteGeometry.decodePolyline6("_"))
        assertEquals(emptyList<Pair<Double, Double>>(), FamilyRouteGeometry.decodePolyline6("~~~~~~"))
    }

    @Test
    fun computesNearestPointAndRemainingDistance() {
        val path = listOf(46.0 to 30.0, 46.01 to 30.01, 46.02 to 30.02)
        assertEquals(1, FamilyRouteGeometry.nearestPointIndex(path, 46.0101 to 30.0101))
        val remaining = FamilyRouteGeometry.remainingDistanceKm(path, 46.01 to 30.01)
        assertEquals(
            FamilyRouteGeometry.distanceMeters(path[1], path[2]) / 1000.0,
            remaining,
            0.0001
        )
    }

    @Test
    fun interpolatesAlongTheRouteAndClampsProgress() {
        val path = listOf(46.0 to 30.0, 47.0 to 32.0, 48.0 to 34.0)
        assertEquals(46.0 to 30.0, FamilyRouteGeometry.interpolate(path, -1f))
        assertEquals(47.0 to 32.0, FamilyRouteGeometry.interpolate(path, 0.5f))
        assertEquals(48.0 to 34.0, FamilyRouteGeometry.interpolate(path, 2f))
        assertNull(FamilyRouteGeometry.interpolate(emptyList(), 0.5f))
    }

    private fun encodePolyline6(points: List<Pair<Double, Double>>): String {
        val result = StringBuilder()
        var previousLatitude = 0L
        var previousLongitude = 0L
        points.forEach { (latitude, longitude) ->
            val scaledLatitude = (latitude * 1_000_000).roundToLong()
            val scaledLongitude = (longitude * 1_000_000).roundToLong()
            encodeSigned(scaledLatitude - previousLatitude, result)
            encodeSigned(scaledLongitude - previousLongitude, result)
            previousLatitude = scaledLatitude
            previousLongitude = scaledLongitude
        }
        return result.toString()
    }

    private fun encodeSigned(delta: Long, output: StringBuilder) {
        var value = if (delta < 0) (delta shl 1).inv() else delta shl 1
        while (value >= 0x20) {
            output.append(((0x20L or (value and 0x1fL)) + 63L).toInt().toChar())
            value = value shr 5
        }
        output.append((value + 63L).toInt().toChar())
    }
}
