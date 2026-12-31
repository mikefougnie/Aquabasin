package com.mikefougnie.aquabasin

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** Small synthesized sound effects, so the app ships no audio files. */
class Sound {
    @Volatile var muted = false
    private val rate = 22050
    private val worker = Executors.newSingleThreadScheduledExecutor()

    fun tone(freq: Float, seconds: Float, wave: Wave, volume: Float, slideTo: Float) {
        if (muted || worker.isShutdown) return
        worker.execute {
            val count = (rate * seconds).toInt().coerceAtLeast(64)
            val samples = ShortArray(count)
            var phase = 0.0
            val end = if (slideTo > 0) slideTo else freq
            for (i in 0 until count) {
                val t = i / count.toFloat()
                phase = (phase + freq * (end / freq).pow(t) / rate) % 1.0
                val v = when (wave) {
                    Wave.SINE -> sin(phase * 2 * PI)
                    Wave.SQUARE -> if (phase < .5) 1.0 else -1.0
                    Wave.SAW -> phase * 2 - 1
                    Wave.TRIANGLE -> 4 * abs(phase - .5) - 1
                }
                samples[i] = (v * volume * (.001f / volume).pow(t) * Short.MAX_VALUE).toInt().toShort()
            }
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(count * 2)
                    .build()
                track.write(samples, 0, count)
                track.play()
                worker.schedule({ track.release() }, (seconds * 1000).toLong() + 150, TimeUnit.MILLISECONDS)
            } catch (e: RuntimeException) {
                // The phone ran out of audio tracks; skip this effect.
            }
        }
    }
}
