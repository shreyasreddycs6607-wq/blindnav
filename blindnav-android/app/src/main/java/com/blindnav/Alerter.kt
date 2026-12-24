package com.blindnav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import com.blindnav.core.Alert
import com.blindnav.core.Level
import com.blindnav.core.Script
import java.util.Locale

/** Higher priority interrupts lower. A lower priority never cuts off a higher one that is still speaking. */
enum class Priority(val rank: Int) { AMBIENT(0), NAV(1), USER(2), HAZARD(3), SOS(4) }

/**
 * Urgent hazards: tone + vibration first (instant), then a short phrase.
 * Speech alone is too slow for an urgent warning.
 * Hazard phrases are spoken in English (COCO labels are English). Everything else follows the chosen language.
 */
class Alerter(context: Context, private val settings: Settings) : AutoCloseable {
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    /** Android throws when it has no sound channel left (after a restart, or when many apps play). No beep is better than no app. */
    private val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull()
    private var ready = false
    private var failed = false
    private var spokeAt = 0L
    private val pending = mutableListOf<Triple<String, Priority, String?>>()
    private var curRank = -1
    private var curUntil = 0L
    private var lang = ""
    private var last = ""
    private var warnedMissing = ""

    private val tts: TextToSpeech = TextToSpeech(context) { status ->
        ready = status == TextToSpeech.SUCCESS
        failed = !ready
        if (ready) {
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            pending.toList().also { pending.clear() }.forEach { say(it.first, it.second, it.third) }
        }
    }

    fun alert(a: Alert) {
        if (a.level == Level.URGENT) {
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 150)
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 200, 100, 200), -1))
            say(a.text, Priority.HAZARD, "en-IN")
        } else {
            vibrator.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
            say(a.text, Priority.NAV, "en-IN")
        }
    }

    /** True from the moment something is said until the voice falls silent. */
    val speaking: Boolean
        get() = if (!ready) !failed && pending.isNotEmpty() else tts.isSpeaking || SystemClock.elapsedRealtime() - spokeAt < 400

    /** Whether speech of this priority would be heard now. flush = it may cut off speech of the same or lower priority. */
    fun canSpeak(p: Priority, flush: Boolean): Boolean {
        val busy = speaking
        return ready && !(busy && p.rank < curRank && SystemClock.elapsedRealtime() < curUntil) && (flush || !busy)
    }

    /** Speaks several lines, each in the voice that fits its script. */
    fun speakLines(lines: List<String>, p: Priority, flush: Boolean): Boolean {
        if (lines.isEmpty() || !canSpeak(p, flush)) return false
        tts.setSpeechRate(settings.speechRate)
        var first = true
        for (l in lines) for (part in l.chunked(3000)) {
            setLanguage(Script.languageTag(part))
            tts.speak(part, if (first) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "s")
            first = false
        }
        spokeAt = SystemClock.elapsedRealtime()
        curRank = p.rank
        curUntil = spokeAt + lines.sumOf { it.length } * 80L + 300
        last = lines.joinToString(". ")
        return true
    }

    fun say(text: String, priority: Priority = Priority.USER, tag: String? = null) {
        if (!ready) { pending += Triple(text, priority, tag); return }
        val now = SystemClock.elapsedRealtime()
        if (priority.rank < curRank && now < curUntil) return
        val interrupt = priority.rank >= Priority.USER.rank || priority.rank > curRank // directions beat screen reading
        if (!interrupt && tts.isSpeaking) return // ambient/nav chatter is dropped, not queued behind speech
        setLanguage(tag ?: com.blindnav.core.Script.languageTag(text)) // our own sentences are English whatever the chosen language
        tts.setSpeechRate(settings.speechRate)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u")
        spokeAt = now
        curRank = priority.rank
        curUntil = now + text.length * 80L + 300
        last = text
    }

    private fun setLanguage(tag: String) {
        if (tag == lang) return
        val r = tts.setLanguage(Locale.forLanguageTag(tag))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale.forLanguageTag("en-IN"))
            lang = "en-IN"
            if (warnedMissing != tag) {
                warnedMissing = tag
                tts.speak("The voice for ${Settings.nameOf(tag)} is not installed. Install it in the phone's text to speech settings.", TextToSpeech.QUEUE_ADD, null, "w")
            }
        } else lang = tag
    }

    fun repeatLast() { if (last.isNotEmpty()) say(last) }

    fun stop() {
        pending.clear()
        if (ready) tts.stop()
        spokeAt = 0
        curRank = -1
    }

    fun beep() { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }

    override fun close() {
        tts.shutdown()
        tone?.release()
    }
}
