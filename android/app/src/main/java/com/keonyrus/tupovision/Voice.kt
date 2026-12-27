package com.keonyrus.tupovision

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice as TtsVoice
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Speech recognition for one utterance at a time. All calls and callbacks are on the main thread,
 * which is what SpeechRecognizer requires.
 */
class Stt(private val context: Context, private val callbacks: Callbacks) {
  interface Callbacks {
    /** The microphone is open: whatever is said from now on is heard. */
    fun onReady()

    fun onSpeechStart()

    /** The sound has stopped; its words, if there were any, come a moment later. */
    fun onSpeechEnd()

    fun onPartial(text: String)

    fun onFinal(text: String)

    fun onError(code: Int)
  }

  private var recognizer: SpeechRecognizer? = null
  // False once the current utterance has been delivered or cancelled, so late callbacks are dropped.
  private var active = false

  fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

  fun start(languageTag: String) {
    val current =
        recognizer
            ?: SpeechRecognizer.createSpeechRecognizer(context).also {
              it.setRecognitionListener(listener)
              recognizer = it
            }
    val intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
          putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
          putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
          putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
          putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
          putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
          // A hint only; recognizers are free to ignore it.
          putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        }
    active = true
    current.startListening(intent)
  }

  fun cancel() {
    active = false
    recognizer?.cancel()
  }

  fun destroy() {
    active = false
    recognizer?.destroy()
    recognizer = null
  }

  private fun firstResult(bundle: Bundle?): String =
      bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

  private val listener =
      object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
          if (active) callbacks.onReady()
        }

        override fun onBeginningOfSpeech() {
          if (active) callbacks.onSpeechStart()
        }

        override fun onRmsChanged(rmsdB: Float) {}

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
          if (active) callbacks.onSpeechEnd()
        }

        override fun onError(error: Int) {
          if (!active) return
          active = false
          callbacks.onError(error)
        }

        override fun onResults(results: Bundle?) {
          if (!active) return
          active = false
          callbacks.onFinal(firstResult(results))
        }

        override fun onPartialResults(partialResults: Bundle?) {
          if (active) callbacks.onPartial(firstResult(partialResults))
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
      }
}

/** The phone's text-to-speech engine, fed sentence by sentence as the answer streams in. */
class Tts(
    context: Context,
    enginePackage: String?,
    private val onReady: (Boolean) -> Unit,
) {
  @Volatile
  var ready = false
    private set

  private var counter = 0
  private val engine: TextToSpeech

  private class Utterance {
    val started = CompletableDeferred<Boolean>()
    val done = CompletableDeferred<Boolean>()

    fun finish(ok: Boolean) {
      started.complete(ok)
      done.complete(ok)
    }
  }

  private val pending = ConcurrentHashMap<String, Utterance>()

  init {
    val listener =
        TextToSpeech.OnInitListener { status ->
          ready = status == TextToSpeech.SUCCESS
          onReady(ready)
        }
    engine =
        if (enginePackage.isNullOrBlank()) TextToSpeech(context.applicationContext, listener)
        else TextToSpeech(context.applicationContext, listener, enginePackage)
    engine.setOnUtteranceProgressListener(
        object : UtteranceProgressListener() {
          override fun onStart(id: String?) {
            pending[id.orEmpty()]?.started?.complete(true)
          }

          override fun onDone(id: String?) {
            pending[id.orEmpty()]?.finish(true)
          }

          @Deprecated("Deprecated in Java")
          override fun onError(id: String?) {
            pending[id.orEmpty()]?.finish(false)
          }

          override fun onError(id: String?, errorCode: Int) {
            pending[id.orEmpty()]?.finish(false)
          }

          // We stopped it ourselves, so it is not a failure.
          override fun onStop(id: String?, interrupted: Boolean) {
            pending[id.orEmpty()]?.finish(true)
          }
        },
    )
  }

  /** Installed text-to-speech engines: package to label. */
  val engines: List<Pair<String, String>>
    get() = runCatching { engine.engines.map { it.name to it.label } }.getOrDefault(emptyList())

  val defaultEngine: String
    get() = runCatching { engine.defaultEngine }.getOrNull().orEmpty()

  /** Voices of this engine for the language, installed ones only, best quality first. */
  fun voicesFor(languageTag: String): List<TtsVoice> {
    val language = Locale.forLanguageTag(languageTag).language
    return runCatching { engine.voices.orEmpty() }
        .getOrDefault(emptySet())
        .filter {
          it.locale.language == language &&
              TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }
        .sortedWith(compareByDescending<TtsVoice> { it.quality }.thenBy { it.name })
  }

  /** Returns false when the engine has no voice for this language. */
  fun configure(languageTag: String, throughCallAudio: Boolean, voiceName: String? = null): Boolean {
    val usage =
        if (throughCallAudio) AudioAttributes.USAGE_VOICE_COMMUNICATION
        else AudioAttributes.USAGE_MEDIA
    engine.setAudioAttributes(
        AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build(),
    )
    engine.setSpeechRate(1.1f)
    val result = engine.setLanguage(Locale.forLanguageTag(languageTag))
    // A chosen voice is set after the language, which would otherwise replace it.
    if (!voiceName.isNullOrBlank()) {
      runCatching { engine.voices.orEmpty().firstOrNull { it.name == voiceName } }
          .getOrNull()
          ?.let { engine.setVoice(it) }
    }
    return result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
  }

  /** A2DP experiment: call audio (HFP) or media audio (A2DP), same voice. */
  fun setCallAudio(throughCallAudio: Boolean) {
    engine.setAudioAttributes(
        AudioAttributes.Builder()
            .setUsage(
                if (throughCallAudio) AudioAttributes.USAGE_VOICE_COMMUNICATION
                else AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build(),
    )
  }

  fun speak(text: String) {
    counter += 1
    engine.speak(text, TextToSpeech.QUEUE_ADD, null, "utterance-$counter")
  }

  /**
   * Speaks and waits for the end. false means the engine is silent: it rejected the phrase (Android
   * unloaded it, the connection broke), did not start in time or reported an error.
   */
  suspend fun say(text: String): Boolean {
    counter += 1
    val id = "utterance-$counter"
    val utterance = Utterance()
    pending[id] = utterance
    try {
      if (engine.speak(text, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) return false
      if (withTimeoutOrNull(START_TIMEOUT_MS) { utterance.started.await() } != true) return false
      return withTimeoutOrNull(90_000) { utterance.done.await() } ?: true
    } finally {
      pending.remove(id)
    }
  }

  private companion object {
    const val START_TIMEOUT_MS = 6000L
  }

  val isSpeaking: Boolean
    get() = engine.isSpeaking

  fun stop() {
    engine.stop()
  }

  fun shutdown() {
    engine.stop()
    engine.shutdown()
  }
}

/**
 * Sends call-style audio to the glasses: their microphone only works over the Bluetooth hands-free
 * link, and while that link is up the answer plays through it too.
 */
object AudioRouter {
  private const val ROUTE_TIMEOUT_MS = 3000L
  private const val KEEP_ALIVE_RATE = 16000
  private const val ATTEMPTS = 2
  // Clearly not glasses: a watch, earbuds, a car or a TV can be a Bluetooth headset too.
  private val NOT_GLASSES = Regex("watch|band|buds|airpods|car|auto|tv", RegexOption.IGNORE_CASE)
  private val GLASSES = Regex("ray-?ban|meta|oakley|adventurer|fury|starfire", RegexOption.IGNORE_CASE)

  /** Bluetooth name of the glasses (the one the gesture listener watches). */
  @Volatile var glassesName: String = ""
  /** Why the last attempt to turn on the glasses' microphone failed. */
  var lastFailure = ""
    private set
  private var routed = false
  // Identity of the running keep-alive loop; a loop stops when it is no longer the current one.
  @Volatile private var keepAliveToken: Any? = null

  private var onHeadset = false

  val isRouted: Boolean
    get() = routed

  /**
   * Call-style audio for a live two-way conversation. Uses the glasses when [preferHeadset] is set
   * and they are connected, otherwise the phone's own microphone and loudspeaker. Call mode is
   * what switches on Android's echo cancellation, so it is set in both cases. Returns true when
   * the glasses carry the audio.
   */
  suspend fun enableCall(context: Context, preferHeadset: Boolean): Boolean {
    if (preferHeadset && enable(context)) return true
    if (routed) disable(context)
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    routed = true
    runCatching {
      audio.mode = AudioManager.MODE_IN_COMMUNICATION
      // Without this, call mode plays through the quiet earpiece.
      audio.availableCommunicationDevices
          .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
          ?.let { audio.setCommunicationDevice(it) }
    }
    startKeepAlive()
    return false
  }

  /** The glasses microphone as a recording device, or null when audio is on the phone. */
  fun inputDevice(context: Context): AudioDeviceInfo? {
    if (!onHeadset) return null
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    return runCatching {
          audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
          }
        }
        .getOrNull()
  }

  private fun same(a: AudioDeviceInfo?, b: AudioDeviceInfo) =
      a != null && a.type == b.type && nameOf(a) == nameOf(b)

  private fun nameOf(device: AudioDeviceInfo) = device.productName?.toString()?.trim().orEmpty()

  /** Finds the glasses among devices: by the configured name, otherwise by a similar one. */
  private fun pickGlasses(devices: List<AudioDeviceInfo>): AudioDeviceInfo? =
      devices.firstOrNull { glassesName.isNotEmpty() && nameOf(it).equals(glassesName.trim(), true) }
          ?: devices.firstOrNull { GLASSES.containsMatchIn(nameOf(it)) }
          ?: devices.firstOrNull { !NOT_GLASSES.containsMatchIn(nameOf(it)) }

  /** Which of the Bluetooth device names looks like glasses. */
  fun glassesAmong(names: List<String>): String? =
      names.firstOrNull { GLASSES.containsMatchIn(it) }
          ?: names.firstOrNull { !NOT_GLASSES.containsMatchIn(it) }
          ?: names.firstOrNull()

  private fun headset(audio: AudioManager): AudioDeviceInfo? =
      runCatching {
            pickGlasses(
                audio.availableCommunicationDevices.filter {
                  it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                      it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                },
            )
          }
          .getOrNull()

  /** The phone sees the glasses as a headset (so turning the microphone on is worth a try). */
  fun hasHeadset(context: Context): Boolean =
      headset(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager) != null

  private fun outputs(context: Context): List<AudioDeviceInfo> =
      runCatching {
            (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .toList()
          }
          .getOrDefault(emptyList())

  /** The glasses as a regular audio output (A2DP), or null. */
  fun glassesOutput(context: Context): AudioDeviceInfo? =
      pickGlasses(
          outputs(context).filter {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
          },
      )

  /** The phone's loudspeaker, for saying that the glasses are gone. */
  fun speaker(context: Context): AudioDeviceInfo? =
      outputs(context).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

  /** For metrics: which Bluetooth devices the phone sees. */
  fun describe(context: Context): String {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val bluetooth =
        setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
    val calls =
        runCatching { audio.availableCommunicationDevices.filter { it.type in bluetooth } }
            .getOrDefault(emptyList())
    val media = outputs(context).filter { it.type in bluetooth }
    fun list(devices: List<AudioDeviceInfo>) =
        devices.joinToString { nameOf(it) + "/" + routeName(it.type) }.ifEmpty { "none" }
    return "calls: " + list(calls) + "; media: " + list(media) + "; mode " + audio.mode
  }

  /**
   * Returns true when microphone and speaker are now on the glasses. Waits for the
   * glasses up to [waitMs] and tries twice: right after a Bluetooth reconnect Android often refuses.
   */
  suspend fun enable(context: Context, waitMs: Long = 0): Boolean {
    if (isOnHeadset(context)) return true
    if (routed) disable(context)
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    if (waitMs > 0) withTimeoutOrNull(waitMs) { while (headset(audio) == null) delay(100) }
    for (attempt in 1..ATTEMPTS) {
      val headset = headset(audio)
      if (headset == null) {
        lastFailure = "no headset"
        return false
      }
      if (connect(context, audio, headset)) return true
      if (attempt < ATTEMPTS) delay(400)
    }
    return false
  }

  private suspend fun connect(
      context: Context,
      audio: AudioManager,
      headset: AudioDeviceInfo,
  ): Boolean {
    routed = true
    val accepted =
        runCatching {
              audio.mode = AudioManager.MODE_IN_COMMUNICATION
              audio.setCommunicationDevice(headset)
            }
            .getOrDefault(false)
    startKeepAlive()
    val connected =
        accepted &&
            withTimeoutOrNull(ROUTE_TIMEOUT_MS) {
              while (!same(audio.communicationDevice, headset)) delay(100)
              true
            } == true
    if (!connected) {
      lastFailure = if (accepted) "timeout" else "rejected"
      disable(context)
    }
    onHeadset = connected
    return connected
  }

  /** The glasses hold the microphone over HFP (so the answer is narrowband too). */
  fun isOnHeadset(context: Context): Boolean {
    if (!routed || !onHeadset) return false
    // Our flag does not know that Bluetooth dropped, so ask the system.
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val type = runCatching { audio.communicationDevice?.type }.getOrNull()
    return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLE_HEADSET
  }

  /** The phone sees the glasses as an A2DP output (music plays through them). */
  fun hasA2dp(context: Context): Boolean {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    return runCatching {
          audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
          }
        }
        .getOrDefault(false)
  }

  /** Where media speech would go right now: A2DP, SCO, speaker… */
  fun mediaRoute(context: Context): Int? {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    return runCatching {
          if (android.os.Build.VERSION.SDK_INT >= 33) {
            val attrs =
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            audio.getAudioDevicesForAttributes(attrs).firstOrNull()?.type
          } else if (audio.communicationDevice == null &&
              audio.mode == AudioManager.MODE_NORMAL &&
              hasA2dp(context)) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
          } else {
            audio.communicationDevice?.type
          }
        }
        .getOrNull()
  }

  fun routeName(type: Int?): String =
      when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "A2DP"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "HFP/SCO"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
        null -> "?"
        else -> "type $type"
      }

  /**
   * A2DP experiment: releases the glasses' microphone (HFP) and waits up to [timeoutMs] for media to
   * move to A2DP. Returns (ms, route type). If it does not happen, we play to whatever there is.
   */
  suspend fun releaseForPlayback(context: Context, timeoutMs: Long = 1500): Pair<Long, Int?> {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val t0 = android.os.SystemClock.elapsedRealtime()
    keepAliveToken = null
    // Android 12+ (our minSdk): clearCommunicationDevice(); stopBluetoothSco() is not needed.
    runCatching { audio.clearCommunicationDevice() }
    runCatching { audio.mode = AudioManager.MODE_NORMAL }
    routed = false
    onHeadset = false
    withTimeoutOrNull(timeoutMs) {
      while (mediaRoute(context) != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) delay(20)
    }
    return (android.os.SystemClock.elapsedRealtime() - t0) to mediaRoute(context)
  }

  fun disable(context: Context) {
    if (!routed) return
    keepAliveToken = null
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    runCatching { audio.clearCommunicationDevice() }
    runCatching { audio.mode = AudioManager.MODE_NORMAL }
    routed = false
    onHeadset = false
  }

  /**
   * Android drops an app's call-audio route a few seconds after the app stops playing or recording
   * call audio itself. Recognition and speech run in system services, not in this process, so a
   * silent call-audio track keeps the route to the glasses open between sentences.
   */
  private fun startKeepAlive() {
    if (keepAliveToken != null) return
    val minSize =
        AudioTrack.getMinBufferSize(
            KEEP_ALIVE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
    if (minSize <= 0) return
    val track =
        try {
          AudioTrack.Builder()
              .setAudioAttributes(
                  AudioAttributes.Builder()
                      .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                      .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                      .build(),
              )
              .setAudioFormat(
                  AudioFormat.Builder()
                      .setSampleRate(KEEP_ALIVE_RATE)
                      .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                      .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                      .build(),
              )
              .setBufferSizeInBytes(minSize * 2)
              .setTransferMode(AudioTrack.MODE_STREAM)
              .build()
        } catch (e: Exception) {
          return
        }
    if (track.state != AudioTrack.STATE_INITIALIZED) {
      track.release()
      return
    }
    val token = Any()
    keepAliveToken = token
    Thread(
            {
              // 20 ms of silence per write; the blocking write paces the loop.
              val silence = ByteArray(KEEP_ALIVE_RATE / 50 * 2)
              try {
                track.play()
                while (keepAliveToken === token) {
                  if (track.write(silence, 0, silence.size) < 0) break
                }
              } catch (e: Exception) {
                // The track died with the route; the next enable() starts a new one.
              } finally {
                if (keepAliveToken === token) keepAliveToken = null
                runCatching { track.stop() }
                track.release()
              }
            },
            "call-audio-keepalive",
        )
        .apply { isDaemon = true }
        .start()
  }
}

/** Cuts a stream of text into sentences so speech can start before the answer is complete. */
class SentenceChunker {
  private val buffer = StringBuilder()

  fun push(delta: String): List<String> {
    buffer.append(delta)
    val sentences = ArrayList<String>()
    while (true) {
      val cut = boundary()
      if (cut < 0) break
      val sentence = buffer.substring(0, cut).trim()
      buffer.delete(0, cut)
      if (sentence.isNotEmpty()) sentences.add(sentence)
    }
    return sentences
  }

  fun flush(): String? {
    val rest = buffer.toString().trim()
    buffer.setLength(0)
    return rest.ifEmpty { null }
  }

  /** Index just past the first sentence end, or -1. "3.5" and very short fragments do not split. */
  private fun boundary(): Int {
    for (i in buffer.indices) {
      val ch = buffer[i]
      val end =
          ch == '\n' ||
              ((ch == '.' || ch == '!' || ch == '?' || ch == '…') &&
                  i + 1 < buffer.length &&
                  buffer[i + 1].isWhitespace())
      if (end && i + 1 >= MIN_SENTENCE) return i + 1
    }
    return -1
  }

  private companion object {
    const val MIN_SENTENCE = 12
  }
}
