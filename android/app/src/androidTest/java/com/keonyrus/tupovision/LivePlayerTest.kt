package com.keonyrus.tupovision

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The streaming player on a real AudioTrack: timing, short phrases, breaks and interruptions. */
@RunWith(AndroidJUnit4::class)
class LivePlayerTest {
  private val rate = 24000

  private fun tone(ms: Int): ByteArray {
    val out = ByteBuffer.allocate(rate * ms / 1000 * 2).order(ByteOrder.LITTLE_ENDIAN)
    repeat(rate * ms / 1000) { out.putShort((sin(2 * PI * 440 * it / rate) * 8000).toInt().toShort()) }
    return out.array()
  }

  /** Arrives in pieces of an odd size, [speed] times faster than it plays. */
  private fun arriving(data: ByteArray, speed: Double, ok: Boolean = true): LiveAudio.Stream {
    val audio = LiveAudio.Stream(rate, "test")
    thread {
      for (at in data.indices step 4801) {
        val piece = data.copyOfRange(at, minOf(at + 4801, data.size))
        audio.write(piece, piece.size)
        Thread.sleep((100 / speed).toLong())
      }
      audio.end(ok)
    }
    return audio
  }

  private fun play(audio: LiveAudio, during: suspend (LivePlayer) -> Unit = {}): Pair<Boolean, Long> =
      runBlocking {
        withContext(Dispatchers.Main) {
          val player = LivePlayer()
          val started = SystemClock.elapsedRealtime()
          launch { during(player) }
          val ok = player.play(audio, throughCallAudio = false)
          ok to SystemClock.elapsedRealtime() - started
        }
      }

  @Test
  fun oddPiecesKeepEverySample() {
    val data = tone(500)
    val audio = LiveAudio.Stream(rate, "test")
    var at = 0
    for (size in listOf(1, 1, 3, 4801, 2, 0, 7).asSequence() + generateSequence { 999 }) {
      val piece = data.copyOfRange(at, minOf(at + size, data.size))
      audio.write(piece, piece.size)
      at += piece.size
      if (at == data.size) break
    }
    audio.end(true)
    val out = ByteArrayOutputStream()
    while (true) out.write(audio.take(0) ?: break)
    assertArrayEquals(data, out.toByteArray())
    assertTrue(audio.drained)
  }

  @Test
  fun cuesAreShortDifferentAndClean() {
    val all = Cue.entries.map { it.samples(0) }
    assertTrue(all.all { it.size in 2000..24000 * 3 / 10 })
    assertTrue(all.map { it.toList() }.distinct().size == Cue.entries.size)
    for (s in all) {
      assertTrue("no click at the edges", s.first().toInt() == 0 && s.last().toInt() == 0)
      assertTrue("audible, not clipped", s.maxOf { it.toInt() } in 9000..13000)
    }
    assertTrue(Cue.SPEAK.samples(200).size - Cue.SPEAK.samples(0).size == 4800)
    Cue.entries.forEach { it.play(throughCall = false) }
    Thread.sleep(800)
  }

  @Test
  fun silenceInFrontOfAWav() {
    val pcm = tone(500)
    val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    head.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray()).putInt(16)
    head.putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
    head.put("data".toByteArray()).putInt(pcm.size)
    val longer = LiveAudio.Whole(head.array() + pcm, "test").after(400)
    assertTrue(longer.bytes.size == 44 + 19200 + pcm.size)
    assertArrayEquals(pcm, longer.bytes.copyOfRange(44 + 19200, longer.bytes.size))
    val (ok, ms) = play(longer)
    assertTrue("played", ok)
    assertTrue("took $ms ms", ms in 800..3000)
    val mp3 = LiveAudio.Whole(ByteArray(100), "test")
    assertTrue(mp3.after(400) === mp3)
  }

  @Test
  fun playsWhileStillArriving() {
    val (ok, ms) = play(arriving(tone(3000), speed = 2.0))
    assertTrue("played", ok)
    assertTrue("took $ms ms", ms in 2700..4500)
  }

  @Test
  fun playsPhraseShorterThanTheBuffer() {
    val (ok, ms) = play(arriving(tone(60), speed = 10.0))
    assertTrue("played", ok)
    assertTrue("took $ms ms", ms < 1500)
  }

  @Test
  fun survivesSlowNetwork() {
    val (ok, _) = play(arriving(tone(1500), speed = 0.6))
    assertTrue(ok)
  }

  @Test
  fun brokenStreamIsNotSaid() {
    val (ok, _) = play(arriving(tone(800), speed = 4.0, ok = false))
    assertFalse(ok)
  }

  @Test
  fun stopCutsAtOnce() {
    val (ok, ms) =
        play(arriving(tone(5000), speed = 5.0)) {
          delay(700)
          it.stop()
        }
    assertFalse(ok)
    assertTrue("took $ms ms", ms < 1100)
  }

  @Test
  fun cancellingCutsAtOnce() = runBlocking {
    withContext(Dispatchers.Main) {
      val job = launch { LivePlayer().play(arriving(tone(5000), speed = 5.0), false) }
      delay(700)
      val at = SystemClock.elapsedRealtime()
      job.cancel()
      job.join()
      assertTrue(SystemClock.elapsedRealtime() - at < 400)
    }
  }
}
