package com.keonyrus.tupovision

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Audio of one phrase from the server. [engine]: what made it (silero, grok, gemini), for the log. */
sealed interface LiveAudio {
  val engine: String

  /** A complete file: wav or mp3. */
  class Whole(val bytes: ByteArray, override val engine: String) : LiveAudio {
    /**
     * The same with [ms] of silence in front: Bluetooth that was asleep swallows the first moments
     * of a sound. Only for the plain wav of our server; anything else comes back as it is.
     */
    fun after(ms: Int): Whole {
      val wav = bytes.size > WAV_HEADER && String(bytes, 0, 4) == "RIFF" && String(bytes, 36, 4) == "data"
      if (!wav) return this
      val head = ByteBuffer.wrap(bytes.copyOf(WAV_HEADER)).order(ByteOrder.LITTLE_ENDIAN)
      val silence = head.getInt(28) / 1000 * ms / 2 * 2 // bytes per second, whole samples
      head.putInt(4, head.getInt(4) + silence)
      head.putInt(40, head.getInt(40) + silence)
      return Whole(head.array() + ByteArray(silence) + bytes.copyOfRange(WAV_HEADER, bytes.size), engine)
    }

    private companion object {
      const val WAV_HEADER = 44
    }
  }

  /** Raw 16-bit mono samples that are still arriving; written by the network, read by the player. */
  class Stream(val rate: Int, override val engine: String) : LiveAudio {
    private val pieces = LinkedBlockingQueue<ByteArray>()

    @Volatile
    var complete = false
      private set

    @Volatile
    private var ended = false

    /** An odd byte left from the last network piece: a sample must not be torn in two. */
    private var half: Byte? = null

    fun write(data: ByteArray, size: Int) {
      val before = half
      val total = size + if (before == null) 0 else 1
      val even = ByteArray(total and 1.inv())
      var at = 0
      if (before != null && even.isNotEmpty()) even[at++] = before
      System.arraycopy(data, 0, even, at, even.size - at)
      half = if (total % 2 == 0) null else if (size > 0) data[size - 1] else before
      if (even.isNotEmpty()) pieces.add(even)
    }

    /** No more audio. [ok] is false when the connection broke before the end of the phrase. */
    fun end(ok: Boolean) {
      complete = ok
      ended = true
    }

    /** The next piece, or null if none has arrived within [waitMs]. */
    fun take(waitMs: Long): ByteArray? = pieces.poll(waitMs, TimeUnit.MILLISECONDS)

    /** Everything was written and taken. */
    val drained: Boolean
      get() = ended && pieces.isEmpty()
  }
}

/**
 * Plays the natural voice from our server. A stream starts sounding with its first piece, a file
 * plays through MediaPlayer. Calls are on the main thread. If anything goes wrong, [play] returns
 * false and the phone's own speech engine says the phrase.
 */
class LivePlayer {
  private var player: MediaPlayer? = null
  private var done: CompletableDeferred<Boolean>? = null

  /** The stream being played; another value means that this playback was stopped. */
  @Volatile private var current: LiveAudio.Stream? = null

  /** How much sound was still on its way to the ears when the last [play] returned. */
  @Volatile
  var tailMs = 0L
    private set

  /**
   * Plays [audio] to the end. [throughCallAudio]: as call audio (the glasses' mic is on), otherwise
   * as media. [device]: play exactly there (with several Bluetooth devices Android may pick one
   * that is not the glasses). Cancelling the coroutine or [stop] cuts the sound off.
   */
  suspend fun play(
      audio: LiveAudio,
      throughCallAudio: Boolean,
      device: AudioDeviceInfo? = null,
  ): Boolean {
    stop()
    tailMs = 0
    val attributes =
        AudioAttributes.Builder()
            .setUsage(
                if (throughCallAudio) AudioAttributes.USAGE_VOICE_COMMUNICATION
                else AudioAttributes.USAGE_MEDIA,
            )
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    return when (audio) {
      is LiveAudio.Whole -> playFile(audio.bytes, attributes, device)
      is LiveAudio.Stream -> {
        current = audio
        try {
          withContext(Dispatchers.IO) {
            StreamPlayback(audio) { current === audio && isActive }.run(attributes, device)
          }
        } finally {
          if (current === audio) current = null
        }
      }
    }
  }

  fun stop() {
    current = null
    val mp = player ?: return
    player = null
    runCatching { mp.stop() }
    done?.complete(false)
    done = null
  }

  private fun open(rate: Int, attributes: AudioAttributes): AudioTrack {
    val minSize =
        AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val track =
        AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minSize, rate)) // half a second
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    // Start with 100 ms in the buffer; by default it waits until the whole buffer is full.
    track.setStartThresholdInFrames(rate / 10)
    return track
  }

  /** One stream on one track. Runs in the background; [wanted] turns false when it is interrupted. */
  private inner class StreamPlayback(
      private val audio: LiveAudio.Stream,
      private val wanted: () -> Boolean,
  ) {
    private lateinit var track: AudioTrack
    private var written = 0L // samples

    fun run(attributes: AudioAttributes, device: AudioDeviceInfo?): Boolean {
      track =
          try {
            open(audio.rate, attributes)
          } catch (e: UnsupportedOperationException) {
            return false
          } catch (e: IllegalArgumentException) {
            return false
          }
      try {
        if (device != null) track.setPreferredDevice(device)
        track.play()
        return feed() && awaitEnd()
      } catch (e: IllegalStateException) {
        return false
      } finally {
        if (!wanted()) runCatching { track.pause(); track.flush() }
        track.release()
      }
    }

    /** Moves the stream into the track. False: interrupted, the connection broke or the track died. */
    private fun feed(): Boolean {
      while (wanted()) {
        val piece = audio.take(20)
        if (piece != null) {
          if (!push(piece)) return false
          written += piece.size / 2
        } else if (audio.drained) {
          return audio.complete && written > 0
        }
      }
      return false
    }

    /** Writes do not block, so an interruption is noticed within 10 ms. */
    private fun push(data: ByteArray): Boolean {
      var offset = 0
      while (offset < data.size) {
        if (!wanted()) return false
        val n = track.write(data, offset, data.size - offset, AudioTrack.WRITE_NON_BLOCKING)
        if (n < 0) return false
        if (n == 0) Thread.sleep(10) else offset += n
      }
      return true
    }

    /**
     * Waits until every sample has left the buffer. Silence is added so that a phrase shorter than
     * the start threshold plays too. No AudioTrack.stop() here: it resets the position we watch.
     */
    private fun awaitEnd(): Boolean {
      if (!push(ByteArray(audio.rate / 5 * 2))) return false
      val left = (written - position()) * 1000 / audio.rate
      val deadline = SystemClock.elapsedRealtime() + left + 2000
      while (position() < written) {
        if (!wanted()) return false
        // The clock stands still, the output is gone: the phrase cannot be counted as said.
        if (SystemClock.elapsedRealtime() > deadline) return false
        Thread.sleep(10)
      }
      tailMs = tail()
      return true
    }

    private fun position(): Long = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL

    /** Bluetooth plays what it was given with a delay; the timestamp tells how far behind it is. */
    private fun tail(): Long {
      val at = AudioTimestamp()
      if (!track.getTimestamp(at)) return 0
      val heard = at.framePosition + (System.nanoTime() - at.nanoTime) * audio.rate / 1_000_000_000L
      return ((written - heard) * 1000 / audio.rate).coerceIn(0, 600)
    }
  }

  private suspend fun playFile(
      audio: ByteArray,
      attributes: AudioAttributes,
      device: AudioDeviceInfo?,
  ): Boolean {
    val finished = CompletableDeferred<Boolean>()
    val mp = MediaPlayer()
    player = mp
    done = finished
    try {
      mp.setAudioAttributes(attributes)
      mp.setDataSource(BytesSource(audio))
      mp.setOnPreparedListener {
        if (device != null) runCatching { it.setPreferredDevice(device) }
        it.start()
      }
      mp.setOnCompletionListener { finished.complete(true) }
      mp.setOnErrorListener { _, _, _ ->
        finished.complete(false)
        true
      }
      mp.prepareAsync()
      return finished.await()
    } catch (e: IllegalStateException) {
      return false
    } catch (e: java.io.IOException) {
      return false
    } catch (e: IllegalArgumentException) {
      return false
    } finally {
      if (player === mp) {
        player = null
        done = null
      }
      runCatching { mp.release() }
    }
  }

  private class BytesSource(private val data: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
      if (position >= data.size) return -1
      val n = minOf(size.toLong(), data.size - position).toInt()
      System.arraycopy(data, position.toInt(), buffer, offset, n)
      return n
    }

    override fun getSize(): Long = data.size.toLong()

    override fun close() {}
  }
}
