package dev.odinseye.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech

/** Listens to the user and reads the answers aloud. */
class Voice(private val screen: MainActivity) {
    private val ui = screen.ui
    private var recognizer: SpeechRecognizer? = null
    private var onHeard: ((String?) -> Unit)? = null
    private var speaker: TextToSpeech? = null

    fun talk() {
        if (screen.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return screen.ask(Manifest.permission.RECORD_AUDIO, ::talk)
        }
        speaker?.stop()
        listen { heard ->
            if (heard == null) return@listen
            ui.draft = "${ui.draft} $heard".trim()
            screen.conversations.submit(spoken = true)
        }
    }

    /** Tells what was said, or null. */
    fun listen(done: (String?) -> Unit) {
        recognizer?.destroy()
        ui.status = null
        if (!SpeechRecognizer.isRecognitionAvailable(screen)) return done(null)
        ui.isListening = true
        onHeard = done
        recognizer = SpeechRecognizer.createSpeechRecognizer(screen).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle) {
                    val heard = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    end(heard?.firstOrNull()?.ifBlank { null })
                }

                override fun onError(error: Int) {
                    end(null)
                    ui.status = screen.getString(R.string.not_understood)
                }

                override fun onRmsChanged(rmsdB: Float) {
                    ui.voiceLevel = (rmsdB / 10).coerceIn(0f, 1f)
                }

                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
            )
        }
    }

    private fun end(heard: String?) {
        ui.isListening = false
        ui.voiceLevel = 0f
        val done = onHeard
        onHeard = null
        done?.invoke(heard)
    }

    fun cancel() {
        recognizer?.cancel()
        end(null)
    }

    fun finish() {
        recognizer?.stopListening()
    }

    fun say(text: String) {
        speaker?.let {
            it.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
            return
        }
        speaker = TextToSpeech(screen) { if (it == TextToSpeech.SUCCESS) say(text) }
    }

    fun close() {
        recognizer?.destroy()
        speaker?.shutdown()
    }
}
