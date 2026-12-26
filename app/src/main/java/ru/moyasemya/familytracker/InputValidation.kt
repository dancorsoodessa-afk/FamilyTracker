package ru.moyasemya.familytracker

object InputValidation {
    fun isDisplayNameValid(value: String): Boolean =
        value.trim().length in 1..80

    fun isFamilyNameValid(value: String): Boolean =
        value.trim().length in 1..80

    fun isMessageValid(value: String): Boolean =
        value.trim().length in 1..5000

    fun areCoordinatesValid(latitude: Double, longitude: Double): Boolean =
        latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0
}
