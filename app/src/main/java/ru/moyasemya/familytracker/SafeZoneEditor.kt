package ru.moyasemya.familytracker

import java.util.UUID

object SafeZoneEditor {
    fun create(
        familyId: String,
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Float
    ): SafeZoneEntity {
        require(familyId.isNotBlank()) { "Сначала создайте семейную группу" }
        require(name.trim().length in 1..60) { "Название зоны: от 1 до 60 символов" }
        require(InputValidation.areCoordinatesValid(latitude, longitude)) { "Некорректная точка на карте" }
        require(radiusMeters.isFinite() && radiusMeters in FamilyDesign.MinimumSafeZoneRadiusMeters..1000f) { "Радиус должен быть от 25 до 1000 метров" }
        return SafeZoneEntity(
            id = UUID.randomUUID().toString(),
            familyId = familyId,
            name = name.trim(),
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters
        )
    }
}
