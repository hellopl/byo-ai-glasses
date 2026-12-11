package com.keonyrus.tupovision

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.MediaDataSource
import android.media.MediaPlayer
import kotlinx.coroutines.CompletableDeferred

/**
 * Plays the natural voice: wav from Silero or mp3 from Gemini TTS, both through our server.
 * Calls and callbacks are on the main thread. If anything goes wrong, [play] returns false and
 * the phone's own speech engine says the phrase.
 */
class LivePlayer {
  private var player: MediaPlayer? = null
  private var done: CompletableDeferred<Boolean>? = null

  /**
   * Plays [audio] to the end. [throughCallAudio]: as call audio (the glasses' mic is on), otherwise
   * as assistant audio. [device]: play exactly there (with several Bluetooth devices Android may
   * pick one that is not the glasses). Cancelling the coroutine or [stop] cuts the sound off.
   */
  suspend fun play(
      audio: ByteArray,
      throughCallAudio: Boolean,
      device: AudioDeviceInfo? = null,
  ): Boolean {
    stop()
    val finished = CompletableDeferred<Boolean>()
    val mp = MediaPlayer()
    player = mp
    done = finished
    try {
      mp.setAudioAttributes(
          AudioAttributes.Builder()
              .setUsage(
                  if (throughCallAudio) AudioAttributes.USAGE_VOICE_COMMUNICATION
                  else AudioAttributes.USAGE_MEDIA)
              .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
              .build())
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

  fun stop() {
    val mp = player ?: return
    player = null
    runCatching { mp.stop() }
    done?.complete(false)
    done = null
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
