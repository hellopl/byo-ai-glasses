package com.keonyrus.tupovision

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin

/**
 * Short sounds that say where the conversation is, each with a shape of its own: one low note, two
 * rising, one high, two falling. They are heard in the glasses, so none is longer than 0.3 s.
 */
enum class Cue(private vararg val notes: Int) {
  /** The long press has arrived; the microphone is still opening. */
  PRESSED(440),
  /** The microphone is open: speak now. */
  SPEAK(660, 990),
  /** The question is taken, Claude is thinking. */
  HEARD(1320),
  /** The conversation is over. */
  ENDED(660, 440);

  /** 16-bit mono samples, with silence in front: Bluetooth swallows the first moments of a sound. */
  fun samples(leadMs: Int): ShortArray {
    val lead = RATE * leadMs / 1000
    val note = RATE * NOTE_MS / 1000
    val out = ShortArray(lead + note * notes.size + RATE * TAIL_MS / 1000)
    notes.forEachIndexed { i, hz ->
      for (n in 0 until note) {
        // Soft edges, or every note begins and ends with a click.
        val edge = minOf(n, note - 1 - n).toDouble() / (RATE * EDGE_MS / 1000)
        val value = sin(2 * PI * hz * n / RATE) * minOf(1.0, edge) * LOUDNESS * Short.MAX_VALUE
        out[lead + i * note + n] = value.toInt().toShort()
      }
    }
    return out
  }

  /**
   * [throughCall]: the glasses' microphone is on, so sound reaches them only as call audio.
   * [device]: play exactly there. Returns at once.
   */
  fun play(throughCall: Boolean, device: AudioDeviceInfo? = null) {
    Thread {
          runCatching {
            val samples = samples(if (throughCall) 40 else 200)
            val track =
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(
                                if (throughCall) AudioAttributes.USAGE_VOICE_COMMUNICATION
                                else AudioAttributes.USAGE_MEDIA,
                            )
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(samples.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
            try {
              track.write(samples, 0, samples.size)
              if (device != null) track.setPreferredDevice(device)
              track.play()
              Thread.sleep(samples.size * 1000L / RATE + 300)
            } finally {
              track.release()
            }
          }
        }
        .start()
  }

  private companion object {
    const val RATE = 24000
    const val NOTE_MS = 90
    const val EDGE_MS = 8
    const val TAIL_MS = 40
    const val LOUDNESS = 0.35
  }
}
