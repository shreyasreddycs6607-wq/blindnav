package com.blindnav

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Speech recognition, one sentence at a time. Must be used from the main thread. */
class VoiceInput(private val ctx: Context, private val settings: Settings, private val alerter: Alerter) {
    private var rec: SpeechRecognizer? = null
    private val main = Handler(Looper.getMainLooper())
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private var muted = false
    private var timeout: Runnable? = null

    val active get() = rec != null

    /** The user has started talking: do not speak over them. */
    var hearing = false
        private set

    /**
     * quiet = background listening: no beep, and the recogniser's own start sound is muted, otherwise it would chirp every few seconds.
     * onError gets a sentence to speak and whether it is just silence (normal when nobody is talking).
     */
    fun listen(quiet: Boolean = false, offline: Boolean = quiet, onText: (String) -> Unit, onError: (String, Boolean) -> Unit) {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { onError("Speech recognition is not available on this phone.", false); return }
        cancel()
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                if (rec !== r) return // a cancelled session reporting late
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                cancel()
                if (t.isBlank()) onError("I did not hear anything.", true) else onText(t)
            }
            override fun onError(error: Int) {
                if (rec !== r) return
                cancel()
                val silent = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                onError(when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I did not hear anything."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs internet for this language."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed."
                    else -> "Speech recognition failed."
                }, silent)
            }
            override fun onReadyForSpeech(params: Bundle?) { if (quiet) main.postDelayed(::unmute, 250) else alerter.beep() }
            override fun onBeginningOfSpeech() { hearing = true }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { hearing = false }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        if (quiet && !audio.isMusicActive) mute()
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.language)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            if (offline) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        })
        // Some phones never call back when the microphone is taken. Do not wait for ever.
        timeout = Runnable { if (rec === r) { cancel(); onError("I did not hear anything.", true) } }.also { main.postDelayed(it, 20_000) }
    }

    private fun mute() { muted = true; runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0) } }

    private fun unmute() {
        if (!muted) return
        muted = false
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
    }

    fun cancel() {
        timeout?.let(main::removeCallbacks)
        timeout = null
        rec?.destroy()
        rec = null
        hearing = false
        unmute()
    }
}
