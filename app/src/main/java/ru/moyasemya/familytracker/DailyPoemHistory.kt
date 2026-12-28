package ru.moyasemya.familytracker

object DailyPoemHistory {
    const val CORPUS_SIZE = 178

    fun next(history: Set<Int>, cached: Set<Int> = emptySet()): Int {
        val cachedUnused = (1..CORPUS_SIZE).firstOrNull { it !in history && it in cached }
        val nextUnused = cachedUnused ?: (1..CORPUS_SIZE).firstOrNull { it !in history }
        return nextUnused ?: 1
    }

    fun append(history: List<Int>, poemNumber: Int): List<Int> {
        require(poemNumber in 1..CORPUS_SIZE)
        return (history.filter { it in 1..CORPUS_SIZE } + poemNumber).distinct()
    }
}
