package ru.moyasemya.familytracker

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

class PersonalAgentParserTest {
    private lateinit var originalTimeZone: TimeZone
    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)

    @Before
    fun setUp() {
        originalTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalTimeZone)
    }

    private fun parse(value: String): LocalDateTime? =
        LocalPersonalAgent.parseDateTime(value, now)?.let {
            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime()
        }

    @Test
    fun recognizesCallTaskWithoutManualTaskCheckbox() {
        val entry = NotebookEntry(
            id = "call-task",
            title = "Позвонить Васе Пете в 12 часов дня",
            body = "",
            isTask = false
        )
        assertTrue(LocalPersonalAgent.looksLikeTask(entry))
    }

    @Test
    fun ignoresOrdinaryNotebookNoteAsTask() {
        val entry = NotebookEntry(
            id = "ordinary-note",
            title = "Любимая музыка",
            body = "Список песен",
            isTask = false
        )
        assertFalse(LocalPersonalAgent.looksLikeTask(entry))
    }

    @Test
    fun parsesRussianCallAtTwelveToday() {
        assertEquals(LocalDateTime.of(2026, 12, 30, 12, 0), parse("Позвонить Васе Пете в 12 часов дня"))
    }

    @Test
    fun parsesTomorrowWithMinutes() {
        assertEquals(LocalDateTime.of(2026, 12, 31, 12, 30), parse("Встреча завтра в 12:30"))
    }

    @Test
    fun parsesRelativeHours() {
        assertEquals(LocalDateTime.of(2026, 12, 30, 11, 0), parse("Позвонить через 2 часа"))
    }

    @Test
    fun parsesRelativeMinutes() {
        assertEquals(LocalDateTime.of(2026, 12, 30, 9, 30), parse("Купить молоко через 30 минут"))
    }

    @Test
    fun movesPastTimeWithoutDateToTomorrow() {
        assertEquals(LocalDateTime.of(2026, 12, 31, 8, 0), parse("Позвонить в 08:00"))
    }

    @Test
    fun doesNotSchedulePastExplicitToday() {
        assertNull(parse("Сегодня в 08:00"))
    }

    @Test
    fun parsesAccusativeSaturday() {
        assertEquals(LocalDateTime.of(2027, 1, 2, 14, 0), parse("Встреча в субботу в 14:00"))
    }

    @Test
    fun usesTodayForSameWeekdayWhenTimeIsStillAhead() {
        assertEquals(LocalDateTime.of(2026, 12, 30, 12, 0), parse("Встреча в среду в 12:00"))
    }

    @Test
    fun movesSameWeekdayToNextWeekWhenTimeHasPassed() {
        assertEquals(LocalDateTime.of(2027, 1, 6, 8, 0), parse("Встреча в среду в 08:00"))
    }

    @Test
    fun parsesNextWeekday() {
        assertEquals(LocalDateTime.of(2027, 1, 1, 12, 0), parse("Встреча в пятницу в 12:00"))
    }
}
