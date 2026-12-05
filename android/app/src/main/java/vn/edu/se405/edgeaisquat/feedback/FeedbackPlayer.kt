package vn.edu.se405.edgeaisquat.feedback

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import java.util.Locale
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackCommand
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackPriority
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken

/**
 * Plays feedback offline: Vietnamese TextToSpeech when the device has it, otherwise a short
 * tone. Token and expiry are re-checked immediately before playing; calling the audio API
 * does not prove the user heard it (GĐ4: audio latency needs a separate measurement).
 * Call from the main thread.
 */
class FeedbackPlayer(context: Context, private val isCurrent: (SessionToken) -> Boolean) {
    private var ttsReady = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ttsReady = status == TextToSpeech.SUCCESS && configureVietnamese()
    }
    private val tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, 80) } catch (_: RuntimeException) { null }

    private fun configureVietnamese(): Boolean {
        val vi = Locale.forLanguageTag("vi-VN")
        val available = tts.isLanguageAvailable(vi)
        if (available < TextToSpeech.LANG_AVAILABLE) return false
        return tts.setLanguage(vi) >= TextToSpeech.LANG_AVAILABLE
    }

    /** Returns true when an audio API was called for this command. */
    fun play(command: FeedbackCommand): Boolean {
        if (SystemClock.elapsedRealtime() > command.expiresAtMonoMs || !isCurrent(command.token)) return false
        val text = FeedbackMessages.text(command.messageKey) ?: return false
        val queue = if (command.priority == FeedbackPriority.HIGH) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        if (ttsReady) return tts.speak(text, queue, null, command.eventId) == TextToSpeech.SUCCESS
        val toneType = if (command.priority == FeedbackPriority.HIGH) ToneGenerator.TONE_PROP_NACK else ToneGenerator.TONE_PROP_BEEP
        return tone?.startTone(toneType, 150) == true
    }

    val usesSpeech: Boolean get() = ttsReady

    fun close() {
        tts.stop()
        tts.shutdown()
        tone?.release()
    }
}
