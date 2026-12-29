package ru.moyasemya.familytracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyLanguageTest {
    @Test
    fun exactlyTwentyLanguagesAreConfigured() {
        assertEquals(20, FamilyLanguage.labelsToCodes.size)
        assertEquals(20, FamilyLanguage.supportedCodes.size)
    }

    @Test
    fun russianIsTheDefaultLanguage() {
        assertEquals("ru", FamilyLanguage.codeFor("Русский (основной)"))
        assertEquals("ru", FamilyLanguage.codeFor("unknown"))
    }

    @Test
    fun everyConfiguredLanguageHasAUniqueSupportedCode() {
        assertTrue(FamilyLanguage.supportedCodes.containsAll(
            listOf("ru", "en", "uk", "be", "kk", "uz", "de", "fr", "es", "it",
                "pt", "pl", "tr", "ar", "hi", "zh", "ja", "ko", "vi", "id")
        ))
    }

    @Test
    fun localizationCoveragePartitionsAllTwentyLanguages() {
        assertEquals(18, FamilyLanguage.onDeviceTranslationCodes.size)
        assertEquals(setOf("kk", "uz"), FamilyLanguage.serverTranslationCodes)
        assertEquals(
            FamilyLanguage.supportedCodes,
            FamilyLanguage.onDeviceTranslationCodes + FamilyLanguage.serverTranslationCodes
        )
    }
}
