package com.keonyrus.tupovision

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.removeCamera
import com.meta.wearable.dat.camera.photo.types.PhotoQuality
import com.meta.wearable.dat.camera.photo.types.PhotoResolution
import com.meta.wearable.dat.camera.photo.types.PhotoState
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.selectors.DeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.core.types.ChargingState
import com.meta.wearable.dat.core.types.Device
import com.meta.wearable.dat.core.types.DeviceCompatibility
import com.meta.wearable.dat.core.types.DeviceIdentifier
import com.meta.wearable.dat.core.types.DonState
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

const val DEFAULT_MODEL = "gpt-6.1-sol"

/** Shown until the account's own list is read from the API. */
val FALLBACK_MODELS: List<String> = listOf("gpt-6.1-sol", "gpt-6-sol", "gpt-6-luna")

enum class Phase(val label: String) {
  IDLE("Stopped"),
  CONNECTING("Connecting"),
  LISTENING("Listening"),
  THINKING("Thinking"),
  SPEAKING("Speaking"),
  PAUSED("Paused"),
}

data class UiState(
    val metaInstalled: Boolean = false,
    val permissionsGranted: Boolean = false,
    val registration: String = "—",
    val registered: Boolean = false,
    val deviceCount: Int = 0,
    val hasActiveDevice: Boolean = false,
    val signedIn: Boolean = false,
    val loginInProgress: Boolean = false,
    val running: Boolean = false,
    val phase: Phase = Phase.IDLE,
    val sessionState: String = "—",
    val streamState: String = "—",
    val frameInfo: String = "—",
    val partial: String = "",
    val question: String = "",
    val answer: String = "",
    val latencyMs: Long? = null,
    /** A2DP debug line: "A2DP in 240 ms · microphone in 600 ms". */
    val routeDebug: String = "",
    /** What voiced the last answer and how soon: "silero, 0.9 s". Empty: the phone. */
    val voiceDebug: String = "",
    val frame: Bitmap? = null,
    val error: String? = null,
    val model: String = DEFAULT_MODEL,
    val models: List<String> = FALLBACK_MODELS,
    val glassesMic: Boolean = true,
    val photoMode: Boolean = false,
    val wakeWord: String = "",
    /** Glasses battery in percent from the SDK; null until the glasses report it. */
    val glassesBattery: Int? = null,
    val glassesCharging: Boolean = false,
    /** Set when the glasses refuse to work until something is updated in Meta AI. */
    val glassesUpdate: GlassesUpdate? = null,
    /** A newer version of this app is out. */
    val appUpdate: AppUpdate? = null,
    /** The user asked for a check: "checking", "up to date"; empty otherwise. */
    val updateStatus: String = "",
    /** Text-to-speech engine package; empty means the phone's default. */
    val ttsEngine: String = "",
    /** Voice name in that engine; empty means the engine's default for the language. */
    val ttsVoice: String = "",
    val ttsEngines: List<Pair<String, String>> = emptyList(),
    val ttsVoices: List<Pair<String, String>> = emptyList(),
    /** Conversation language tag; empty means the language of the phone. */
    val language: String = "",
    /** True: live voice through Gemini Live. False: ChatGPT plan with on-phone speech. */
    val liveMode: Boolean = false,
    /** ai-glasses: off live mode, ask Claude on our server instead of ChatGPT. */
    val claudeMode: Boolean = true,
    val serverUrl: String = ClaudeServer.DEFAULT_URL,
    val serverTokenSet: Boolean = false,
    /** Result of the last server connection check. */
    val serverStatus: String = "",
    /** Claude: stop the conversation after 20 s without questions (saves the glasses battery). */
    val autoStop: Boolean = true,
    /** Claude: go on listening for a moment after the question, in case the user has not finished. */
    val continuePhrase: Boolean = true,
    /** Claude: open the glasses session only for a photo, not for the whole conversation. */
    val sessionOnDemand: Boolean = true,
    /** Claude: answers voiced through the server (Silero, Grok or Gemini TTS); the phone voice on any failure. */
    val liveVoice: Boolean = true,
    /** Server voice id (see [ClaudeServer.VOICES]). */
    val geminiVoice: String = ClaudeServer.DEFAULT_GEMINI_VOICE,
    /** Standby: the music app is only a trigger, so a start counts even with the phone unlocked. */
    val triggerOnly: Boolean = true,
    val geminiKeySet: Boolean = false,
    val bargeIn: Boolean = true,
    /** Experiment: release the glasses' mic before answering, so sound goes over A2DP, not HFP. */
    val a2dpReply: Boolean = true,
    /** A gesture on the glasses starts and stops the conversation. Not kept across restarts. */
    val standby: Boolean = false,
    val standbyAudio: String = "",
    /** Whether the user has granted the access needed to watch other apps' media sessions. */
    val mediaAccess: Boolean = false,
    val triggerPackage: String = MediaWatch.DEFAULT_TRIGGER,
    val log: List<String> = emptyList(),
)

/**
 * The whole assistant: glasses session and camera, the listen → ask → speak loop, and the state the
 * screen shows. It outlives the activity so the conversation continues with the screen off.
 * Everything here runs on the main thread unless a block says otherwise.
 */
object Engine {
  private const val TAG = "TupoVision"
  private const val PREFS = "settings"
  private const val META_AI_PACKAGE = "com.facebook.stella"
  private const val MAX_HISTORY = 6
  private const val MAX_LOG = 200
  private const val HOME_RETRY_MS = 5000L // the server does not answer: how soon to ask again
  private const val HOME_RETRY_MAX_MS = 5 * 60_000L
  private const val HOME_VOICE_MS = 7000 // the server drops a phrase after 12 s
  private const val HOME_AWAKE_MS = 60_000L
  private const val HOME_LEAD_MS = 400
  private const val UPDATE_CHECK_MS = 30 * 60_000L
  private const val PHOTO_TIMEOUT_MS = 3000L
  private const val STREAM_WAIT_MS = 10_000L
  private const val FILLER_AFTER_MS = 3500L
  private const val CONTINUE_MS = 1500L // how long to wait for the user to go on
  private const val CONTINUE_SPEECH_MS = 1500L // longer if someone is speaking but no words are out yet
  private const val CONTINUE_WORDS_MS = 600L // the sound has stopped: how long its words may take
  private const val TAP_SETTLE_MS = 2500L
  private const val CONTINUE_TEXT_MS = 10_000L // and for the end of what they add
  private const val CONTINUE_MAX = 4
  private const val PRESS_GRACE_MS = 1500L // a press this soon after an answer was meant for the answer
  private const val AUTO_STOP_MS = 20_000L // silence before the first question
  // Silence after an answer. Listening costs the glasses ~0.8 %/min over just wearing them (metrics of
  // 9–12.12); the cost: about one follow-up in seven comes too late and needs a new press.
  private const val AUTO_STOP_AFTER_ANSWER_MS = 10_000L
  private const val CAMERA_WAIT_MS = 6000L // camera start and the first frame
  private const val CAMERA_SETTLE_MS = 600L // a couple of frames for the exposure to settle
  private const val PHOTO_ON_DEMAND_MS = 8000L // standalone photo: start, capture, transfer
  private const val SESSION_WAIT_MS = 6000L // on-demand session: opened for a photo
  private const val LINK_WAIT_MS = 5000L // the glasses link dropped: wait for it to come back
  private const val CHARGING_SETTLE_MS = 10_000L // a charging change shorter than this is a top-up pulse
  // Natural voice: the first phrase cannot take longer or there is silence; the rest is prepared
  // while the first one plays. If one part is missing, the phone says it and the next is natural again.
  private const val LIVE_FIRST_MS = 10_000
  private const val LIVE_REST_MS = 20_000
  private const val LIVE_PART_CHARS = 200 // one part of a long answer: takes 1–3 s to prepare
  private const val LIVE_FIRST_CHARS = 40 // the first part is short, to start sooner
  private const val GEMINI_FIRST_CHARS = 140 // Gemini's daily limit: a short answer takes one request
  private const val MIC_RETRIES = 2
  private const val MIC_WAIT_MS = 3000L // the glasses are reconnecting: wait for their mic
  private const val RECLAIM_PAUSE_MS = 8000L // between attempts to get the glasses' mic back
  // Direct requests only, otherwise Claude asks for the camera ("look in the calendar" is not one).
  private val CAMERA_WORDS =
      listOf(
          "сфотк", "сфотограф", "сделай фото", "сделай снимок", "фото сделай", "что я вижу",
          "ты видишь", "на что я смотрю", "перед мной", "передо мной", "включи камеру", "с камеры",
          "прочитай это", "прочти это", "take a photo", "take a picture", "what do i see",
          "what am i looking at",
      )
  private const val GEMINI_KEY = "gemini_api_key"
  private const val SERVER_TOKEN = "server_token"
  // Lighter than the per-question frame: one of these goes up every second.
  private const val LIVE_JPEG_QUALITY = 65

  val REQUIRED_PERMISSIONS: Array<String> =
      arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.RECORD_AUDIO)

  private lateinit var app: Application
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val _state = MutableStateFlow(UiState())
  val state: StateFlow<UiState> = _state.asStateFlow()

  private val logLines = ArrayDeque<String>()
  private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)

  // Glasses
  private var wearablesReady = false
  private val selector: DeviceSelector by lazy { AutoDeviceSelector() }
  private var session: DeviceSession? = null
  private var camera: Camera? = null
  private var stream: Stream? = null
  private val sessionJobs = ArrayList<Job>()
  private var sessionStarted = false
  private var streaming = false
  private var serviceStarted = false
  // Claude: camera on demand, the capture coroutines.
  private val cameraJobs = ArrayList<Job>()

  // Voice
  private var stt: Stt? = null
  private var tts: Tts? = null
  private var voiceActive = false
  private var turnJob: Job? = null
  // Claude thinks or speaks: a press interrupts. Afterwards the glasses' mic is being taken back.
  private var answering = false
  private var returning = false
  private var answeredAt = 0L
  // The user interrupted the last answer: Claude is told with the next question.
  private var cutNext = false
  // Waiting for the user to go on with the question.
  private var followUp: FollowUp? = null
  private var errorStreak = 0
  private val history = ArrayDeque<Turn>()
  // Claude: auto-stop after silence, like Meta AI: call, ask, let go.
  private var lastActivityAt = 0L
  private var autoStopJob: Job? = null
  // Claude: subscriptions to the on-demand session while it is open for photos.
  private val photoSessionJobs = ArrayList<Job>()
  // Natural voice (through the server).
  private var livePlayer: LivePlayer? = null
  private val liveCache = HashMap<String, LiveAudio>()
  // Microphone refusals during the conversation and why it ended (for metrics).
  private var micRetries = 0
  private var endReason = ""
  // Glasses went missing: was it announced, when to retry the mic, number of the current listen.
  private var glassesNoticeGiven = false
  private var nextReclaimAt = 0L
  private var listenEpoch = 0
  // Why the last photo failed (for the answer and metrics).
  private var cameraWhy = ""
  /** SDK code of that failure; empty when there was none. */
  private var cameraCode = ""
  // Grows on every speech stop: a phrase in progress sees it was interrupted and skips the fallback voice.
  private var speechGen = 0
  private var callAudio = false
  // A2DP experiment: the switch made for the answer (null: not switched).
  private var mediaSwitch: kotlinx.coroutines.Deferred<Unit>? = null

  // Live voice
  private var live: GeminiLive? = null
  private var liveHandle: String? = null
  // 0: full setup resuming the last session, 1: full setup from scratch, 2: bare minimum.
  private var liveAttempt = 0
  private var liveDrops = 0
  private var liveTurnDone = true

  // ---- setup ----

  fun attach(application: Application) {
    app = application
    val prefs = prefs()
    keepBuiltInServer(prefs)
    MediaWatch.repair(app)
    ClaudeServer.token = SecureStore.get(app, SERVER_TOKEN).orEmpty()
    update {
      it.copy(
          signedIn = ChatGptAuth.isSignedIn(app),
          model = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL,
          glassesMic = prefs.getBoolean("glasses_mic", true),
          photoMode = prefs.getBoolean("photo_mode", false),
          wakeWord = prefs.getString("wake_word", "") ?: "",
          ttsEngine = prefs.getString("tts_engine", "") ?: "",
          ttsVoice = prefs.getString("tts_voice", "") ?: "",
          language = prefs.getString("language", "") ?: "",
          geminiKeySet = SecureStore.get(app, GEMINI_KEY) != null,
          serverTokenSet = ClaudeServer.token.isNotEmpty(),
          liveMode = prefs.getBoolean("live_mode", false),
          claudeMode = prefs.getBoolean("claude_mode", true),
          serverUrl = prefs.getString("server_url", null) ?: ClaudeServer.DEFAULT_URL,
          autoStop = prefs.getBoolean("auto_stop", true),
          continuePhrase = prefs.getBoolean("continue_phrase", true),
          sessionOnDemand = prefs.getBoolean("session_on_demand", true),
          liveVoice = prefs.getBoolean("live_voice", true),
          geminiVoice =
              prefs.getString("live_voice_id", null) ?: ClaudeServer.DEFAULT_GEMINI_VOICE,
          triggerOnly = prefs.getBoolean("trigger_only", true),
          bargeIn = prefs.getBoolean("barge_in", true),
          a2dpReply = prefs.getBoolean("a2dp_reply", true),
          triggerPackage =
              prefs.getString("trigger_package", null) ?: MediaWatch.DEFAULT_TRIGGER,
      )
    }
    MediaWatch.triggerOnly = _state.value.triggerOnly
    AudioRouter.glassesName = prefs.getString("standby_audio", null).orEmpty()
    ensureTts()
    // Shows whether Android restarted the app in the background (the mic may be blocked after that).
    metric("app_start", mapOf("version" to versionName()))
    refreshEnvironment()
    if (_state.value.signedIn) refreshModels()
  }

  fun versionName(): String =
      runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }
          .getOrNull() ?: "?"

  /** Re-reads what can change while the app is in the background: installs and permissions. */
  fun refreshEnvironment() {
    val metaInstalled =
        runCatching { app.packageManager.getPackageInfo(META_AI_PACKAGE, 0) }.isSuccess
    val granted =
        REQUIRED_PERMISSIONS.all {
          app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    update {
      it.copy(
          metaInstalled = metaInstalled,
          permissionsGranted = granted,
          mediaAccess = MediaWatch.hasAccess(app),
      )
    }
    if (granted) ensureWearables()
    refreshVoices()
    restoreStandby()
    checkForUpdate()
    // The service has no microphone (started from the background), but now the app is on screen.
    if (serviceStarted && KeepAliveService.micDenied) {
      runCatching { KeepAliveService.start(app) }
          .onFailure { log("Microphone for the background service: ${it.message}") }
    }
  }

  /**
   * Standby is remembered: after an app update or restart it comes back on its own (quietly — the
   * glasses need not be connected, standby follows the saved audio device).
   */
  private fun restoreStandby() {
    val s = _state.value
    if (s.standby || s.running || !wearablesReady || !s.mediaAccess) return
    if (!prefs().getBoolean("standby", false)) return
    setStandby(true, quiet = true)
  }

  /** The SDK may only be touched after Bluetooth permission is granted. */
  private fun ensureWearables() {
    if (wearablesReady) return
    wearablesReady = true
    Wearables.initialize(app).onFailure { error, _ ->
      log("Glasses SDK failed to start: ${error.description}")
    }
    scope.launch {
      Wearables.registrationState.collect { value ->
        update {
          it.copy(
              registration = value.toString(),
              registered = value == RegistrationState.REGISTERED,
          )
        }
      }
    }
    scope.launch {
      Wearables.devices.collect { devices ->
        update { it.copy(deviceCount = devices.size) }
        devices.forEach { watchDevice(it) }
      }
    }
    scope.launch {
      selector.activeDeviceFlow().collect { device ->
        update { it.copy(hasActiveDevice = device != null) }
      }
    }
  }

  // ---- battery metrics ----

  private val deviceWatchers = mutableMapOf<DeviceIdentifier, Job>()
  private var lastDeviceState: String? = null
  // Glasses-to-phone link as reported by the SDK (CONNECTED, DISCONNECTED…); empty until known.
  private var linkState = ""
  private var lastBattery: Int? = null
  private var lastDevice: Device? = null
  // In the case "charging" blinks on and off for a second or two, many times an hour (top-up pulses).
  // The metrics take the state that has held for CHARGING_SETTLE_MS; the screen shows the raw one.
  private var rawCharging: ChargingState? = null
  private var stableCharging: ChargingState? = null
  private var chargingSettle: Job? = null
  private var talkStartedAt = 0L
  private var talkBattery: Int? = null
  private var talkQuestions = 0
  private var talkPhotos = 0
  private var metricsFlush: Job? = null

  private fun watchDevice(id: DeviceIdentifier) {
    if (deviceWatchers[id]?.isActive == true) return
    val flow = Wearables.devicesMetadata[id] ?: return
    deviceWatchers[id] = scope.launch { flow.collect { onDeviceState(it) } }
  }

  private fun levelOf(device: Device): Int? =
      device.batteryLevel.takeIf {
        it in 1..100 || (it == 0 && device.chargingState != ChargingState.UNKNOWN)
      }

  /** Shows the glasses' state at once; a change of the charging state alone is recorded once it holds. */
  private fun onDeviceState(device: Device) {
    val level = levelOf(device)
    val charging = device.chargingState
    update {
      it.copy(glassesBattery = level ?: it.glassesBattery, glassesCharging = charging == ChargingState.CHARGING)
    }
    linkState = device.linkState.name
    lastDevice = device
    val oldFirmware = device.compatibility == DeviceCompatibility.DEVICE_UPDATE_REQUIRED
    if (oldFirmware) update { it.copy(glassesUpdate = GlassesUpdate.FIRMWARE) }
    else if (_state.value.glassesUpdate == GlassesUpdate.FIRMWARE) update { it.copy(glassesUpdate = null) }
    if (charging != rawCharging) {
      rawCharging = charging
      chargingSettle?.cancel()
      chargingSettle = null
      if (stableCharging == null) {
        stableCharging = charging
      } else if (charging != stableCharging) {
        chargingSettle =
            scope.launch {
              delay(CHARGING_SETTLE_MS)
              stableCharging = charging
              lastDevice?.let { recordState(it) }
            }
      }
    }
    recordState(device)
    listenToHome()
  }

  /** Records a line when the battery percent or the glasses' state changes. */
  private fun recordState(device: Device) {
    val level = levelOf(device)
    val key =
        listOf(level, stableCharging, device.donState, device.hingeState, device.thermalLevel, device.linkState)
            .joinToString()
    if (key == lastDeviceState) return
    lastDeviceState = key
    if (level != null) lastBattery = level
    metric(
        "state",
        mapOf(
            "battery" to level,
            "charging" to stableCharging?.name,
            "don" to device.donState.name,
            "hinge" to device.hingeState.name,
            "thermal" to device.thermalLevel.name,
            "link" to device.linkState.name,
        ),
    )
  }

  private fun metric(type: String, fields: Map<String, Any?>) {
    val s = _state.value
    val context =
        mapOf(
            "talking" to s.running,
            "standby" to s.standby,
            "engine" to if (s.liveMode) "gemini" else if (s.claudeMode) "claude" else "chatgpt",
            "glassesMic" to s.glassesMic,
            "sessionOnDemand" to s.sessionOnDemand,
            "liveVoice" to s.liveVoice,
            "glasses" to lastDevice?.deviceType?.name,
        )
    runCatching { Metrics.record(app, type, fields + context) }
        .onFailure { log("Metrics: ${it.message}") }
    // Batch what piles up within a few seconds into one request.
    if (metricsFlush?.isActive == true) return
    metricsFlush =
        scope.launch {
          delay(3_000)
          runCatching { Metrics.flush(app, _state.value.serverUrl) }
        }
  }

  /** What the music trigger sees: the gesture arrived, or was rejected and why. */
  fun gestureMetric(step: String, detail: String) = metric("gesture", mapOf("step" to step, "detail" to detail))

  private fun talkStarted() {
    ConversationWakeLock.acquire(app)
    talkStartedAt = SystemClock.elapsedRealtime()
    talkBattery = lastBattery
    talkQuestions = 0
    talkPhotos = 0
    micRetries = 0
    endReason = ""
    glassesNoticeGiven = false
    nextReclaimAt = 0L
    cutNext = false
    answeredAt = 0L
    metric("talk_start", mapOf("battery" to lastBattery, "micDenied" to KeepAliveService.micDenied))
  }

  private fun talkEnded() {
    if (talkStartedAt == 0L) return
    val seconds = (SystemClock.elapsedRealtime() - talkStartedAt) / 1000
    talkStartedAt = 0L
    metric(
        "talk_end",
        mapOf(
            "seconds" to seconds,
            "reason" to endReason,
            "questions" to talkQuestions,
            "photos" to talkPhotos,
            "battery" to lastBattery,
            "batteryAtStart" to talkBattery,
        ),
    )
  }

  // ---- text-to-speech voice ----

  private fun ensureTts(): Tts =
      tts
          ?: Tts(app, _state.value.ttsEngine) { ok ->
                if (ok) scope.launch { refreshVoices() } else log("Text-to-speech failed to start")
              }
              .also { tts = it }

  private fun refreshVoices() {
    val speech = tts ?: return
    val voices =
        speech.voicesFor(speechLanguage()).map { v ->
          val online = v.isNetworkConnectionRequired
          val quality =
              when {
                v.quality >= android.speech.tts.Voice.QUALITY_VERY_HIGH -> text(R.string.quality_very_high)
                v.quality >= android.speech.tts.Voice.QUALITY_HIGH -> text(R.string.quality_high)
                else -> text(R.string.quality_normal)
              }
          val place = text(if (online) R.string.tts_online else R.string.tts_offline)
          v.name to text(R.string.tts_voice_item, v.name, place, quality)
        }
    update { it.copy(ttsEngines = speech.engines, ttsVoices = voices) }
  }

  fun setTtsEngine(enginePackage: String) {
    prefs().edit().putString("tts_engine", enginePackage).putString("tts_voice", "").apply()
    update { it.copy(ttsEngine = enginePackage, ttsVoice = "", ttsVoices = emptyList()) }
    if (_state.value.running) {
      log("The new voice engine applies to the next conversation")
      return
    }
    tts?.shutdown()
    tts = null
    ensureTts()
  }

  fun setTtsVoice(voiceName: String) {
    prefs().edit().putString("tts_voice", voiceName).apply()
    update { it.copy(ttsVoice = voiceName) }
    tts?.configure(speechLanguage(), false, voiceName)
  }

  /** Says a sample phrase through the phone's normal output, to compare voices. */
  fun previewVoice(live: Boolean = false) {
    if (_state.value.running) return
    val speech = ensureTts()
    scope.launch {
      stopSpeech()
      if (live) {
        val audio =
            if (voiceFitsLanguage()) fetchLive(spoken(R.string.say_hello), LIVE_REST_MS, keep = true) else null
        if (audio != null && player().play(audio, false)) return@launch
        log("Live voice unavailable, the phone voice instead")
      }
      withTimeoutOrNull(3000) { while (!speech.ready) delay(50) }
      if (!speech.ready) {
        log("Text-to-speech is not ready")
        return@launch
      }
      refreshVoices()
      speech.configure(speechLanguage(), false, _state.value.ttsVoice)
      speech.stop()
      callAudio = false
      phoneSpeak(spoken(R.string.say_hello))
    }
  }

  fun register(activity: Activity) {
    if (!wearablesReady) {
      fail(text(R.string.err_permissions))
      return
    }
    Wearables.startRegistration(activity)
  }

  fun unregister(activity: Activity) {
    if (wearablesReady) Wearables.startUnregistration(activity)
  }

  /** Opens the page of Meta AI where the glasses get the update they ask for. */
  fun updateGlasses(activity: Activity) {
    val opened =
        when (_state.value.glassesUpdate ?: return) {
          GlassesUpdate.APP -> Wearables.openDATGlassesAppUpdate(activity)
          GlassesUpdate.FIRMWARE -> Wearables.openFirmwareUpdate(activity)
        }
    opened.onFailure { error, _ -> fail(text(R.string.err_glasses, error.description)) }
  }

  /**
   * An error from the glasses: into the log and the metrics, and as the reason why there is no photo.
   * The first final one stays the reason: what follows it (the session closing) is a consequence.
   */
  private fun glassesError(where: String, code: String, description: String) {
    log("Glasses, $where: $code ($description)")
    if (GlassesErrors.harmless(code)) return
    metric("glasses_error", mapOf("where" to where, "code" to code, "battery" to lastBattery, "link" to linkState))
    if (code == "DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED") update { it.copy(glassesUpdate = GlassesUpdate.APP) }
    if (GlassesErrors.final(cameraCode)) return
    cameraCode = code
    cameraWhy = GlassesErrors.reason(code)?.let { spoken(it) } ?: description
  }

  /** The glasses accepted a session: whatever they wanted updated is done. */
  private fun sessionAccepted() {
    if (_state.value.glassesUpdate == GlassesUpdate.APP) update { it.copy(glassesUpdate = null) }
  }

  // ---- ChatGPT ----

  private var loginJob: Job? = null

  /** A second call while a sign-in is pending drops it and starts a fresh one. */
  fun signIn(activity: Activity) {
    loginJob?.cancel()
    update { it.copy(loginInProgress = true, error = null) }
    val job =
        scope.launch(start = CoroutineStart.LAZY) {
          try {
            ChatGptAuth.login(
                context = app,
                openBrowser = { url -> openInBrowser(activity, url) },
                onCodeReceived = { bringToFront() },
                log = { message -> log(message) },
            )
            update { it.copy(signedIn = true) }
            log("ChatGPT connected")
            bringToFront()
            refreshModels()
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            val offline = e is java.net.UnknownHostException || e is java.net.ConnectException
            if (offline) {
              // Measured before returning to the screen, so it shows what the app saw.
              log("Network as the app sees it: " + NetDiag.report(app))
              fail(text(R.string.err_signin_offline))
            } else {
              fail(text(R.string.err_signin, e.message.orEmpty()))
            }
            bringToFront()
          } finally {
            if (loginJob === coroutineContext[Job]) update { it.copy(loginInProgress = false) }
          }
        }
    loginJob = job
    job.start()
  }

  fun signOut() {
    if (_state.value.running) stop()
    ChatGptAuth.signOut(app)
    update { it.copy(signedIn = false) }
    log("Signed out of ChatGPT. You can also revoke the app in ChatGPT settings.")
  }

  private fun openInBrowser(activity: Activity, url: Uri) {
    try {
      CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(activity, url)
    } catch (e: Exception) {
      activity.startActivity(Intent(Intent.ACTION_VIEW, url))
    }
  }

  /** Closes the sign-in tab by returning to the app's own screen. */
  private fun bringToFront() {
    runCatching {
      app.startActivity(
          Intent(app, MainActivity::class.java)
              .addFlags(
                  Intent.FLAG_ACTIVITY_NEW_TASK or
                      Intent.FLAG_ACTIVITY_CLEAR_TOP or
                      Intent.FLAG_ACTIVITY_SINGLE_TOP,
              ),
      )
    }
  }

  private fun refreshModels() {
    scope.launch {
      try {
        val token = ChatGptAuth.accessToken(app)
        val ids = Responses.listModels(token).filter { it.startsWith("gpt") }
        if (ids.isNotEmpty()) {
          update { state ->
            state.copy(
                models = ids,
                model = if (state.model in ids) state.model else pickDefault(ids),
            )
          }
          log("Models available on your plan: ${ids.size}")
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        log("Could not load the model list: ${e.message}")
      }
    }
  }

  private fun pickDefault(ids: List<String>): String =
      ids.firstOrNull { it == DEFAULT_MODEL } ?: ids.firstOrNull { "sol" in it } ?: ids.first()

  // ---- settings ----

  fun setModel(value: String) {
    update { it.copy(model = value) }
    prefs().edit().putString("model", value).apply()
  }

  fun setGlassesMic(value: Boolean) {
    update { it.copy(glassesMic = value) }
    prefs().edit().putBoolean("glasses_mic", value).apply()
  }

  fun setPhotoMode(value: Boolean) {
    update { it.copy(photoMode = value) }
    prefs().edit().putBoolean("photo_mode", value).apply()
  }

  fun setWakeWord(value: String) {
    update { it.copy(wakeWord = value) }
    prefs().edit().putString("wake_word", value).apply()
  }

  fun setLanguage(value: String) {
    update { it.copy(language = value) }
    prefs().edit().putString("language", value).apply()
    refreshVoices()
  }

  fun setLiveMode(value: Boolean) {
    update { it.copy(liveMode = value) }
    prefs().edit().putBoolean("live_mode", value).apply()
  }

  fun setClaudeMode(value: Boolean) {
    update { it.copy(claudeMode = value) }
    prefs().edit().putBoolean("claude_mode", value).apply()
  }

  fun setTriggerOnly(value: Boolean) {
    update { it.copy(triggerOnly = value) }
    MediaWatch.triggerOnly = value
    prefs().edit().putBoolean("trigger_only", value).apply()
  }

  fun setAutoStop(value: Boolean) {
    update { it.copy(autoStop = value) }
    prefs().edit().putBoolean("auto_stop", value).apply()
  }

  fun setContinuePhrase(value: Boolean) {
    update { it.copy(continuePhrase = value) }
    prefs().edit().putBoolean("continue_phrase", value).apply()
  }

  fun setSessionOnDemand(value: Boolean) {
    update { it.copy(sessionOnDemand = value) }
    prefs().edit().putBoolean("session_on_demand", value).apply()
  }

  fun setLiveVoice(value: Boolean) {
    update { it.copy(liveVoice = value) }
    prefs().edit().putBoolean("live_voice", value).apply()
  }

  fun setA2dpReply(value: Boolean) {
    update { it.copy(a2dpReply = value) }
    prefs().edit().putBoolean("a2dp_reply", value).apply()
  }

  fun setGeminiVoice(value: String) {
    update { it.copy(geminiVoice = value) }
    prefs().edit().putString("live_voice_id", value).apply()
  }

  /** Accepts an address or the installer's connection string: "http://address:8787#token". */
  /**
   * An address built into the app is saved on the phone at the first start, so that a later build
   * without one (they are public) goes on working.
   */
  private fun keepBuiltInServer(prefs: SharedPreferences) {
    if (prefs.contains("server_url") || ClaudeServer.DEFAULT_URL.isEmpty()) return
    prefs.edit().putString("server_url", ClaudeServer.DEFAULT_URL).apply()
  }

  // ---- updates of the app ----

  private var updateCheckedAt = 0L
  private var updateJob: Job? = null

  /** Looks for a newer version when the app comes to the screen, at most every [UPDATE_CHECK_MS]. */
  fun checkForUpdate(asked: Boolean = false) {
    if (updateJob?.isActive == true) return
    val now = SystemClock.elapsedRealtime()
    if (!asked && updateCheckedAt != 0L && now - updateCheckedAt < UPDATE_CHECK_MS) return
    updateCheckedAt = now
    if (asked) update { it.copy(updateStatus = text(R.string.server_checking)) }
    updateJob =
        scope.launch {
          val found = Updates.find(_state.value.serverUrl, versionName())
          if (found != null) log("Version ${found.version} is out")
          val status = if (asked && found == null) text(R.string.update_none) else ""
          update { it.copy(appUpdate = found, updateStatus = status) }
        }
  }

  /** Downloads and installs the newer version. Android closes the app when it replaces it. */
  fun installUpdate(activity: Activity) {
    val wanted = _state.value.appUpdate ?: return
    if (_state.value.running || updateJob?.isActive == true) return
    if (!Updates.allowed(app)) {
      update { it.copy(appUpdate = wanted.copy(error = text(R.string.update_allow))) }
      Updates.askPermission(activity)
      return
    }
    updateJob =
        scope.launch {
          fun show(progress: Int) = update { it.copy(appUpdate = wanted.copy(progress = progress)) }
          try {
            show(0)
            val file = Updates.download(app, wanted, ::show)
            log("Version ${wanted.version} downloaded, installing")
            Updates.install(app, file)
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            updateFailed(e.message ?: e.javaClass.simpleName)
          }
        }
  }

  /** [why] is empty when the user declined. */
  fun updateFailed(why: String) {
    if (why.isNotEmpty()) log("Update failed: $why")
    update {
      val error = if (why.isEmpty()) "" else text(R.string.update_failed, why)
      it.copy(appUpdate = it.appUpdate?.copy(progress = null, error = error))
    }
  }

  fun setServerUrl(value: String) {
    var url = value.trim()
    val hash = url.indexOf('#')
    if (hash > 0 && url.length - hash > 16) {
      val token = url.substring(hash + 1)
      url = url.substring(0, hash)
      if (!url.contains("://")) url = "http://$url"
      SecureStore.put(app, SERVER_TOKEN, token)
      ClaudeServer.token = token
      update { it.copy(serverTokenSet = true) }
      log("Server token saved")
    }
    update { it.copy(serverUrl = url, serverStatus = "") }
    prefs().edit().putString("server_url", url).apply()
  }

  fun clearServerToken() {
    SecureStore.put(app, SERVER_TOKEN, null)
    ClaudeServer.token = ""
    update { it.copy(serverTokenSet = false, serverStatus = "") }
  }

  fun checkServer() {
    update { it.copy(serverStatus = text(R.string.server_checking)) }
    scope.launch {
      val status =
          try {
            val info = ClaudeServer.check(_state.value.serverUrl)
            val parts =
                listOfNotNull(
                    text(R.string.server_model, info.model),
                    if (info.naturalVoice) text(R.string.server_voice) else null,
                    if (info.grok) "Grok TTS" else null,
                    if (info.smartHome) text(R.string.server_home) else null,
                )
            text(R.string.server_ok, parts.joinToString())
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            if (e is ApiException && e.status == 401) text(R.string.server_wrong_token)
            else text(R.string.server_failed, e.message ?: e.javaClass.simpleName)
          }
      update { it.copy(serverStatus = status) }
    }
  }

  /** Forgets the conversation on the server; the next question starts fresh. */
  fun resetClaude() {
    history.clear()
    scope.launch {
      runCatching { ClaudeServer.reset(_state.value.serverUrl) }
          .onSuccess { log("Claude: new conversation") }
          .onFailure { log("Claude reset failed: ${it.message}") }
    }
  }

  fun setBargeIn(value: Boolean) {
    update { it.copy(bargeIn = value) }
    prefs().edit().putBoolean("barge_in", value).apply()
  }

  /** The key stays on this phone, encrypted; it is only ever sent to Google. */
  fun setGeminiKey(value: String) {
    val key = value.trim()
    if (key.isEmpty()) return
    SecureStore.put(app, GEMINI_KEY, key)
    update { it.copy(geminiKeySet = true) }
    setLiveMode(true)
    log("Gemini key saved, live voice is on")
  }

  fun clearGeminiKey() {
    if (_state.value.running && _state.value.liveMode) stop()
    SecureStore.put(app, GEMINI_KEY, null)
    update { it.copy(geminiKeySet = false) }
    setLiveMode(false)
    log("Gemini key deleted")
  }

  fun setTriggerPackage(value: String) {
    update { it.copy(triggerPackage = value) }
    prefs().edit().putString("trigger_package", value).apply()
  }

  /**
   * Must be switched on from the screen: the background service has to start while the app is
   * visible to be allowed to use the microphone later, when a gesture starts the conversation.
   */
  fun setStandby(value: Boolean, quiet: Boolean = false) {
    if (value == _state.value.standby) return
    val problem: (String) -> Unit = { if (quiet) log("Standby not restored: $it") else fail(it) }
    if (!quiet) prefs().edit().putBoolean("standby", value).apply()
    if (!value) {
      MediaWatch.stop()
      update { it.copy(standby = false, standbyAudio = "") }
      if (!_state.value.running && serviceStarted) {
        KeepAliveService.stop(app)
        serviceStarted = false
      }
      log("Standby off")
      listenToHome()
      return
    }
    if (!wearablesReady) {
      problem(text(R.string.err_permissions))
      return
    }
    // Standby follows one audio device, so a car or other headphones cannot set it off.
    // The device is remembered, so a restore works with the glasses in their case.
    val saved = prefs().getString("standby_audio", null)
    val glasses = (if (quiet) saved else null) ?: AudioRouter.glassesAmong(MediaWatch.bluetoothOutputs(app)) ?: saved
    if (glasses == null) {
      problem(text(R.string.err_put_on))
      return
    }
    if (!MediaWatch.start(app, _state.value.triggerPackage.trim(), glasses)) {
      problem(text(R.string.err_notifications))
      return
    }
    try {
      if (!serviceStarted) KeepAliveService.start(app)
      serviceStarted = true
    } catch (e: Exception) {
      MediaWatch.stop()
      problem(text(R.string.err_standby, e.message.orEmpty()))
      return
    }
    prefs().edit().putString("standby_audio", glasses).apply()
    AudioRouter.glassesName = glasses
    update { it.copy(standby = true, standbyAudio = glasses) }
    log("Standby on, watching ${_state.value.triggerPackage.trim()} while music goes to $glasses")
    listenToHome()
  }

  // ---- the home speaks in the glasses ----

  private var homeJob: Job? = null
  private var homeSpeaks = false

  /**
   * While standby is on and the glasses are worn, a request to the server stays open: Home Assistant
   * may want something said ("the laundry is done"). Not worn: no requests, no battery spent.
   */
  private fun listenToHome() {
    val s = _state.value
    val worn = lastDevice?.donState == DonState.DONNED && linkState == "CONNECTED"
    if (!s.standby || !worn || !claudeActive() || s.serverUrl.isBlank()) {
      homeJob?.cancel()
      homeJob = null
      return
    }
    if (homeJob?.isActive == true) return
    homeJob =
        scope.launch {
          var pause = HOME_RETRY_MS
          while (true) {
            if (_state.value.running) {
              delay(1000)
              continue
            }
            try {
              val phrase = ClaudeServer.nextPhrase(_state.value.serverUrl)
              pause = HOME_RETRY_MS
              // In a job of its own: a flicker of the link ends the waiting, not the phrase.
              if (phrase != null) scope.launch { sayFromHome(phrase) }.join()
            } catch (e: CancellationException) {
              throw e
            } catch (e: Exception) {
              if (e is ApiException && e.status == 404) return@launch // an older server, or no home
              delay(pause)
              pause = minOf(pause * 2, HOME_RETRY_MAX_MS)
            }
          }
        }
  }

  /** Never over a conversation and never through the phone's loudspeaker. */
  private suspend fun sayFromHome(phrase: ClaudeServer.HomePhrase) {
    val lock =
        app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TupoVision::Home")
    lock.acquire(HOME_AWAKE_MS)
    val startedAt = SystemClock.elapsedRealtime()
    try {
      val output = AudioRouter.glassesOutput(app)
      val audio =
          if (output == null || _state.value.running || !voiceFitsLanguage()) null
          else fetchLive(phrase.text, HOME_VOICE_MS)
      val wanted =
          runCatching { ClaudeServer.claimPhrase(_state.value.serverUrl, phrase.id, audio != null) }
              .onFailure { if (it is CancellationException) throw it }
              .getOrDefault(false)
      val ok = wanted && audio != null && !_state.value.running && sayOver(audio, output)
      log("Home: ${if (ok) "said" else "not said"}: ${phrase.text}")
      val ms = SystemClock.elapsedRealtime() - startedAt
      metric("home_phrase", mapOf("ok" to ok, "ms" to ms, "output" to (output != null), "voice" to audio?.engine))
    } finally {
      if (lock.isHeld) lock.release()
    }
  }

  /** Plays while other sound gets quieter for a moment. */
  private suspend fun sayOver(audio: LiveAudio, output: AudioDeviceInfo?): Boolean {
    val manager = app.getSystemService(AudioManager::class.java)
    val attributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    val focus =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .build()
    manager.requestAudioFocus(focus)
    homeSpeaks = true
    try {
      return player().play((audio as? LiveAudio.Whole)?.after(HOME_LEAD_MS) ?: audio, false, output)
    } finally {
      homeSpeaks = false
      manager.abandonAudioFocusRequest(focus)
    }
  }

  /** Called when the standby gesture arrives from the glasses. */
  fun toggleFromGesture() {
    if (!_state.value.running) {
      log("Gesture: starting")
      Cue.PRESSED.play(throughCall = false, AudioRouter.glassesOutput(app))
      start(null)
    } else if (claudeActive() && (returning || SystemClock.elapsedRealtime() - answeredAt < PRESS_GRACE_MS)) {
      log("Gesture: the answer is just over, already listening")
    } else if (claudeActive() && answering) {
      interrupt("press")
    } else {
      log("Gesture: stopping")
      endCue()
      stop("gesture")
    }
  }

  /** A short tap on the temple: interrupts like a press, but never ends the conversation. */
  fun onGlassesTap(key: String) {
    if (!_state.value.running) return
    // The glasses pause and resume "music" themselves when their microphone turns on and off. While
    // the mic is released for an answer, a "play" is that resume: a real tap comes as "pause",
    // because the session says it is playing.
    val automatic = key == "play" && mediaSwitch != null
    val interrupts = claudeActive() && answering && !returning && !automatic
    metric("tap", mapOf("key" to key, "interrupts" to interrupts, "automatic" to automatic))
    if (interrupts) {
      interrupt("tap")
      return
    }
    log("Tap ($key) ignored")
    // Nothing to interrupt: say what is going on. Right after an answer such "taps" are the glasses' own.
    val settled = SystemClock.elapsedRealtime() - answeredAt > TAP_SETTLE_MS
    if (_state.value.phase == Phase.LISTENING && !answering && settled) Cue.SPEAK.play(callAudio)
  }

  private fun endCue() = Cue.ENDED.play(callAudio, if (callAudio) null else AudioRouter.glassesOutput(app))

  // The next opening of the microphone is worth a sound: a new turn, not a silent restart.
  private var announceReady = false

  /** Claude goes silent and listens; the conversation continues. */
  private fun interrupt(how: String) {
    if (!voiceActive) return
    log("Interrupted ($how)")
    metric("interrupt", mapOf("how" to how, "phase" to _state.value.phase.name))
    returning = true
    cutNext = true
    val old = turnJob
    stopSpeech()
    turnJob =
        scope.launch {
          old?.cancelAndJoin()
          // Something may have started speaking before it noticed the cancellation.
          stopSpeech()
          takeMicBack()
          listenAloud()
        }
  }

  /** The user's turn: when the microphone is really open, [Cue.SPEAK] says so. */
  private fun listenAloud() {
    if (!voiceActive) return
    announceReady = claudeActive()
    listen()
  }

  /** The answer is over (or interrupted): the glasses' mic for the next question. */
  private suspend fun takeMicBack() {
    returning = true
    // Before the microphone turns on, or the glasses would "pause" us and later "resume".
    TapSession.setPlaying(false)
    try {
      backToGlassesMic()
    } finally {
      returning = false
      answering = false
      answeredAt = SystemClock.elapsedRealtime()
      lastActivityAt = answeredAt
    }
  }

  fun clearError() {
    update { it.copy(error = null) }
  }

  fun logText(): String = synchronized(logLines) { logLines.joinToString("\n") }

  // ---- conversation: glasses side ----

  /**
   * Starts the conversation. [requestPermission] opens the Meta AI app to ask for camera access,
   * which needs the activity, so the screen passes it in. A start from a gesture has no screen
   * and passes null; camera access must already have been granted then.
   */
  fun start(requestPermission: (suspend (Permission) -> PermissionStatus)?) {
    if (_state.value.running) return
    if (_state.value.liveMode && !_state.value.geminiKeySet) {
      fail(text(R.string.err_gemini_key))
      return
    }
    if (!_state.value.liveMode && !_state.value.claudeMode && !_state.value.signedIn) {
      fail(text(R.string.err_chatgpt))
      return
    }
    if (!wearablesReady) {
      fail(text(R.string.err_permissions))
      return
    }
    if (homeSpeaks) stopSpeech()
    update { it.copy(running = true, phase = Phase.CONNECTING, error = null) }
    talkStarted()
    scope.launch {
      var granted = false
      Wearables.checkPermissionStatus(Permission.CAMERA)
          .onSuccess { status ->
            granted = status == PermissionStatus.Granted
            // A start from the glasses cannot ask, so the answer itself is worth seeing.
            if (requestPermission == null) log("Gesture: Meta AI reports camera access as $status")
          }
          .onFailure { error, _ -> log("Camera permission check: ${error.description}") }
      if (!granted && requestPermission != null) {
        granted = requestPermission(Permission.CAMERA) == PermissionStatus.Granted
      }
      if (!_state.value.running) return@launch
      if (!granted) {
        if (requestPermission == null) endCue()
        fail(
            if (requestPermission == null) {
              text(R.string.err_camera_gesture)
            } else {
              text(R.string.err_camera_denied)
            },
        )
        shutdown()
        return@launch
      }
      try {
        if (!serviceStarted) KeepAliveService.start(app)
        serviceStarted = true
      } catch (e: Exception) {
        log("Could not start background mode: ${e.message}")
      }
      if (claudeActive() && _state.value.sessionOnDemand) {
        // The glasses' camera link is open only for a photo (see frameOnDemand): testing whether this
        // saves battery. Microphone and sound go over Bluetooth and need no session.
        update { it.copy(sessionState = "on demand") }
        startVoice()
      } else {
        openSession()
      }
    }
  }

  fun stop(reason: String = "button") {
    if (!_state.value.running) return
    endReason = reason
    log("Stopped")
    shutdown()
  }

  private fun openSession() {
    Wearables.createSession(selector)
        .fold(
            onSuccess = { created ->
              session = created
              // Subscribe before start() so no transition is missed.
              sessionJobs +=
                  scope.launch { created.state.collect { onSessionState(created, it) } }
              sessionJobs +=
                  scope.launch {
                    created.errors.collect { error ->
                      glassesError("session", error.name, error.description)
                      if (!GlassesErrors.harmless(error.name)) {
                        val why = GlassesErrors.reason(error.name)?.let { text(it) } ?: error.description
                        update { it.copy(error = text(R.string.err_glasses, why)) }
                      }
                    }
                  }
              created.start()
            },
            onFailure = { error, _ ->
              fail(text(R.string.err_session, error.description))
              shutdown()
            },
        )
  }

  private fun onSessionState(current: DeviceSession, value: DeviceSessionState) {
    update { it.copy(sessionState = value.toString()) }
    when (value) {
      DeviceSessionState.STARTED -> {
        sessionStarted = true
        sessionAccepted()
        // Claude: start without the camera to save battery; the camera is on demand.
        if (camera == null && !claudeActive()) attachCamera(current) else resumeIfReady()
      }
      DeviceSessionState.PAUSED -> {
        sessionStarted = false
        pauseVoice("The glasses paused the session")
      }
      DeviceSessionState.STOPPED -> {
        if (_state.value.running) {
          log("The glasses ended the session")
          shutdown()
        }
      }
      else -> Unit
    }
  }

  private fun attachCamera(current: DeviceSession) {
    current
        .addCamera(StreamConfiguration(videoQuality = VideoQuality.HIGH, frameRate = 7))
        .fold(
            onSuccess = { added ->
              camera = added
              val video = added.stream
              stream = video
              sessionJobs +=
                  scope.launch(Dispatchers.Default) {
                    video.videoStream.collect { frame -> Frames.offer(frame) }
                  }
              sessionJobs += scope.launch { video.state.collect { onStreamState(it) } }
              sessionJobs +=
                  scope.launch {
                    video.errorStream.collect { error ->
                      glassesError("video", error.name, error.description)
                    }
                  }
              video.start().onFailure { error, _ ->
                log("Video stream did not start: ${error.description}")
              }
              // Voice still works if the picture never arrives; say so and carry on without it.
              sessionJobs +=
                  scope.launch {
                    delay(STREAM_WAIT_MS)
                    if (_state.value.running && !streaming && !voiceActive) {
                      log("No video from the glasses after 10 seconds, continuing without it")
                      startVoice()
                    }
                  }
            },
            onFailure = { error, _ ->
              fail(text(R.string.err_camera, error.description))
              shutdown()
            },
        )
  }

  private fun onStreamState(value: StreamState) {
    update { it.copy(streamState = value.toString()) }
    when (value) {
      StreamState.STREAMING -> {
        streaming = true
        resumeIfReady()
      }
      // A single tap on the temple pauses the stream and a second one resumes it; the
      // conversation follows, which makes the tap a hands-free pause button.
      StreamState.PAUSED -> {
        streaming = false
        pauseVoice("Paused. Tap the temple to continue")
      }
      StreamState.STOPPED,
      StreamState.CLOSED -> streaming = false
      else -> Unit
    }
  }

  private fun resumeIfReady() {
    val videoReady = streaming || claudeActive()
    if (_state.value.running && sessionStarted && videoReady && !voiceActive) startVoice()
  }

  /** Claude mode (not Gemini Live): voice without the camera, camera on demand. */
  private fun claudeActive() = _state.value.claudeMode && !_state.value.liveMode

  private fun needsCamera(question: String): Boolean {
    val q = question.lowercase()
    return CAMERA_WORDS.any { q.contains(it) }
  }

  /**
   * Claude: one photo on demand. First a standalone photo (`camera.photo`, no video stream); if that
   * fails, a short burst of video for a single frame. The camera is turned off right away.
   */
  private suspend fun frameOnDemand(): ByteArray? {
    val startedAt = SystemClock.elapsedRealtime()
    cameraWhy = ""
    cameraCode = ""
    var frame = takeFrame()
    if (frame == null && _state.value.running && linkDown() && !GlassesErrors.final(cameraCode)) {
      // The link dropped during the capture: if it comes back, try once more.
      if (awaitLink()) frame = takeFrame()
    }
    if (frame == null && linkDown() && !GlassesErrors.final(cameraCode)) cameraWhy = spoken(R.string.why_link)
    val ms = SystemClock.elapsedRealtime() - startedAt
    if (frame != null) talkPhotos += 1
    log(if (frame != null) "Frame ready in $ms ms" else "No frame from the camera ($ms ms): $cameraWhy")
    metric(
        "camera",
        mapOf(
            "ok" to (frame != null),
            "ms" to ms,
            "why" to cameraWhy,
            "code" to cameraCode,
            "link" to linkState,
            "battery" to lastBattery,
        ),
    )
    return frame
  }

  /** For the tests with simulated glasses: one photo as in a conversation, and the code if it failed. */
  internal suspend fun photoForTest(): Pair<ByteArray?, String> {
    update { it.copy(running = true) }
    try {
      return frameOnDemand() to cameraCode
    } finally {
      session?.let { closePhotoSession(it) }
      update { it.copy(running = false, sessionState = "—") }
    }
  }

  /** Runs [block] for up to [ms], but gives up as soon as the glasses report a final error. */
  private suspend fun <T : Any> whileThereIsHope(ms: Long, block: suspend () -> T?): T? =
      withTimeoutOrNull(ms) {
        coroutineScope {
          val work = async { block() }
          while (work.isActive && !GlassesErrors.final(cameraCode)) delay(50)
          if (work.isActive) {
            work.cancel()
            null
          } else {
            work.await()
          }
        }
      }

  private fun linkDown() = linkState.isNotEmpty() && linkState != "CONNECTED"

  private suspend fun awaitLink(): Boolean {
    if (!linkDown()) return true
    log("Glasses link is $linkState, waiting for it")
    return withTimeoutOrNull(LINK_WAIT_MS) {
      while (linkDown()) delay(100)
      true
    } == true
  }

  private suspend fun takeFrame(): ByteArray? {
    // The on-demand session opens with the first photo and lives until the conversation ends. It must
    // not be closed after each photo: the glasses link may then drop and never come back.
    val current = session ?: openPhotoSession() ?: return null
    try {
      var frame = whileThereIsHope(PHOTO_ON_DEMAND_MS) { standalonePhoto(current) }
      cameraOff()
      if (frame == null && cameraWhy.isEmpty()) cameraWhy = spoken(R.string.why_silent)
      // Video is heavier on the glasses: do not try it without a link or after a refusal.
      if (frame == null && !linkDown() && !GlassesErrors.final(cameraCode)) {
        log("Standalone photo failed, trying a short video burst")
        frame = whileThereIsHope(CAMERA_WAIT_MS) { videoBurstFrame(current) }
      }
      return frame
    } finally {
      cameraOff() // also when the user interrupts
    }
  }

  /** Two attempts; before each one wait for the glasses link if it dropped. */
  private suspend fun openPhotoSession(): DeviceSession? {
    for (attempt in 1..2) {
      if (!awaitLink()) return null
      tryOpenPhotoSession()?.let { return it }
      if (!_state.value.running || GlassesErrors.final(cameraCode)) return null
      if (attempt == 1) delay(500)
    }
    return null
  }

  /** Glasses session for photos. Unlike a regular one, its end does not end the conversation. */
  private suspend fun tryOpenPhotoSession(): DeviceSession? {
    val startedAt = SystemClock.elapsedRealtime()
    var created: DeviceSession? = null
    Wearables.createSession(selector)
        .fold(
            onSuccess = { created = it },
            onFailure = { error, _ ->
              glassesError("photo session", error.name, error.description)
            },
        )
    val opened = created ?: return null
    session = opened
    update { it.copy(sessionState = "opening for a photo") }
    photoSessionJobs +=
        scope.launch {
          opened.errors.collect {
            glassesError("photo session", it.name, it.description)
          }
        }
    // The glasses closed the session: the conversation goes on, the next photo opens a new one.
    photoSessionJobs +=
        scope.launch {
          opened.state.collect {
            if (it == DeviceSessionState.STOPPED && session === opened) {
              log("The glasses closed the photo session")
              closePhotoSession(opened)
            }
          }
        }
    opened.start()
    val state =
        withTimeoutOrNull(SESSION_WAIT_MS) {
          opened.state.first {
            it == DeviceSessionState.STARTED || it == DeviceSessionState.STOPPED
          }
        }
    if (state != DeviceSessionState.STARTED || session !== opened || !_state.value.running) {
      log("The glasses session for the photo did not start (${state ?: "timeout"})")
      delay(200) // the reason may come right after the state
      if (cameraWhy.isEmpty()) cameraWhy = spoken(R.string.why_session, "${state ?: "timeout"}")
      closePhotoSession(opened)
      return null
    }
    sessionAccepted()
    log("Session for the photo in ${SystemClock.elapsedRealtime() - startedAt} ms")
    update { it.copy(sessionState = "photo") }
    return opened
  }

  private fun closePhotoSession(opened: DeviceSession) {
    photoSessionJobs.forEach { it.cancel() }
    photoSessionJobs.clear()
    runCatching { opened.stop() }
    if (session === opened) session = null
    if (_state.value.running) update { it.copy(sessionState = "on demand") }
  }

  private fun addCameraOrNull(current: DeviceSession): Camera? {
    var added: Camera? = null
    current
        .addCamera(StreamConfiguration(videoQuality = VideoQuality.HIGH, frameRate = 7))
        .fold(
            onSuccess = { added = it },
            onFailure = { error, _ ->
              glassesError("camera", error.name, error.description)
            },
        )
    camera = added
    return added
  }

  private suspend fun standalonePhoto(current: DeviceSession): ByteArray? {
    val added = addCameraOrNull(current) ?: return null
    val photo = added.photo
    val result = CompletableDeferred<ByteArray?>()
    cameraJobs +=
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
          photo.photoStream.collect { capture -> result.complete(capture.imageData) }
        }
    cameraJobs +=
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
          photo.errors.collect { error ->
            glassesError("photo", error?.name ?: return@collect, spoken(R.string.why_photo, "$error"))
            result.complete(null)
          }
        }
    photo.state.first { it == PhotoState.STARTED }
    photo.capturePhoto(PhotoResolution.MEDIUM, PhotoQuality.MEDIUM)
    val bytes = result.await() ?: return null
    log("Photo ${bytes.size / 1024} KB")
    return withContext(Dispatchers.Default) { Frames.heicToJpeg(ByteBuffer.wrap(bytes)) }
  }

  private suspend fun videoBurstFrame(current: DeviceSession): ByteArray? {
    val added = addCameraOrNull(current) ?: return null
    val video = added.stream
    stream = video
    cameraJobs +=
        scope.launch(Dispatchers.Default) { video.videoStream.collect { frame -> Frames.offer(frame) } }
    cameraJobs += scope.launch { video.state.collect { if (it == StreamState.STREAMING) streaming = true } }
    cameraJobs +=
        scope.launch { video.errorStream.collect { glassesError("video", it.name, it.description) } }
    video.start().onFailure { error, _ -> log("Video stream did not start: ${error.description}") }
    while (!streaming) delay(50)
    delay(CAMERA_SETTLE_MS)
    var jpeg: ByteArray? = null
    while (jpeg == null) {
      jpeg = withContext(Dispatchers.Default) { Frames.latestJpeg() }
      if (jpeg == null) delay(50)
    }
    return jpeg
  }

  private fun cameraOff() {
    cameraJobs.forEach { it.cancel() }
    cameraJobs.clear()
    if (camera == null) return
    runCatching { camera?.stop() }
    runCatching { session?.removeCamera() }
    camera = null
    stream = null
    streaming = false
    Frames.reset()
    update { it.copy(streamState = "camera off") }
  }

  private fun shutdown() {
    talkEnded()
    ConversationWakeLock.release()
    voiceActive = false
    endTurnState()
    autoStopJob?.cancel()
    autoStopJob = null
    turnJob?.cancel()
    turnJob = null
    stt?.destroy()
    stt = null
    stopSpeech()
    live?.stop()
    live = null
    liveHandle = null
    liveAttempt = 0
    liveDrops = 0
    liveTurnDone = true
    AudioRouter.disable(app)
    sessionJobs.forEach { it.cancel() }
    sessionJobs.clear()
    cameraJobs.forEach { it.cancel() }
    cameraJobs.clear()
    photoSessionJobs.forEach { it.cancel() }
    photoSessionJobs.clear()
    runCatching { camera?.stop() }
    runCatching { session?.stop() }
    camera = null
    stream = null
    session = null
    sessionStarted = false
    streaming = false
    history.clear()
    Frames.reset()
    // In standby the service stays up, waiting for the next gesture.
    if (serviceStarted && !_state.value.standby) {
      KeepAliveService.stop(app)
      serviceStarted = false
    }
    update {
      it.copy(
          running = false,
          phase = Phase.IDLE,
          partial = "",
          sessionState = "—",
          streamState = "—",
      )
    }
  }

  private fun endTurnState() {
    answering = false
    returning = false
    followUp = null
    TapSession.stop()
  }

  // ---- conversation: voice side ----

  private fun startVoice() {
    if (voiceActive) return
    voiceActive = true
    if (_state.value.liveMode) {
      startLive()
      return
    }
    scope.launch {
      val settings = _state.value
      val routed = settings.glassesMic && AudioRouter.enable(app, MIC_WAIT_MS)
      if (settings.glassesMic && !routed) {
        log("Glasses microphone unavailable over Bluetooth, using the phone microphone")
      }
      if (!voiceActive) {
        AudioRouter.disable(app)
        return@launch
      }

      val speech = ensureTts()
      withTimeoutOrNull(3000) { while (!speech.ready) delay(50) }
      if (!speech.configure(speechLanguage(), routed, _state.value.ttsVoice)) {
        log("The phone has no text-to-speech voice for ${speechLanguage()}")
      }
      callAudio = routed
      if (settings.glassesMic && claudeActive()) {
        micMetric("start", routed)
        if (!routed) glassesNotice()
        if (!voiceActive) return@launch
      }
      // Filler phrase in the natural voice: cached on the server, downloads in a split second.
      if (liveVoiceOn() && liveKey(fillerText()) !in liveCache) {
        scope.launch { fetchLive(fillerText(), LIVE_FIRST_MS, keep = true) }
      }

      val recognizer = stt ?: Stt(app, sttCallbacks).also { stt = it }
      if (!recognizer.isAvailable()) {
        fail(text(R.string.err_recognition))
        shutdown()
        return@launch
      }
      if (voiceActive) {
        if (claudeActive()) TapSession.start(app)
        startAutoStop()
        listenAloud()
      }
    }
  }

  /**
   * Claude: ends the conversation when nobody speaks for [AUTO_STOP_MS] before the first question or
   * [AUTO_STOP_AFTER_ANSWER_MS] after an answer, and no answer is pending.
   */
  private fun startAutoStop() {
    autoStopJob?.cancel()
    lastActivityAt = SystemClock.elapsedRealtime()
    if (!claudeActive() || !_state.value.autoStop) return
    autoStopJob =
        scope.launch {
          while (true) {
            delay(1000)
            if (!_state.value.running) return@launch
            if (turnJob?.isActive == true) {
              lastActivityAt = SystemClock.elapsedRealtime()
              continue
            }
            val limit = if (answeredAt > 0) AUTO_STOP_AFTER_ANSWER_MS else AUTO_STOP_MS
            if (SystemClock.elapsedRealtime() - lastActivityAt > limit) {
              log("No questions for ${limit / 1000} s, stopping")
              endCue()
              stop("silence")
              return@launch
            }
          }
        }
  }

  private fun pauseVoice(reason: String) {
    if (!voiceActive) return
    voiceActive = false
    endTurnState()
    turnJob?.cancel()
    turnJob = null
    stt?.cancel()
    stopSpeech()
    // The live session is closed too; its handle lets the next one pick the conversation up.
    live?.stop()
    live = null
    liveAttempt = 0
    // Free the hands-free link so music can play through the glasses while paused.
    AudioRouter.disable(app)
    log(reason)
    update { it.copy(phase = Phase.PAUSED, partial = "") }
  }

  /** Listens; if the glasses' mic was lost and the glasses are visible again, gets it back first. */
  private fun listen() {
    if (!voiceActive) return
    listenEpoch += 1
    val epoch = listenEpoch
    val s = _state.value
    if (!s.glassesMic || !claudeActive() || AudioRouter.isOnHeadset(app)) {
      listenNow()
      return
    }
    if (callAudio) {
      // The glasses dropped: no more call audio, or the answer would go to the earpiece.
      AudioRouter.disable(app)
      callAudio = false
      tts?.setCallAudio(false)
      log("Glasses audio is gone")
      micMetric("lost", false)
    }
    val now = SystemClock.elapsedRealtime()
    if (now < nextReclaimAt || !AudioRouter.hasHeadset(app)) {
      listenNow()
      return
    }
    nextReclaimAt = now + RECLAIM_PAUSE_MS
    scope.launch {
      val routed = AudioRouter.enable(app)
      if (!voiceActive) {
        AudioRouter.disable(app)
        return@launch
      }
      if (routed) {
        callAudio = true
        tts?.setCallAudio(true)
        // If they go missing again, we say so again.
        glassesNoticeGiven = false
        announceReady = claudeActive()
      }
      micMetric("reclaim", routed)
      if (epoch == listenEpoch) listenNow()
    }
  }

  private fun micMetric(step: String, ok: Boolean) =
      metric(
          "mic_route",
          mapOf(
              "step" to step,
              "ok" to ok,
              "why" to if (ok) "" else AudioRouter.lastFailure,
              "devices" to AudioRouter.describe(app),
              "link" to linkState,
              "battery" to lastBattery,
          ),
      )

  /** Says once through the phone's speaker: the glasses are gone, the phone takes over. */
  private suspend fun glassesNotice() {
    if (glassesNoticeGiven) return
    glassesNoticeGiven = true
    val halfConnected = AudioRouter.glassesOutput(app) != null
    val text = spoken(if (halfConnected) R.string.say_no_glasses_mic else R.string.say_no_glasses)
    log(text)
    val gen = speechGen
    val audio = if (liveVoiceOn()) fetchLive(text, 4000, keep = true) else null
    if (gen != speechGen) return
    if (audio != null && player().play(audio, false, AudioRouter.speaker(app))) return
    if (gen != speechGen) return
    phoneSay(text)
    delay(250)
  }

  /** The answer is ready but the glasses are gone: wait a little, then warn that the phone speaks. */
  private suspend fun awaitGlassesSound() {
    if (!_state.value.glassesMic || glassesNoticeGiven || AudioRouter.isOnHeadset(app)) return
    if (AudioRouter.glassesOutput(app) != null) return
    log("The glasses are gone before the answer, waiting for them")
    withTimeoutOrNull(MIC_WAIT_MS) { while (AudioRouter.glassesOutput(app) == null) delay(100) }
    if (AudioRouter.glassesOutput(app) == null) {
      micMetric("answer", false)
      glassesNotice()
    }
  }

  /** Where to play the answer: straight to the glasses if it is media audio and they are visible. */
  private fun replyDevice() =
      if (!callAudio && _state.value.glassesMic) AudioRouter.glassesOutput(app) else null

  private fun listenNow() {
    update { it.copy(phase = Phase.LISTENING, partial = "") }
    try {
      stt?.start(speechLanguage())
    } catch (e: Exception) {
      log("Speech recognition did not start: ${e.message}")
      listenAfter(1000)
    }
  }

  private fun speechLanguage(): String =
      _state.value.language.ifBlank { Languages.ofPhone(app) }

  private fun listenAfter(delayMs: Long) {
    scope.launch {
      delay(delayMs)
      if (voiceActive && turnJob?.isActive != true) listen()
    }
  }

  private val sttCallbacks =
      object : Stt.Callbacks {
        override fun onReady() {
          if (followUp != null || !announceReady) return
          announceReady = false
          lastActivityAt = SystemClock.elapsedRealtime()
          Cue.SPEAK.play(callAudio)
          metric("ready", mapOf("glasses" to callAudio))
        }

        override fun onSpeechStart() {
          followUp?.onSpeechStart()
        }

        override fun onSpeechEnd() {
          followUp?.onSpeechEnd()
        }

        override fun onPartial(text: String) {
          lastActivityAt = SystemClock.elapsedRealtime()
          update { it.copy(partial = text) }
          followUp?.onPartial(text)
        }

        override fun onFinal(text: String) {
          errorStreak = 0
          micRetries = 0
          followUp?.let {
            it.onFinal(text)
            return
          }
          onUtterance(text)
        }

        override fun onError(code: Int) {
          followUp?.let {
            if (code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && !it.retried) {
              it.retried = true
              scope.launch {
                delay(200)
                if (followUp === it) runCatching { stt?.start(speechLanguage()) }
              }
            } else {
              it.error = code
              it.onEnd()
            }
            return
          }
          when (code) {
            // Nobody spoke: just listen again.
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listenAfter(150)
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
              stt?.cancel()
              listenAfter(500)
            }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
              onMicDenied()
            }
            else -> {
              errorStreak += 1
              log("Speech recognition error $code")
              listenAfter(if (errorStreak > 5) 3000 else 800)
            }
          }
        }
      }

  /** Recognition got no microphone: try again, then say so out loud. */
  private fun onMicDenied() {
    micRetries += 1
    metric("mic_denied", mapOf("try" to micRetries, "service" to KeepAliveService.micDenied))
    stt?.destroy()
    stt = null
    val granted =
        app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    turnJob =
        scope.launch {
          if (granted && micRetries <= MIC_RETRIES) {
            log("Microphone denied, trying again")
            runCatching { KeepAliveService.start(app) }
            delay(800)
            if (!voiceActive) return@launch
            stt = Stt(app, sttCallbacks)
            listen()
            return@launch
          }
          fail(text(R.string.err_mic))
          phoneSay(spoken(R.string.say_no_mic))
          shutdown()
        }
  }

  private fun wakeVariants(word: String): List<String> {
    val w = word.lowercase()
    val toCyr = mapOf('a' to "а", 'b' to "б", 'c' to "к", 'd' to "д", 'e' to "е", 'f' to "ф", 'g' to "г",
      'h' to "х", 'i' to "и", 'j' to "дж", 'k' to "к", 'l' to "л", 'm' to "м", 'n' to "н", 'o' to "о",
      'p' to "п", 'q' to "к", 'r' to "р", 's' to "с", 't' to "т", 'u' to "у", 'v' to "в", 'w' to "у",
      'x' to "кс", 'y' to "й", 'z' to "з")
    val toLat = mapOf('а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e",
      'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n",
      'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "kh",
      'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sch", 'ы' to "y", 'э' to "e", 'ю' to "yu", 'я' to "ya")
    fun tr(map: Map<Char, String>) = w.map { map[it] ?: it.toString() }.joinToString("")
    return listOf(w, tr(toCyr), tr(toLat)).distinct()
  }

  private fun onUtterance(text: String) {
    val heard = text.trim()
    if (heard.isEmpty()) {
      listen()
      return
    }
    var question = heard
    val wakeWord = _state.value.wakeWord.trim()
    if (wakeWord.isNotEmpty()) {
      // With a wake word set, everything that does not contain it is ignored.
      // "Bob" also matches "Боб" (and back): recognition writes the word in the speech language.
      val lower = heard.lowercase()
      val match = wakeVariants(wakeWord)
        .map { it to lower.indexOf(it) }
        .filter { it.second >= 0 }
        .minByOrNull { it.second }
      if (match == null) {
        log("Ignored (no \"$wakeWord\"): $heard")
        listen()
        return
      }
      val (word, index) = match
      val after = (index + word.length).coerceAtMost(heard.length)
      question = heard.substring(after).trim().trimStart(',', '.', '!', '?', ' ')
      if (question.isEmpty()) {
        listen()
        return
      }
    }
    turnJob = scope.launch { runTurn(question) }
  }

  private suspend fun runTurn(question: String) {
    val startedAt = SystemClock.elapsedRealtime()
    talkQuestions += 1
    mediaSwitch = null
    answering = true
    if (claudeActive()) Cue.HEARD.play(callAudio)
    update {
      it.copy(
          phase = Phase.THINKING,
          question = question,
          answer = "",
          partial = "",
          latencyMs = null,
          routeDebug = "",
          error = null,
      )
    }
    val goOn =
        try {
          if (_state.value.claudeMode) runClaude(question, startedAt) else runChatGpt(question, startedAt)
          true
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          turnFailed(e)
        }
    if (!goOn) return
    takeMicBack()
    val heard = _state.value.answer.isNotEmpty() || _state.value.error != null
    if (heard) listenAloud() else listen()
  }

  /** Returns false when the conversation cannot go on. */
  private suspend fun turnFailed(e: Exception): Boolean {
    if (e is AuthException) {
      fail(e.message ?: text(R.string.err_chatgpt))
      update { it.copy(signedIn = ChatGptAuth.isSignedIn(app)) }
      shutdown()
      return false
    }
    val limit = e is ApiException && e.status == 429
    fail(
        if (limit) text(R.string.err_limit)
        else if (_state.value.claudeMode) text(R.string.err_claude, e.message.orEmpty())
        else text(R.string.err_chatgpt_request, e.message.orEmpty()),
    )
    awaitMediaSwitch()
    // Errors are always spoken by the phone: the server itself may be down.
    phoneSay(spokenError(limit))
    delay(250)
    return true
  }

  // ---- Claude ----

  /** What the user adds to a question that Claude is already answering. */
  private class FollowUp {
    /** Somebody is speaking; recognized words complete [heard]. */
    val speech = CompletableDeferred<Unit>()
    val heard = CompletableDeferred<Unit>()
    val text = CompletableDeferred<String>()
    var retried = false
    var error: Int? = null
    private var last = ""
    private var silentSince = 0L

    fun onSpeechStart() {
      silentSince = 0
      speech.complete(Unit)
    }

    fun onSpeechEnd() {
      silentSince = SystemClock.elapsedRealtime()
    }

    /**
     * Whether words may still come, [elapsed] ms into the wait. Measured on 40 questions: real words
     * came by 3 s; noise used to hold the answer for the full 3 s, though the recognizer had long
     * given up on it.
     */
    fun mayGoOn(elapsed: Long): Boolean =
        when {
          text.isCompleted -> false // recognition is over
          !speech.isCompleted -> elapsed < CONTINUE_MS
          elapsed < CONTINUE_MS -> true
          silentSince > 0 && SystemClock.elapsedRealtime() - silentSince > CONTINUE_WORDS_MS -> false
          else -> elapsed < CONTINUE_MS + CONTINUE_SPEECH_MS
        }

    fun onPartial(value: String) {
      if (value.isBlank()) return
      last = value
      heard.complete(Unit)
    }

    fun onFinal(value: String) {
      onPartial(value)
      text.complete(last)
    }

    /** Recognition broke off: what was heard so far is all there is. */
    fun onEnd() {
      text.complete(last)
    }
  }

  private suspend fun runClaude(first: String, startedAt: Long) {
    val cut = cutNext
    cutNext = false
    var question = first
    var merges = 0
    while (true) {
      val follow =
          if (_state.value.continuePhrase && claudeActive() && merges < CONTINUE_MAX) FollowUp() else null
      val more = claudeTurn(question, cut, follow, startedAt) ?: return
      metric("continue", mapOf("chars" to more.length))
      merges += 1
      question = "$question $more".trim()
      log("The question continues: $question")
      update { it.copy(phase = Phase.THINKING, question = question, answer = "", partial = "", latencyMs = null) }
    }
  }

  /**
   * Asks at once and goes on listening meanwhile. Returns what the user added (the request is then
   * dropped and nothing has been said aloud), or null when the question has been answered.
   */
  private suspend fun claudeTurn(
      question: String,
      cut: Boolean,
      follow: FollowUp?,
      startedAt: Long,
  ): String? = coroutineScope {
    val quiet = CompletableDeferred<Unit>()
    val answer = launch { claudeAnswer(question, cut, quiet, startedAt) }
    if (follow != null) {
      // As soon as the user goes on, so that Claude does not act on half of a request.
      val more = hearMore(follow) { answer.cancel() }
      if (more != null) {
        answer.join()
        return@coroutineScope more
      }
    }
    startMediaSwitch()
    quiet.complete(Unit)
    answer.join()
    null
  }

  /** Null: the user is silent. */
  private suspend fun hearMore(follow: FollowUp, onHeard: () -> Unit): String? {
    followUp = follow
    try {
      delay(50) // this may run inside the recognizer's own callback
      stt?.start(speechLanguage())
      val startedAt = SystemClock.elapsedRealtime()
      fun elapsed() = SystemClock.elapsedRealtime() - startedAt
      while (!follow.heard.isCompleted && follow.mayGoOn(elapsed())) delay(30)
      val heard = follow.heard.isCompleted
      metric("follow", mapOf("heard" to heard, "speech" to follow.speech.isCompleted, "ms" to elapsed(),
          "late" to (elapsed() > CONTINUE_MS + 100), "retried" to follow.retried, "error" to follow.error))
      if (!heard) return null
      onHeard()
      return withTimeoutOrNull(CONTINUE_TEXT_MS) { follow.text.await() } ?: run {
        follow.onEnd()
        follow.text.await()
      }
    } catch (e: RuntimeException) {
      if (e is CancellationException) throw e
      log("Listening for more failed: ${e.message}")
      return null
    } finally {
      if (followUp === follow) {
        followUp = null
        stt?.cancel()
      }
      update { it.copy(partial = "") }
    }
  }

  /** [quiet] completes when it is certain that the user has finished: only then may Claude be heard. */
  private suspend fun claudeAnswer(
      question: String,
      cut: Boolean,
      quiet: CompletableDeferred<Unit>,
      startedAt: Long,
  ) = coroutineScope {
    // The camera is on demand only (phrases like "what do I see", or Claude asks for it).
    var jpeg: ByteArray? = null
    var cameraTried = false
    suspend fun takePhoto() {
      quiet.await()
      awaitMediaSwitch()
      jpeg = frameOnDemand()
      val preview = withContext(Dispatchers.Default) { jpeg?.let { Frames.preview(it) } }
      if (preview != null) update { it.copy(frame = preview, frameInfo = Frames.info) }
    }
    update { it.copy(frame = null, voiceDebug = "") }
    if (needsCamera(question)) {
      cameraTried = true
      takePhoto()
    }

    val sentences = Channel<String>(Channel.UNLIMITED)
    val streamed = AtomicBoolean(false)
    var textMs: Long? = null
    fun onSentence(sentence: String) {
      val clean = cleanForSpeech(sentence)
      if (clean.isEmpty()) return
      if (streamed.compareAndSet(false, true)) textMs = SystemClock.elapsedRealtime() - startedAt
      update { it.copy(answer = (it.answer + " " + clean).trim()) }
      sentences.trySend(clean)
    }

    // Slow answer (a web search takes up to ~20 s): a short phrase, so silence does not seem a failure.
    var fillerSpeaks = false
    val filler = launch {
      delay(FILLER_AFTER_MS)
      quiet.await()
      awaitMediaSwitch()
      if (streamed.get()) return@launch
      fillerSpeaks = true
      speakShort(fillerText())
    }
    // Let a started filler phrase finish: being cut off mid-word sounds worse.
    suspend fun endFiller() {
      if (!fillerSpeaks) filler.cancel()
      filler.join()
    }

    val speaker = launch {
      speakStream(sentences) {
        quiet.await()
        endFiller()
        awaitMediaSwitch()
        awaitGlassesSound()
        val latency = SystemClock.elapsedRealtime() - startedAt
        update { it.copy(phase = Phase.SPEAKING, latencyMs = latency) }
        metric("answer", mapOf("textMs" to textMs, "soundMs" to latency, "photo" to (jpeg != null)))
      }
    }

    val url = _state.value.serverUrl
    var reply = ClaudeServer.ask(url, question, jpeg, speechLanguage(), cut, ::onSentence)
    if (reply.needCamera && jpeg == null) {
      // Claude decided it cannot answer without a picture: take a frame and send it.
      log("Claude asked for the camera")
      // Already tried for this question: do not make the user wait twice.
      if (!cameraTried) takePhoto()
      val again =
          if (jpeg != null) spoken(R.string.ask_frame) else spoken(R.string.ask_no_frame, noFrameReason())
      reply = ClaudeServer.ask(url, again, jpeg, speechLanguage(), false, ::onSentence)
    }
    if (!streamed.get()) {
      // An older server sends the whole answer at once.
      val chunker = SentenceChunker()
      (chunker.push(reply.answer) + listOfNotNull(chunker.flush())).forEach { onSentence(it) }
    }
    sentences.close()
    update { it.copy(answer = reply.answer) }
    speaker.join()
    endFiller()
  }

  // ---- ChatGPT ----

  private suspend fun runChatGpt(question: String, startedAt: Long) {
    val jpeg = withContext(Dispatchers.Default) { acquireFrame() }
    val preview = withContext(Dispatchers.Default) { jpeg?.let { Frames.preview(it) } }
    update { it.copy(frame = preview, frameInfo = Frames.info) }
    if (jpeg == null) log("No frame from the glasses, answering without a picture")

    val answer = StringBuilder()
    val chunker = SentenceChunker()
    var spoke = false
    fun say(sentence: String) {
      val clean = cleanForSpeech(sentence)
      if (clean.isEmpty()) return
      if (!spoke) {
        spoke = true
        val latency = SystemClock.elapsedRealtime() - startedAt
        update { it.copy(phase = Phase.SPEAKING, latencyMs = latency) }
      }
      phoneSpeak(clean)
    }

    val settings = _state.value
    var forceRefresh = false
    var effort: String? = "low"
    var tries = 0
    while (true) {
      tries += 1
      try {
        val token = ChatGptAuth.accessToken(app, forceRefresh)
        val body =
            Responses.buildBody(
                model = settings.model,
                instructions = instructions(jpeg != null),
                history = history.toList(),
                question = question,
                jpeg = jpeg,
                reasoningEffort = effort,
            )
        Responses.stream(token, body).collect { delta ->
          answer.append(delta)
          update { it.copy(answer = answer.toString()) }
          chunker.push(delta).forEach { say(it) }
        }
        break
      } catch (e: ApiException) {
        val canRetry = tries < 3 && answer.isEmpty()
        if (canRetry && e.status == 401) {
          forceRefresh = true
          continue
        }
        // Not every model takes a reasoning effort; ask again without it.
        val aboutReasoning = (e.message ?: "").contains("reasoning", ignoreCase = true)
        if (canRetry && e.status == 400 && effort != null && aboutReasoning) {
          effort = null
          continue
        }
        throw e
      }
    }
    chunker.flush()?.let { say(it) }

    val text = answer.toString().trim()
    if (text.isNotEmpty()) {
      history.addLast(Turn(question, text))
      while (history.size > MAX_HISTORY) history.removeFirst()
    }
    awaitSpeechEnd()
  }

  // ---- A2DP experiment: HFP (glasses' mic) → A2DP during the answer → HFP again ----

  /** Claude + glasses' mic + the setting: release HFP right away, while the server thinks. */
  private fun startMediaSwitch() {
    mediaSwitch = null
    val s = _state.value
    if (!s.claudeMode) return
    if (!s.a2dpReply) {
      TapSession.setPlaying(true)
      return
    }
    if (!AudioRouter.isOnHeadset(app)) {
      TapSession.setPlaying(true)
      metric("audio_route", mapOf("step" to "skip", "why" to "mic not on glasses",
          "route" to AudioRouter.routeName(AudioRouter.mediaRoute(app))))
      return
    }
    if (!AudioRouter.hasA2dp(app)) {
      TapSession.setPlaying(true)
      log("A2DP: no A2DP output for the glasses, the answer stays on HFP")
      metric("audio_route", mapOf("step" to "skip", "why" to "no A2DP output"))
      return
    }
    mediaSwitch =
        scope.async {
          val (ms, route) = AudioRouter.releaseForPlayback(app)
          val name = AudioRouter.routeName(route)
          callAudio = false
          tts?.setCallAudio(false)
          TapSession.setPlaying(true)
          log("A2DP: mic released, route $name in $ms ms")
          metric("audio_route", mapOf("step" to "release", "ms" to ms, "route" to name,
              "sdk" to android.os.Build.VERSION.SDK_INT))
          update { it.copy(routeDebug = text(R.string.route_release, name, ms)) }
        }
  }

  private suspend fun awaitMediaSwitch() {
    mediaSwitch?.join()
  }

  /** After the answer, take the glasses' mic back for the next command. */
  private suspend fun backToGlassesMic() {
    val switch = mediaSwitch ?: return
    mediaSwitch = null
    switch.cancelAndJoin()
    if (!voiceActive) return
    val t0 = SystemClock.elapsedRealtime()
    val routed = AudioRouter.enable(app, MIC_WAIT_MS)
    if (!voiceActive) {
      AudioRouter.disable(app)
      return
    }
    val ms = SystemClock.elapsedRealtime() - t0
    callAudio = routed
    tts?.setCallAudio(routed)
    log("A2DP: glasses mic back in $ms ms (${if (routed) "HFP" else "failed, phone mic"})")
    metric("audio_route", mapOf("step" to "mic_back", "ms" to ms, "ok" to routed))
    if (!routed) {
      micMetric("back", false)
      nextReclaimAt = SystemClock.elapsedRealtime() + RECLAIM_PAUSE_MS
      glassesNotice()
    }
    update {
      val line = if (routed) R.string.route_mic_back else R.string.route_mic_lost
      it.copy(routeDebug = text(line, it.routeDebug, ms))
    }
  }

  /** Spoken in the recognition language; the text-to-speech voice cannot read another one. */
  private fun spokenError(limit: Boolean): String =
      spoken(if (limit) R.string.say_limit else R.string.say_failed)

  /** Why there is no photo, for Claude to explain. */
  private fun noFrameReason(): String {
    val why = cameraWhy.ifEmpty { spoken(R.string.why_unknown) }
    return lastBattery?.let { spoken(R.string.why_battery, why, it) } ?: why
  }

  /** Listening must not start while the answer is still playing, or it would hear itself. */
  private suspend fun awaitSpeechEnd() {
    delay(150)
    // A limit in case the engine never reports the end of the phrase.
    withTimeoutOrNull(90_000) { while (phoneSpeaking()) delay(100) }
    delay(250)
  }

  // ---- phone voice ----

  private fun phoneSpeak(text: String) {
    tts?.speak(text)
  }

  /** Phone voice with a check, waits for the end. If the engine is silent, recreates it and retries. */
  private suspend fun phoneSay(text: String): Boolean {
    val gen = speechGen
    if (tts?.say(text) == true) return true
    if (gen != speechGen) return false
    log("Phone voice is silent, restarting the engine")
    tts?.shutdown()
    tts = null
    val speech = ensureTts()
    withTimeoutOrNull(3000) { while (!speech.ready) delay(50) }
    if (gen != speechGen) return false
    speech.configure(speechLanguage(), callAudio, _state.value.ttsVoice)
    val ok = speech.say(text)
    log("Phone voice after the restart: ${if (ok) "ok" else "still silent"}")
    metric("voice", mapOf("step" to "phone_restart", "ok" to ok))
    return ok
  }

  private fun phoneSpeaking(): Boolean = tts?.isSpeaking == true

  // ---- natural voice through the server (Silero, Grok or Gemini); on any failure, the phone voice ----

  private fun stopSpeech() {
    speechGen += 1
    tts?.stop()
    livePlayer?.stop()
  }

  private fun liveVoiceOn(): Boolean =
      _state.value.liveVoice && claudeActive() && voiceFitsLanguage()

  /** Silero speaks Russian only; in other languages the phone speaks at once. */
  private fun voiceFitsLanguage(): Boolean =
      !ClaudeServer.russianOnly(_state.value.geminiVoice) ||
          speechLanguage().startsWith("ru", ignoreCase = true)

  private fun fillerText(): String = spoken(R.string.say_wait)

  private fun player(): LivePlayer = livePlayer ?: LivePlayer().also { livePlayer = it }

  /** Cache of short phrases, separate for each voice. */
  private fun liveKey(text: String) = "${_state.value.geminiVoice}|$text"

  /** Audio of a short phrase, complete, or null: then the phone says it. */
  private suspend fun fetchLive(text: String, timeoutMs: Int, keep: Boolean = false): LiveAudio? {
    liveCache[liveKey(text)]?.let { return it }
    var audio: LiveAudio? = null
    downloadLive(text, timeoutMs, stream = false) { audio = it }
    if (keep) audio?.let { liveCache[liveKey(text)] = it }
    return audio
  }

  /**
   * Gets the voice of [text] from the server. [onAudio] runs on the main thread as soon as there is
   * something to play; the function returns when the whole phrase has arrived or failed.
   */
  private suspend fun downloadLive(
      text: String,
      timeoutMs: Int,
      stream: Boolean,
      onAudio: (LiveAudio) -> Unit,
  ) {
    val s = _state.value
    val startedAt = SystemClock.elapsedRealtime()
    val first = CompletableDeferred<LiveAudio?>()
    var firstMs = 0L
    try {
      coroutineScope {
        launch { first.await()?.let(onAudio) }
        try {
          ClaudeServer.tts(s.serverUrl, text, s.geminiVoice, speechLanguage(), timeoutMs, stream) {
            firstMs = SystemClock.elapsedRealtime() - startedAt
            first.complete(it)
          }
        } finally {
          first.complete(null)
        }
      }
      val engine = first.await()?.engine.orEmpty()
      log("Live voice ($engine): sound in $firstMs ms, all in ${SystemClock.elapsedRealtime() - startedAt} ms")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      val ms = SystemClock.elapsedRealtime() - startedAt
      log("Live voice failed in $ms ms (${e.message})")
      metric("voice", mapOf("step" to "live_failed", "ms" to ms, "why" to e.message))
    }
  }

  /** Short phrase: natural voice if cached, otherwise the phone. Waits for the end. */
  private suspend fun speakShort(text: String) {
    val gen = speechGen
    val audio = if (liveVoiceOn()) liveCache[liveKey(text)] else null
    if (audio != null && player().play(audio, callAudio, replyDevice())) return
    if (gen != speechGen) return
    phoneSay(text)
    delay(250)
  }

  /**
   * Speaks an answer that is still arriving, waits for the end. Natural voice: the first part is
   * short so it starts sooner and plays while it is still arriving; the next ones are prepared
   * meanwhile. A part that is late or breaks off is said by the phone from its beginning. [beforeFirst] runs before the first sound.
   */
  private suspend fun speakStream(
      sentences: ReceiveChannel<String>,
      beforeFirst: suspend () -> Unit,
  ) = coroutineScope {
    val gen = speechGen
    val natural = liveVoiceOn()
    val ready = Channel<Pair<String, LiveAudio?>>(Channel.UNLIMITED)
    val fetcher = launch {
      var failures = 0
      var first = true
      // Strictly one by one: parallel requests compete for synthesis and the first phrase comes late.
      while (true) {
        val part = nextPart(sentences, first, natural) ?: break
        // Two failures in a row: the server is unavailable, stop waiting.
        // The part goes to the player with its first sound, the next one is asked for when it is all here.
        var sent = false
        if (natural && failures < 2) {
          val isFirst = first
          val askedAt = SystemClock.elapsedRealtime()
          downloadLive(part, if (first) LIVE_FIRST_MS else LIVE_REST_MS, stream = true) { audio ->
            sent = true
            ready.trySend(part to audio)
            if (isFirst) voiceStarted(audio.engine, SystemClock.elapsedRealtime() - askedAt)
          }
        }
        failures = if (sent) 0 else failures + 1
        if (!sent) ready.trySend(part to null)
        first = false
      }
      ready.close()
    }
    var started = false
    for ((part, audio) in ready) {
      if (!started) {
        started = true
        beforeFirst()
      }
      if (gen != speechGen) break
      if (audio != null) {
        if (player().play(audio, callAudio, replyDevice())) continue
        if (gen != speechGen) break
        log("Live voice did not play, phone voice")
      }
      if (!phoneSay(part) && gen == speechGen && natural) {
        // The phone is silent even after a restart: last attempt with the natural voice.
        fetchLive(part, LIVE_REST_MS)?.let { if (gen == speechGen) player().play(it, callAudio, replyDevice()) }
      }
    }
    fetcher.cancel()
    // Sound tail, so the mic does not hear the end of the answer; Bluetooth is up to 0.3 s behind.
    if (started) delay(maxOf(250L, livePlayer?.tailMs ?: 0L))
  }

  private fun voiceStarted(engine: String, ms: Long) {
    update { it.copy(voiceDebug = text(R.string.voice_started, engine, ms / 1000.0)) }
    metric("voice", mapOf("step" to "first", "voice" to engine, "ms" to ms))
  }

  /** Sentences for one voice request: whatever has arrived by now, or null at the end of the answer. */
  private suspend fun nextPart(
      sentences: ReceiveChannel<String>,
      first: Boolean,
      natural: Boolean,
  ): String? {
    val part = StringBuilder(sentences.receiveCatching().getOrNull() ?: return null)
    if (!natural) return part.toString()
    // Gemini has a daily limit on requests, so it waits for more: at most two requests per answer.
    val patient = ClaudeServer.scarce(_state.value.geminiVoice)
    val enough =
        when {
          patient -> if (first) GEMINI_FIRST_CHARS else Int.MAX_VALUE
          first -> LIVE_FIRST_CHARS
          else -> LIVE_PART_CHARS
        }
    while (part.length < enough) {
      val next =
          (if (patient) sentences.receiveCatching() else sentences.tryReceive()).getOrNull() ?: break
      part.append(' ').append(next)
    }
    return part.toString()
  }

  /** Runs off the main thread. Video frames are instant; a photo is sharper but takes longer. */
  private suspend fun acquireFrame(): ByteArray? {
    val photoFirst = _state.value.photoMode
    if (photoFirst) capturePhotoJpeg()?.let { return it }
    Frames.latestJpeg()?.let { return it }
    return if (photoFirst) null else capturePhotoJpeg()
  }

  private suspend fun capturePhotoJpeg(): ByteArray? {
    val video = stream ?: return null
    if (!streaming) return null
    var result: ByteArray? = null
    withTimeoutOrNull(PHOTO_TIMEOUT_MS) {
      video
          .capturePhoto()
          .onSuccess { photo ->
            result =
                when (photo) {
                  is PhotoData.Bitmap -> Frames.bitmapToJpeg(photo.bitmap)
                  is PhotoData.HEIC -> Frames.heicToJpeg(photo.data)
                }
          }
          .onFailure { error, _ -> log("Photo from the glasses: ${error.description}") }
    }
    return result
  }

  private fun instructions(hasImage: Boolean): String {
    val picture =
        if (hasImage) {
          "A frame from the glasses camera is attached to the question: it is what the user " +
              "sees right now. Use it when the question is about what is in front of them, and " +
              "do not describe it unasked. If what they ask about is not visible or not " +
              "legible in the frame, say so."
        } else {
          "There is no camera frame right now. If the question is about what is in front of " +
              "the user, say that you cannot see it."
        }
    return "You are a voice assistant in smart glasses. The user talks to you out loud and your " +
        "answer is read aloud. Answer in the language of the question, briefly and to the " +
        "point: one to three sentences unless asked for more. No lists, markup, emoji or links. " +
        picture
  }

  private fun cleanForSpeech(text: String): String =
      text.replace(Regex("[*#`_>|]"), "").replace(Regex("\\s+"), " ").trim()

  // ---- conversation: live voice ----

  private fun startLive() {
    scope.launch {
      val key = SecureStore.get(app, GEMINI_KEY)
      if (key == null) {
        fail(text(R.string.err_gemini_key))
        shutdown()
        return@launch
      }
      val wantGlasses = _state.value.glassesMic
      val onGlasses = AudioRouter.enableCall(app, wantGlasses)
      if (wantGlasses && !onGlasses) {
        log("Glasses audio unavailable over Bluetooth, using the phone")
      }
      if (voiceActive) connectLive(key)
    }
  }

  private fun connectLive(key: String) {
    live?.stop()
    val events = LiveEvents()
    val session =
        GeminiLive(
            apiKey = key,
            instructions = liveInstructions(),
            resumeHandle = if (liveAttempt == 0) liveHandle else null,
            fullSetup = liveAttempt < 2,
            bargeIn = _state.value.bargeIn,
            inputDevice = AudioRouter.inputDevice(app),
            callAudio = AudioRouter.isRouted,
            frameSource = { Frames.latestJpeg(LIVE_JPEG_QUALITY) },
            events = events,
        )
    events.owner = session
    live = session
    update { it.copy(phase = Phase.CONNECTING, partial = "") }
    session.start()
  }

  /** Session callbacks come from background threads; each is replayed on the main thread. */
  private class LiveEvents : GeminiLive.Events {
    var owner: GeminiLive? = null

    /** Drops callbacks from a session that has since been replaced or stopped. */
    private fun onMain(block: () -> Unit) {
      scope.launch { if (live === owner && voiceActive) block() }
    }

    override fun onReady() = onMain {
      liveDrops = 0
      liveTurnDone = true
      log(if (liveAttempt < 2) "Gemini Live connected" else "Gemini Live connected, basic setup")
      update { it.copy(phase = Phase.LISTENING, error = null) }
    }

    override fun onUserText(delta: String) = onMain {
      if (liveTurnDone) {
        liveTurnDone = false
        update { it.copy(question = delta, answer = "") }
      } else {
        update { it.copy(question = it.question + delta) }
      }
    }

    override fun onModelText(delta: String) = onMain {
      if (liveTurnDone) {
        liveTurnDone = false
        update { it.copy(question = "", answer = delta) }
      } else {
        update { it.copy(answer = it.answer + delta) }
      }
    }

    override fun onModelSpeaking(speaking: Boolean) = onMain {
      update { it.copy(phase = if (speaking) Phase.SPEAKING else Phase.LISTENING) }
    }

    override fun onTurnComplete() = onMain { liveTurnDone = true }

    override fun onResumeHandle(handle: String) = onMain { liveHandle = handle }

    override fun onGoAway() = onMain {
      // The server ends every connection after about ten minutes and says so in advance.
      val key = SecureStore.get(app, GEMINI_KEY)
      if (key != null) {
        log("Gemini is moving the conversation to a new connection")
        liveAttempt = 0
        connectLive(key)
      }
    }

    override fun onFrameSent(jpeg: ByteArray) {
      val preview = Frames.preview(jpeg)
      onMain { update { it.copy(frame = preview, frameInfo = Frames.info) } }
    }

    override fun onClosed(reason: String, wasReady: Boolean) = onMain {
      val key = SecureStore.get(app, GEMINI_KEY)
      if (key == null) {
        shutdown()
        return@onMain
      }
      val badKey =
          reason.contains("API key", ignoreCase = true) ||
              reason.contains("HTTP 401") ||
              reason.contains("HTTP 403")
      val outOfQuota =
          reason.contains("quota", ignoreCase = true) ||
              reason.contains("RESOURCE_EXHAUSTED") ||
              reason.contains("HTTP 429")
      when {
        badKey -> {
          fail(text(R.string.err_gemini_rejected, reason))
          shutdown()
        }
        outOfQuota -> {
          fail(text(R.string.err_gemini_quota, reason))
          shutdown()
        }
        // Refused before the session opened: retry with fewer options each time.
        !wasReady -> {
          liveAttempt += 1
          if (liveAttempt > 2) {
            fail(text(R.string.err_gemini_refused, reason))
            shutdown()
          } else {
            log("Gemini closed the connection ($reason), retrying with fewer options")
            connectLive(key)
          }
        }
        else -> {
          liveDrops += 1
          if (liveDrops > 5) {
            fail(text(R.string.err_gemini_drops, reason))
            shutdown()
          } else {
            log("Connection to Gemini lost ($reason), reconnecting")
            liveAttempt = 0
            val dropped = owner
            scope.launch {
              delay(400L * liveDrops)
              if (voiceActive && live === dropped) connectLive(key)
            }
          }
        }
      }
    }

    override fun onLog(message: String) {
      log(message)
    }
  }

  private fun liveInstructions(): String =
      "You are a voice assistant in smart glasses. You hear the user and see video from the " +
          "camera of their glasses: it is what is in front of them right now. Talk naturally " +
          "and briefly, like a person in conversation: one to three sentences unless asked " +
          "for more. Always answer in the language the user speaks to you. Use the video when " +
          "asked about what is visible, and do not describe it unasked. If what they ask " +
          "about is not visible or not legible, say so. Respond only to speech addressed to you."

  // ---- plumbing ----

  private fun prefs(): SharedPreferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** Text for the screen, in the language of the interface. */
  private fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

  /** Text to say aloud or to send to Claude, in the language of the conversation. */
  private fun spoken(id: Int, vararg args: Any): String = Languages.string(app, speechLanguage(), id, *args)

  private fun update(block: (UiState) -> UiState) {
    _state.update(block)
  }

  private fun fail(message: String) {
    log(message)
    endReason = message
    update { it.copy(error = message) }
  }

  /** Safe from any thread. The log is on screen because there is no other way to see inside. */
  fun log(message: String) {
    Log.i(TAG, message)
    val snapshot =
        synchronized(logLines) {
          logLines.addLast("${clock.format(Date())}  $message")
          while (logLines.size > MAX_LOG) logLines.removeFirst()
          logLines.toList()
        }
    update { it.copy(log = snapshot) }
  }
}
