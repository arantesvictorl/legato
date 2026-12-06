package dev.legato.android.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Asks other apps to pause while a dictation is recorded, so music on the speaker does not end
 * up in the transcript. Only a courtesy: a refusal (a call in progress, say) changes nothing.
 */
class AudioFocus(context: Context) {
    private val manager = context.applicationContext.getSystemService(AudioManager::class.java)
    private var held: AudioFocusRequest? = null

    fun request() {
        if (held != null || manager == null) return
        try {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            // Transient, so players resume by themselves when it is given back.
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes)
                .build()
            if (manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) held = request
        } catch (_: Throwable) {
        }
    }

    fun abandon() {
        val request = held ?: return
        held = null
        try {
            manager?.abandonAudioFocusRequest(request)
        } catch (_: Throwable) {
        }
    }
}
