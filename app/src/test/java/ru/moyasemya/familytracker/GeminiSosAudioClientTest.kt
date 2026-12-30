package ru.moyasemya.familytracker

import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class GeminiSosAudioClientTest {
    @Test
    fun decodesValidWaveAudioFromGeminiResponse() {
        val audio = validWave()
        val response = JSONObject()
            .put("audio_base64", Base64.getEncoder().encodeToString(audio))
            .toString()

        assertArrayEquals(audio, GeminiSosAudioClient.decodeWaveResponse(response))
    }

    @Test
    fun rejectsMissingAudio() {
        assertThrows(IllegalArgumentException::class.java) {
            GeminiSosAudioClient.decodeWaveResponse(JSONObject().put("answer", "Внимание").toString())
        }
    }

    @Test
    fun rejectsNonWaveAudio() {
        val response = JSONObject()
            .put("audio_base64", Base64.getEncoder().encodeToString(ByteArray(64) { 1 }))
            .toString()

        assertThrows(IllegalArgumentException::class.java) {
            GeminiSosAudioClient.decodeWaveResponse(response)
        }
    }

    @Test
    fun recognizesWaveHeaderOnlyForCompleteHeader() {
        assertTrue(GeminiSosAudioClient.isWaveAudio(validWave()))
        assertFalse(GeminiSosAudioClient.isWaveAudio(ByteArray(12)))
    }

    private fun validWave(): ByteArray {
        val bytes = ByteArray(44)
        "RIFF".toByteArray(Charsets.US_ASCII).copyInto(bytes, 0)
        "WAVE".toByteArray(Charsets.US_ASCII).copyInto(bytes, 8)
        "fmt ".toByteArray(Charsets.US_ASCII).copyInto(bytes, 12)
        "data".toByteArray(Charsets.US_ASCII).copyInto(bytes, 36)
        return bytes
    }
}
