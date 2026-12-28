package ru.moyasemya.familytracker

import org.junit.Assert.assertEquals
import org.junit.Test

class DailyPoemHistoryTest {
    @Test
    fun selectsCachedUnusedPoemFirst() {
        assertEquals(3, DailyPoemHistory.next(setOf(1, 2), setOf(3, 4)))
    }

    @Test
    fun neverSelectsRecentlyUsedPoemWhileCorpusRemains() {
        assertEquals(4, DailyPoemHistory.next(setOf(1, 2, 3)))
    }

    @Test
    fun startsNewCycleAfterAll178HaveBeenUsed() {
        assertEquals(1, DailyPoemHistory.next((1..178).toSet()))
    }

    @Test
    fun historyStartsANewCycleAfterTheLastPoem() {
        assertEquals(listOf(1), DailyPoemHistory.append((1..178).toList(), 1))
    }

    @Test
    fun historyDoesNotStoreDuplicates() {
        assertEquals(listOf(1, 2, 3), DailyPoemHistory.append(listOf(1, 2, 2), 3))
    }
}
