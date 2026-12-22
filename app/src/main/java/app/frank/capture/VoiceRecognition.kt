package app.frank.capture

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Why a voice session ended without text. Mapped from the platform error codes. */
enum class VoiceInputError { UNAVAILABLE, NETWORK, BUSY, PERMISSION, NO_SPEECH, FAILED }

interface VoiceInputListener {
    /** Live hypothesis; replaces the previous hypothesis of this session. */
    fun onPartial(text: String)

    /** Final recognized text for the session. */
    fun onFinal(text: String)

    fun onError(error: VoiceInputError)
}

/** Maps SpeechRecognizer error codes to the user-facing kinds; internal for tests. */
internal fun mapVoiceError(code: Int): VoiceInputError = when (code) {
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
    SpeechRecognizer.ERROR_NETWORK,
    -> VoiceInputError.NETWORK

    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> VoiceInputError.BUSY
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceInputError.PERMISSION
    SpeechRecognizer.ERROR_NO_MATCH,
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
    -> VoiceInputError.NO_SPEECH

    else -> VoiceInputError.FAILED
}

/**
 * One-session-at-a-time speech recognition. [start] creates the platform
 * [SpeechRecognizer] and streams partial hypotheses; [stop] ends the listening
 * phase but lets the platform deliver the final text for what was heard so far;
 * the wrapper becomes idle again once the final result or error arrives.
 * Main thread only — the platform recognizer requires it.
 */
class VoiceRecognition(private val context: Context, private val languageTag: String) {

    private var recognizer: SpeechRecognizer? = null

    val isAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start(listener: VoiceInputListener) {
        destroy()
        // The default service may stream audio to a remote recognizer. Prefer the
        // on-device engine where the platform exposes one; disclosure still covers
        // devices that only ship a network-backed recognizer.
        val onDeviceAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        val session =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && onDeviceAvailable) {
                runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }
                    .getOrElse { SpeechRecognizer.createSpeechRecognizer(context) }
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        recognizer = session
        session.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                finishSession()
                val text = results
                    .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isBlank()) listener.onError(VoiceInputError.NO_SPEECH)
                else listener.onFinal(text)
            }

            override fun onPartialResults(partialResults: Bundle) {
                val text = partialResults
                    .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) listener.onPartial(text)
            }

            override fun onError(error: Int) {
                finishSession()
                listener.onError(mapVoiceError(error))
            }

            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onReadyForSpeech(params: Bundle?) {}
        })
        session.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        )
    }

    /** Ends the listening phase; the session completes with onFinal/onError. */
    fun stop() {
        recognizer?.stopListening()
    }

    /** Kills any live session without waiting for its result (composition leaving). */
    fun destroy() {
        val session = recognizer ?: return
        recognizer = null
        session.destroy()
    }

    private fun finishSession() {
        val session = recognizer ?: return
        recognizer = null
        session.destroy()
    }
}
