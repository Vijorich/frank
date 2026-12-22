package app.frank.capture

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceErrorMappingTest {

    @Test
    fun `network errors map to NETWORK`() {
        assertEquals(
            VoiceInputError.NETWORK,
            mapVoiceError(SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
        )
        assertEquals(VoiceInputError.NETWORK, mapVoiceError(SpeechRecognizer.ERROR_NETWORK))
    }

    @Test
    fun `busy insufficient permissions and no speech map to their kinds`() {
        assertEquals(VoiceInputError.BUSY, mapVoiceError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY))
        assertEquals(
            VoiceInputError.PERMISSION,
            mapVoiceError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        )
        assertEquals(VoiceInputError.NO_SPEECH, mapVoiceError(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(VoiceInputError.NO_SPEECH, mapVoiceError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
    }

    @Test
    fun `everything else maps to FAILED`() {
        assertEquals(VoiceInputError.FAILED, mapVoiceError(SpeechRecognizer.ERROR_CLIENT))
        assertEquals(VoiceInputError.FAILED, mapVoiceError(SpeechRecognizer.ERROR_SERVER))
    }
}
