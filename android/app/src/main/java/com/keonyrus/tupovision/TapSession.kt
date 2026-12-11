package com.keonyrus.tupovision

import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent

/**
 * Receives the short tap on the temple while a conversation runs. For the glasses a tap is
 * "play/pause", and Android hands it to the app that played sound last and owns a media session:
 * without one of our own the tap would start the music app.
 */
object TapSession {
  private const val ACTIONS =
      PlaybackState.ACTION_PLAY or
          PlaybackState.ACTION_PAUSE or
          PlaybackState.ACTION_PLAY_PAUSE or
          PlaybackState.ACTION_STOP
  private var session: MediaSession? = null
  private var playing: Boolean? = null

  /** Call on the main thread. */
  fun start(context: Context) {
    if (session != null) return
    session =
        MediaSession(context, "ClaudeGlasses").apply {
          setCallback(callback, Handler(Looper.getMainLooper()))
          isActive = true
        }
    playing = null
    setPlaying(false)
  }

  /** Whether the glasses should consider that something is playing (Claude thinks or speaks). */
  fun setPlaying(value: Boolean) {
    val current = session ?: return
    if (playing == value) return
    playing = value
    val state = if (value) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
    current.setPlaybackState(
        PlaybackState.Builder()
            .setActions(ACTIONS)
            .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build(),
    )
  }

  fun stop() {
    val current = session ?: return
    session = null
    current.isActive = false
    current.release()
  }

  private val callback =
      object : MediaSession.Callback() {
        override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
          val event =
              if (Build.VERSION.SDK_INT >= 33) {
                mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
              } else {
                @Suppress("DEPRECATION") mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
              }
          if (event != null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            Engine.onGlassesTap(KeyEvent.keyCodeToString(event.keyCode).removePrefix("KEYCODE_MEDIA_").lowercase())
          }
          return true
        }

        override fun onPlay() = Engine.onGlassesTap("play")

        override fun onPause() = Engine.onGlassesTap("pause")

        override fun onStop() = Engine.onGlassesTap("stop")
      }
}
