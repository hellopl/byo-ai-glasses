package com.keonyrus.tupovision

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Accent = Color(0xFFD97757) // Claude coral
private val Muted = Color(0xFFA8A29E)
private val CardBg = Color(0xFF262422)
private val Background = Color(0xFF1A1918)
private val Warning = Color(0xFFFFB454)

class MainActivity : ComponentActivity() {

  private val androidPermissions =
      registerForActivityResult(RequestMultiplePermissions()) { Engine.refreshEnvironment() }

  // Camera access on the glasses is granted in the Meta AI app, which this launcher opens.
  private val permissionMutex = Mutex()
  private var permissionContinuation: CancellableContinuation<PermissionStatus>? = null
  private val wearablesPermission =
      registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        val status = result.getOrDefault(PermissionStatus.Denied)
        permissionContinuation?.resume(status)
        permissionContinuation = null
      }

  private suspend fun requestWearablesPermission(permission: Permission): PermissionStatus =
      permissionMutex.withLock {
        suspendCancellableCoroutine { continuation ->
          permissionContinuation = continuation
          continuation.invokeOnCancellation { permissionContinuation = null }
          wearablesPermission.launch(permission)
        }
      }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val state by Engine.state.collectAsStateWithLifecycle()
      MaterialTheme(
          colorScheme =
              darkColorScheme(
                  primary = Accent,
                  onPrimary = Color(0xFF1A1A1A),
                  background = Background,
                  surface = Background,
              )
      ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          Screen(
              state = state,
              onGrantPermissions = ::requestAndroidPermissions,
              onInstallMetaAi = ::openMetaAiInStore,
              onRegister = { Engine.register(this) },
              onUnregister = { Engine.unregister(this) },
              onSignIn = { Engine.signIn(this) },
              onStart = { Engine.start(::requestWearablesPermission) },
              onCopyLog = ::copyLog,
              onNotificationAccess = ::openNotificationAccess,
          )
        }
      }
    }
  }

  override fun onResume() {
    super.onResume()
    Engine.refreshEnvironment()
  }

  private fun requestAndroidPermissions() {
    val wanted = ArrayList<String>()
    wanted.addAll(Engine.REQUIRED_PERMISSIONS)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      wanted.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    androidPermissions.launch(wanted.toTypedArray())
  }

  private fun openMetaAiInStore() {
    val page = "details?id=com.facebook.stella"
    try {
      startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://$page")))
    } catch (e: Exception) {
      startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/$page")))
    }
  }

  private fun openNotificationAccess() {
    runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
  }

  private fun copyLog() {
    val clipboard = getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("Claude Glasses log", Engine.logText()))
  }
}

// ---------------------------------------------------------------------------------------------
// Claude Glasses UI. The main mode is Claude on the user's own server; Gemini Live and ChatGPT are
// tucked away under "More" as backup engines.
// ---------------------------------------------------------------------------------------------

private enum class AiEngine { CLAUDE, GEMINI, CHATGPT }

private fun UiState.engine(): AiEngine =
    when {
      liveMode -> AiEngine.GEMINI
      claudeMode -> AiEngine.CLAUDE
      else -> AiEngine.CHATGPT
    }

private fun selectEngine(engine: AiEngine) {
  when (engine) {
    AiEngine.CLAUDE -> {
      Engine.setLiveMode(false)
      Engine.setClaudeMode(true)
    }
    AiEngine.GEMINI -> Engine.setLiveMode(true)
    AiEngine.CHATGPT -> {
      Engine.setLiveMode(false)
      Engine.setClaudeMode(false)
    }
  }
}

@Composable
private fun phaseText(phase: Phase): String =
    stringResource(
        when (phase) {
          Phase.IDLE -> R.string.phase_idle
          Phase.CONNECTING -> R.string.phase_connecting
          Phase.LISTENING -> R.string.phase_listening
          Phase.THINKING -> R.string.phase_thinking
          Phase.SPEAKING -> R.string.phase_speaking
          Phase.PAUSED -> R.string.phase_paused
        },
    )

@Composable
private fun Screen(
    state: UiState,
    onGrantPermissions: () -> Unit,
    onInstallMetaAi: () -> Unit,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
    onSignIn: () -> Unit,
    onStart: () -> Unit,
    onCopyLog: () -> Unit,
    onNotificationAccess: () -> Unit,
) {
  Column(
      modifier =
          Modifier.fillMaxSize()
              .safeDrawingPadding()
              .verticalScroll(rememberScrollState())
              .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Header(state)

    val error = state.error
    if (error != null) {
      Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Color(0xFF3A2A22)),
      ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(error, color = Warning)
          TextButton(onClick = { Engine.clearError() }) { Text(stringResource(R.string.got_it)) }
        }
      }
    }

    ConversationCard(state, onStart)
    SetupCard(state, onGrantPermissions, onInstallMetaAi, onRegister, onNotificationAccess)
    LaunchCard(state, onNotificationAccess)
    if (state.engine() == AiEngine.CLAUDE) ClaudeCard(state)
    VoiceCard(state)
    AdvancedCard(state, onUnregister, onSignIn, onCopyLog)
    HelpCard()
    Text(
        stringResource(R.string.version, Engine.versionName()),
        style = MaterialTheme.typography.bodySmall,
        color = Muted,
        modifier = Modifier.align(Alignment.CenterHorizontally),
    )
  }
}

@Composable
private fun Header(state: UiState) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Box(
        modifier = Modifier.size(52.dp).clip(CircleShape).background(Accent),
        contentAlignment = Alignment.Center,
    ) {
      Image(
          painter = painterResource(R.drawable.ic_launcher_foreground),
          contentDescription = null,
          modifier = Modifier.size(78.dp),
      )
    }
    Spacer(Modifier.width(14.dp))
    Column {
      Text("Claude Glasses", style = MaterialTheme.typography.headlineSmall)
      val subtitle =
          when {
            state.running -> phaseText(state.phase)
            state.standby -> stringResource(R.string.header_standby)
            state.registered -> stringResource(R.string.header_linked)
            else -> stringResource(R.string.header_setup)
          }
      Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Muted)
      state.glassesBattery?.let { level ->
        Text(
            stringResource(
                if (state.glassesCharging) R.string.glasses_level_charging else R.string.glasses_level,
                level,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = if (level <= 20 && !state.glassesCharging) Warning else Muted,
        )
      }
    }
  }
}

@Composable
private fun ConversationCard(state: UiState, onStart: () -> Unit) {
  val engineReady =
      when (state.engine()) {
        AiEngine.GEMINI -> state.geminiKeySet
        AiEngine.CLAUDE -> state.serverUrl.isNotBlank()
        AiEngine.CHATGPT -> state.signedIn
      }
  val ready = engineReady && state.registered && state.permissionsGranted
  Section(null) {
    Button(
        onClick = { if (state.running) Engine.stop() else onStart() },
        enabled = state.running || ready,
        shape = RoundedCornerShape(18.dp),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = if (state.running) Color(0xFF3B3836) else Accent,
                contentColor = if (state.running) Color.White else Color(0xFF1A1A1A),
            ),
        modifier = Modifier.fillMaxWidth().height(64.dp),
    ) {
      Text(
          if (state.running) stringResource(R.string.stop) else stringResource(R.string.talk),
          style = MaterialTheme.typography.titleMedium,
      )
    }
    if (!ready && !state.running) {
      Text(
          stringResource(R.string.finish_setup),
          style = MaterialTheme.typography.bodySmall,
          color = Muted,
      )
    }
    if (state.running) {
      Text(phaseText(state.phase), style = MaterialTheme.typography.titleMedium, color = Accent)
    }
    if (state.partial.isNotEmpty()) Text("… ${state.partial}", color = Muted)
    if (state.question.isNotEmpty()) Bubble(state.question, mine = true)
    if (state.answer.isNotEmpty()) Bubble(state.answer, mine = false)
    val latency = state.latencyMs
    if (latency != null) {
      Text(
          stringResource(R.string.first_sound, latency / 1000.0) +
              (if (state.routeDebug.isNotEmpty()) " · ${state.routeDebug}" else ""),
          style = MaterialTheme.typography.bodySmall,
          color = Muted,
      )
    }
    val frame = state.frame
    if (frame != null) {
      Image(
          bitmap = frame.asImageBitmap(),
          contentDescription = stringResource(R.string.frame_description),
          modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(14.dp)),
          contentScale = ContentScale.Fit,
      )
    }
  }
}

@Composable
private fun Bubble(text: String, mine: Boolean) {
  Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
  ) {
    Text(
        text,
        modifier =
            Modifier.clip(RoundedCornerShape(16.dp))
                .background(if (mine) Color(0xFF3B3836) else Color(0xFF4A3329))
                .padding(horizontal = 14.dp, vertical = 10.dp),
    )
  }
}

/** Setup steps, visible only while something is not ready. */
@Composable
private fun SetupCard(
    state: UiState,
    onGrantPermissions: () -> Unit,
    onInstallMetaAi: () -> Unit,
    onRegister: () -> Unit,
    onNotificationAccess: () -> Unit,
) {
  val needsServer = state.engine() == AiEngine.CLAUDE && state.serverUrl.isBlank()
  if (state.permissionsGranted && state.metaInstalled && state.registered && !needsServer) return
  Section(stringResource(R.string.setup)) {
    StatusLine(state.permissionsGranted, stringResource(R.string.setup_permissions))
    if (!state.permissionsGranted) {
      OutlinedButton(onClick = onGrantPermissions) { Text(stringResource(R.string.grant_permissions)) }
    }
    StatusLine(state.metaInstalled, stringResource(R.string.setup_meta))
    if (!state.metaInstalled) {
      OutlinedButton(onClick = onInstallMetaAi) { Text(stringResource(R.string.open_meta)) }
    }
    StatusLine(!needsServer, stringResource(R.string.setup_server))
    StatusLine(state.registered, stringResource(R.string.setup_linked, state.registration))
    if (!state.registered) {
      OutlinedButton(onClick = onRegister, enabled = state.permissionsGranted) {
        Text(stringResource(R.string.link_glasses))
      }
      Text(
          stringResource(R.string.link_hint),
          style = MaterialTheme.typography.bodySmall,
          color = Muted,
      )
    }
  }
}

@Composable
private fun LaunchCard(state: UiState, onNotificationAccess: () -> Unit) {
  Section(stringResource(R.string.launch)) {
    SettingSwitch(
        title = stringResource(R.string.launch_switch),
        subtitle =
            stringResource(R.string.launch_hint) +
                if (state.standbyAudio.isNotEmpty()) "\n" + stringResource(R.string.launch_watching, state.standbyAudio)
                else "",
        checked = state.standby,
        enabled = true,
        onChange = { Engine.setStandby(it) },
    )
    if (!state.mediaAccess) {
      OutlinedButton(onClick = onNotificationAccess) { Text(stringResource(R.string.grant_notifications)) }
      Text(
          stringResource(R.string.notifications_hint),
          style = MaterialTheme.typography.bodySmall,
          color = Muted,
      )
    }
    SettingSwitch(
        title = stringResource(R.string.trigger_only),
        subtitle = stringResource(R.string.trigger_only_hint),
        checked = state.triggerOnly,
        enabled = true,
        onChange = { Engine.setTriggerOnly(it) },
    )
  }
}

@Composable
private fun ClaudeCard(state: UiState) {
  Section("Claude") {
    OutlinedTextField(
        value = state.serverUrl,
        onValueChange = { Engine.setServerUrl(it) },
        label = { Text(stringResource(R.string.server)) },
        supportingText = {
          Text(
              if (state.serverTokenSet) stringResource(R.string.server_token_saved)
              else stringResource(R.string.server_paste),
          )
        },
        singleLine = true,
        enabled = !state.running,
        modifier = Modifier.fillMaxWidth(),
    )
    Row {
      OutlinedButton(
          onClick = { Engine.checkServer() },
          enabled = state.serverUrl.isNotBlank(),
      ) {
        Text(stringResource(R.string.check_connection))
      }
      if (state.serverTokenSet) {
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = { Engine.clearServerToken() }) { Text(stringResource(R.string.delete_token)) }
      }
    }
    if (state.serverStatus.isNotEmpty()) {
      Text(state.serverStatus, style = MaterialTheme.typography.bodySmall)
    }
    SettingSwitch(
        title = stringResource(R.string.continue_phrase),
        subtitle = stringResource(R.string.continue_phrase_hint),
        checked = state.continuePhrase,
        enabled = !state.running,
        onChange = { Engine.setContinuePhrase(it) },
    )
    SettingSwitch(
        title = stringResource(R.string.auto_stop),
        subtitle = stringResource(R.string.auto_stop_hint),
        checked = state.autoStop,
        enabled = !state.running,
        onChange = { Engine.setAutoStop(it) },
    )
    SettingSwitch(
        title = stringResource(R.string.photo_session),
        subtitle =
            stringResource(R.string.photo_session_hint),
        checked = state.sessionOnDemand,
        enabled = !state.running,
        onChange = { Engine.setSessionOnDemand(it) },
    )
    Text(
        stringResource(R.string.camera_hint),
        style = MaterialTheme.typography.bodySmall,
        color = Muted,
    )
    val uri = LocalUriHandler.current
    Row {
      OutlinedButton(onClick = { Engine.resetClaude() }) { Text(stringResource(R.string.new_conversation)) }
      Spacer(Modifier.width(8.dp))
      OutlinedButton(onClick = { uri.openUri(state.serverUrl.trimEnd('/') + "/battery" + if (state.serverTokenSet) "#" + ClaudeServer.token else "") }) {
        Text(stringResource(R.string.battery))
      }
    }
  }
}

@Composable
private fun VoiceCard(state: UiState) {
  Section(stringResource(R.string.voice)) {
    Picker(
        label = stringResource(R.string.speech_language),
        current = state.language,
        defaultLabel = stringResource(R.string.as_phone_language, Languages.name(Languages.ofPhone(LocalContext.current))),
        options = Languages.options,
        enabled = !state.running,
        onPick = { Engine.setLanguage(it) },
    )
    Text(
        stringResource(R.string.speech_language_hint),
        style = MaterialTheme.typography.bodySmall,
        color = Muted,
    )
    SettingSwitch(
        title = stringResource(R.string.glasses_mic),
        subtitle = stringResource(R.string.glasses_mic_hint),
        checked = state.glassesMic,
        enabled = !state.running,
        onChange = { Engine.setGlassesMic(it) },
    )
    if (state.glassesMic) {
      SettingSwitch(
          title = stringResource(R.string.a2dp),
          subtitle =
              stringResource(R.string.a2dp_hint),
          checked = state.a2dpReply,
          enabled = !state.running,
          onChange = { Engine.setA2dpReply(it) },
      )
    }
    SettingSwitch(
        title = stringResource(R.string.live_voice),
        subtitle =
            stringResource(R.string.live_voice_hint),
        checked = state.liveVoice,
        enabled = !state.running,
        onChange = { Engine.setLiveVoice(it) },
    )
    if (state.liveVoice) {
      Picker(
          label = stringResource(R.string.live_voice_picker),
          current = state.geminiVoice,
          defaultLabel = "Eugene",
          options = ClaudeServer.VOICES.map { (id, name) -> id to stringResource(name) },
          enabled = !state.running,
          onPick = { Engine.setGeminiVoice(it) },
      )
    }
    if (state.ttsEngines.size > 1) {
      Picker(
          label = stringResource(R.string.tts_engine),
          current = state.ttsEngine,
          defaultLabel = stringResource(R.string.as_on_phone),
          options = state.ttsEngines,
          enabled = !state.running,
          onPick = { Engine.setTtsEngine(it) },
      )
    }
    Picker(
        label = if (state.liveVoice) stringResource(R.string.tts_voice_backup) else stringResource(R.string.tts_voice),
        current = state.ttsVoice,
        defaultLabel = stringResource(R.string.by_default),
        options = state.ttsVoices,
        enabled = !state.running,
        onPick = { Engine.setTtsVoice(it) },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
      if (state.liveVoice) {
        OutlinedButton(onClick = { Engine.previewVoice(live = true) }, enabled = !state.running) {
          Text(stringResource(R.string.preview_live))
        }
        Spacer(Modifier.width(8.dp))
      }
      OutlinedButton(onClick = { Engine.previewVoice() }, enabled = !state.running) {
        Text(if (state.liveVoice) stringResource(R.string.preview_phone) else stringResource(R.string.preview))
      }
    }
    Text(
        stringResource(R.string.voices_hint),
        style = MaterialTheme.typography.bodySmall,
        color = Muted,
    )
    OutlinedTextField(
        value = state.wakeWord,
        onValueChange = { Engine.setWakeWord(it) },
        label = { Text(stringResource(R.string.wake_word)) },
        supportingText = { Text(stringResource(R.string.wake_word_hint)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun AdvancedCard(
    state: UiState,
    onUnregister: () -> Unit,
    onSignIn: () -> Unit,
    onCopyLog: () -> Unit,
) {
  var open by remember { mutableStateOf(false) }
  Section(null) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(stringResource(R.string.more), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
      Text(if (open) "▲" else "▼", color = Muted)
    }
    if (!open) return@Section

    if (Languages.canPickAppLanguage) {
      val context = LocalContext.current
      Picker(
          label = stringResource(R.string.app_language),
          current = Languages.appLanguage(context),
          defaultLabel = stringResource(R.string.as_on_phone),
          options = Languages.interfaceOptions,
          enabled = !state.running,
          onPick = { Languages.setAppLanguage(context, it) },
      )
    }

    // Engine
    Text(stringResource(R.string.ai_engine), style = MaterialTheme.typography.titleSmall)
    EngineOption(state, AiEngine.CLAUDE, stringResource(R.string.engine_claude))
    EngineOption(state, AiEngine.GEMINI, stringResource(R.string.engine_gemini))
    EngineOption(state, AiEngine.CHATGPT, stringResource(R.string.engine_chatgpt))

    when (state.engine()) {
      AiEngine.CLAUDE -> {
        Text(stringResource(R.string.engine_claude_hint), style = MaterialTheme.typography.bodySmall, color = Muted)
      }
      AiEngine.GEMINI -> {
        StatusLine(state.geminiKeySet, stringResource(R.string.gemini_key_saved))
        if (state.geminiKeySet) {
          TextButton(onClick = { Engine.clearGeminiKey() }) { Text(stringResource(R.string.delete_key)) }
        } else {
          var draft by remember { mutableStateOf("") }
          OutlinedTextField(
              value = draft,
              onValueChange = { draft = it },
              label = { Text(stringResource(R.string.gemini_key)) },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
              modifier = Modifier.fillMaxWidth(),
          )
          Button(
              onClick = {
                Engine.setGeminiKey(draft)
                draft = ""
              },
              enabled = draft.isNotBlank(),
          ) {
            Text(stringResource(R.string.save_key))
          }
        }
        SettingSwitch(
            title = stringResource(R.string.barge_in),
            subtitle = stringResource(R.string.barge_in_hint),
            checked = state.bargeIn,
            enabled = !state.running,
            onChange = { Engine.setBargeIn(it) },
        )
      }
      AiEngine.CHATGPT -> {
        StatusLine(state.signedIn, stringResource(R.string.chatgpt_connected))
        if (state.signedIn) {
          var expanded by remember { mutableStateOf(false) }
          Box {
            OutlinedButton(onClick = { expanded = true }) { Text(stringResource(R.string.model, state.model)) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
              state.models.forEach { id ->
                DropdownMenuItem(
                    text = { Text(id) },
                    onClick = {
                      Engine.setModel(id)
                      expanded = false
                    },
                )
              }
            }
          }
          TextButton(onClick = { Engine.signOut() }) { Text(stringResource(R.string.sign_out)) }
        } else {
          Button(onClick = onSignIn) { Text(stringResource(R.string.sign_in)) }
        }
        SettingSwitch(
            title = stringResource(R.string.photo_mode),
            subtitle = stringResource(R.string.photo_mode_hint),
            checked = state.photoMode,
            enabled = !state.running,
            onChange = { Engine.setPhotoMode(it) },
        )
      }
    }

    HorizontalDivider(color = Color(0xFF3B3836))
    Text(stringResource(R.string.glasses_and_spotify), style = MaterialTheme.typography.titleSmall)
    StatusLine(state.registered, stringResource(R.string.link_state, state.registration))
    if (state.registered) {
      StatusLine(state.hasActiveDevice, stringResource(R.string.glasses_online, state.deviceCount))
      TextButton(onClick = onUnregister) { Text(stringResource(R.string.unlink)) }
    }
    OutlinedTextField(
        value = state.triggerPackage,
        onValueChange = { Engine.setTriggerPackage(it.trim()) },
        label = { Text(stringResource(R.string.trigger_app)) },
        supportingText = { Text(stringResource(R.string.trigger_app_hint)) },
        singleLine = true,
        enabled = !state.standby,
        modifier = Modifier.fillMaxWidth(),
    )
    if (state.running) {
      Text(
          stringResource(R.string.session_line, state.sessionState, state.streamState, state.frameInfo),
          style = MaterialTheme.typography.bodySmall,
          color = Muted,
      )
    }

    HorizontalDivider(color = Color(0xFF3B3836))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.log), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
      TextButton(onClick = onCopyLog) { Text(stringResource(R.string.copy)) }
    }
    Text(
        state.log.takeLast(60).joinToString("\n"),
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        color = Muted,
    )
  }
}

/** Questions go to the GitHub issues of the repository this build came from. */
@Composable
private fun HelpCard() {
  if (BuildConfig.ISSUES_REPO.isEmpty()) return
  val uri = LocalUriHandler.current
  fun open(template: String) {
    val fields =
        mapOf(
            "template" to template,
            "app" to Engine.versionName(),
            "phone" to "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
        )
    val query = fields.map { (key, value) -> key + "=" + Uri.encode(value) }.joinToString("&")
    runCatching { uri.openUri("https://github.com/${BuildConfig.ISSUES_REPO}/issues/new?$query") }
  }
  Section(stringResource(R.string.help)) {
    Text(stringResource(R.string.help_hint), style = MaterialTheme.typography.bodySmall, color = Muted)
    Row {
      OutlinedButton(onClick = { open("question.yml") }) { Text(stringResource(R.string.help_question)) }
      Spacer(Modifier.width(8.dp))
      OutlinedButton(onClick = { open("bug.yml") }) { Text(stringResource(R.string.help_problem)) }
    }
  }
}

@Composable
private fun EngineOption(state: UiState, engine: AiEngine, label: String) {
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .clickable(enabled = !state.running) { selectEngine(engine) }
              .padding(vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(
        selected = state.engine() == engine,
        onClick = { selectEngine(engine) },
        enabled = !state.running,
    )
    Text(label, style = MaterialTheme.typography.bodyMedium)
  }
}

@Composable
private fun Section(title: String?, content: @Composable ColumnScope.() -> Unit) {
  Card(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(20.dp),
      colors = CardDefaults.cardColors(containerColor = CardBg),
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
      content()
    }
  }
}

/** A choice from a list; the empty value stands for "default". */
@Composable
private fun Picker(
    label: String,
    current: String,
    defaultLabel: String,
    options: List<Pair<String, String>>,
    enabled: Boolean,
    onPick: (String) -> Unit,
) {
  var open by remember { mutableStateOf(false) }
  val shown = options.firstOrNull { it.first == current }?.second ?: if (current.isEmpty()) defaultLabel else current
  Column {
    Text(label, style = MaterialTheme.typography.bodySmall, color = Muted)
    Box {
      OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(shown, maxLines = 2)
      }
      DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        DropdownMenuItem(text = { Text(defaultLabel) }, onClick = { open = false; onPick("") })
        options.forEach { (value, text) ->
          DropdownMenuItem(text = { Text(text) }, onClick = { open = false; onPick(value) })
        }
      }
    }
  }
}

@Composable
private fun StatusLine(ok: Boolean, text: String) {
  Text((if (ok) "✓ " else "○ ") + text, color = if (ok) Accent else Muted)
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Muted)
    }
    Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
  }
}
