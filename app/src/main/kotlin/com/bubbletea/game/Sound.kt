package com.bubbletea.game

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Soft synthesised chimes, kept below about 1 kHz because high notes fade first with age. */
class Sound {
    enum class Tone(vararg val notes: Int) { SELECT(392), LAND(262), POP(392, 523), GOOD(392, 523, 659), WIN(392, 494, 587, 784) }

    var muted = false
    private val tracks = HashMap<Tone, AudioTrack>()

    fun play(tone: Tone) {
        if (muted) return
        try {
            val track = tracks.getOrPut(tone) { build(tone) }
            if (track.playState != AudioTrack.PLAYSTATE_STOPPED) track.stop()
            track.reloadStaticData()
            track.play()
        } catch (_: RuntimeException) {
            // Sound is a nicety: a device without a free audio track must not stop the game.
        }
    }

    fun release() {
        tracks.values.forEach { it.release() }
        tracks.clear()
    }

    private fun build(tone: Tone): AudioTrack {
        val rate = 22050
        val gap = rate * 11 / 100
        val pcm = ShortArray(gap * tone.notes.size + rate / 3)
        for (i in pcm.indices) {
            var v = 0.0
            tone.notes.forEachIndexed { n, hz ->
                val t = (i - n * gap) / rate.toDouble()
                if (t >= 0) v += sin(2 * PI * hz * t) * exp(-9 * t) * min(1.0, t * 200)
            }
            v *= min(1.0, (pcm.size - i) / 400.0)
            pcm[i] = (v.coerceIn(-1.8, 1.8) / 1.8 * 20000).toInt().toShort()
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2).build()
        track.write(pcm, 0, pcm.size)
        return track
    }
}
