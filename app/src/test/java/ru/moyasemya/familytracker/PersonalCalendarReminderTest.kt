package ru.moyasemya.familytracker

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PersonalCalendarReminderTest {
    @Test
    fun reminderUsesConfiguredMinuteOffset() {
        val zone = ZoneId.systemDefault()
        val eventAt = LocalDateTime.of(2026, 12, 30, 15, 30)
            .atZone(zone).toInstant().toEpochMilli()
        val event = PersonalCalendarEvent(
            id = "event",
            title = "Проверка",
            eventAt = eventAt,
            reminderMinutes = 45
        )

        assertEquals(
            eventAt - 45L * 60L * 1000L,
            PersonalCalendarAlarmScheduler.reminderAt(event, 2026)
        )
    }

    @Test
    fun zeroMinutesMeansReminderAtTheEventTime() {
        val zone = ZoneId.systemDefault()
        val eventAt = LocalDateTime.of(2026, 12, 30, 15, 30)
            .atZone(zone).toInstant().toEpochMilli()
        val event = PersonalCalendarEvent(
            id = "same-time",
            title = "В момент события",
            eventAt = eventAt,
            reminderMinutes = 0
        )

        assertEquals(eventAt, PersonalCalendarAlarmScheduler.reminderAt(event, 2026))
    }

    @Test
    fun annualLeapDayUsesFebruaryTwentyEighthInNonLeapYear() {
        val zone = ZoneId.systemDefault()
        val eventAt = LocalDateTime.of(2024, 2, 29, 9, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val event = PersonalCalendarEvent(
            id = "annual-event",
            title = "Ежегодное событие",
            eventAt = eventAt,
            reminderMinutes = 60,
            isAnnual = true
        )
        val expected = LocalDateTime.of(2025, 2, 28, 8, 0)
            .atZone(zone).toInstant().toEpochMilli()

        assertEquals(expected, PersonalCalendarAlarmScheduler.reminderAt(event, 2025))
    }
}
