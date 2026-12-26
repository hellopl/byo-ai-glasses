package com.keonyrus.tupovision

import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Page(val title: Int) {
  TALK(R.string.app_name),
  SETTINGS(R.string.settings),
  VOICE(R.string.voice),
  CLAUDE(R.string.engine_claude_short),
  LAUNCH(R.string.launch),
  GLASSES(R.string.glasses_title),
  ENGINE(R.string.ai_engine),
  LOG(R.string.log);

  /** Where "back" leads. */
  val parent: Page
    get() = if (this == SETTINGS) TALK else SETTINGS
}

@Composable
fun SettingsPage(page: Page, state: UiState, actions: AppActions, go: (Page) -> Unit) {
  Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(onClick = { go(page.parent) }) {
        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
      }
      Text(
          stringResource(page.title),
          style = MaterialTheme.typography.titleLarge,
          modifier = Modifier.weight(1f).padding(start = 4.dp),
      )
      if (page == Page.LOG) {
        IconButton(onClick = actions.copyLog) {
          Icon(painterResource(R.drawable.ic_copy), contentDescription = stringResource(R.string.copy))
        }
      }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
      when (page) {
        Page.TALK, Page.SETTINGS -> Overview(state, go)
        Page.VOICE -> VoicePage(state)
        Page.CLAUDE -> ClaudePage(state)
        Page.LAUNCH -> LaunchPage(state, actions)
        Page.GLASSES -> GlassesPage(state, actions)
        Page.ENGINE -> EnginePage(state, actions)
        Page.LOG -> LogPage(state)
      }
    }
  }
}

@Composable
private fun engineName(engine: AiEngine) =
    when (engine) {
      AiEngine.CLAUDE -> "Claude"
      AiEngine.GEMINI -> "Gemini Live"
      AiEngine.CHATGPT -> "ChatGPT"
    }

@Composable
private fun Overview(state: UiState, go: (Page) -> Unit) {
  val context = LocalContext.current
  val on = stringResource(R.string.state_on)
  val off = stringResource(R.string.state_off)
  val voiceName =
      ClaudeServer.VOICES.firstOrNull { it.first == state.geminiVoice.ifEmpty { ClaudeServer.DEFAULT_GEMINI_VOICE } }
          ?.let { stringResource(it.second).substringBefore(":") }
  Group {
    row {
      LinkRow(
          stringResource(R.string.voice),
          if (state.liveVoice) voiceName else stringResource(R.string.preview_phone),
          R.drawable.ic_voice,
      ) { go(Page.VOICE) }
    }
    row {
      LinkRow(
          "Claude",
          state.serverUrl.removePrefix("http://").ifBlank { stringResource(R.string.not_set) },
          R.drawable.ic_server,
      ) { go(Page.CLAUDE) }
    }
    row {
      LinkRow(stringResource(R.string.launch), if (state.standby) on else off, R.drawable.ic_touch) { go(Page.LAUNCH) }
    }
    row {
      LinkRow(
          stringResource(R.string.glasses_title),
          state.glassesBattery?.let {
            stringResource(if (state.glassesCharging) R.string.glasses_level_charging else R.string.glasses_level, it)
          } ?: stringResource(if (state.registered) R.string.header_linked else R.string.glasses_not_linked),
          R.drawable.ic_glasses,
      ) { go(Page.GLASSES) }
    }
  }
  Group(stringResource(R.string.group_app)) {
    if (Languages.canPickAppLanguage) {
      row {
        PickerRow(
            stringResource(R.string.app_language),
            Languages.appLanguage(context),
            stringResource(R.string.as_on_phone),
            Languages.interfaceOptions,
            enabled = !state.running,
            icon = R.drawable.ic_language,
        ) {
          Languages.setAppLanguage(context, it)
        }
      }
    }
    row {
      LinkRow(stringResource(R.string.ai_engine), engineName(state.engine()), R.drawable.ic_tune) { go(Page.ENGINE) }
    }
    if (state.engine() == AiEngine.CLAUDE && state.serverUrl.isNotBlank()) {
      row {
        val uri = LocalUriHandler.current
        LinkRow(stringResource(R.string.diary), stringResource(R.string.diary_hint), R.drawable.ic_new_chat) {
          val token = if (state.serverTokenSet) "#" + ClaudeServer.token else ""
          runCatching { uri.openUri(state.serverUrl.trimEnd('/') + "/diary" + token) }
        }
      }
    }
    row { LinkRow(stringResource(R.string.log), icon = R.drawable.ic_log) { go(Page.LOG) } }
    row {
      // When there is a newer version, the button to install it is on the main screen.
      val newer = state.appUpdate?.let { stringResource(R.string.update_to, it.version) }
      LinkRow(
          stringResource(R.string.update_check),
          newer ?: state.updateStatus.ifEmpty { stringResource(R.string.version, Engine.versionName()) },
          R.drawable.ic_update,
      ) {
        if (newer != null) go(Page.TALK) else Engine.checkForUpdate(asked = true)
      }
    }
  }
  HelpGroup()
}

/** Questions go to the GitHub issues of the repository this build came from. */
@Composable
private fun HelpGroup() {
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
  Group(stringResource(R.string.help)) {
    row { LinkRow(stringResource(R.string.help_question), icon = R.drawable.ic_help) { open("question.yml") } }
    row { LinkRow(stringResource(R.string.help_problem), icon = R.drawable.ic_warning) { open("bug.yml") } }
    row { Tile { Hint(stringResource(R.string.help_hint)) } }
  }
}

@Composable
private fun VoicePage(state: UiState) {
  val idle = !state.running
  Group(stringResource(R.string.group_answer)) {
    row {
      SwitchRow(
          stringResource(R.string.live_voice),
          stringResource(R.string.live_voice_hint),
          state.liveVoice,
          idle,
      ) {
        Engine.setLiveVoice(it)
      }
    }
    if (state.liveVoice) {
      row {
        val voices = ClaudeServer.VOICES.map { (id, name) -> id to stringResource(name) }
        PickerRow(
            stringResource(R.string.live_voice_picker),
            state.geminiVoice,
            voices.first { it.first == ClaudeServer.DEFAULT_GEMINI_VOICE }.second,
            voices,
            idle,
        ) {
          Engine.setGeminiVoice(it)
        }
      }
    }
    if (state.ttsEngines.size > 1) {
      row {
        PickerRow(
            stringResource(R.string.tts_engine),
            state.ttsEngine,
            stringResource(R.string.as_on_phone),
            state.ttsEngines,
            idle,
        ) {
          Engine.setTtsEngine(it)
        }
      }
    }
    row {
      PickerRow(
          stringResource(if (state.liveVoice) R.string.tts_voice_backup else R.string.tts_voice),
          state.ttsVoice,
          stringResource(R.string.by_default),
          state.ttsVoices,
          idle,
      ) {
        Engine.setTtsVoice(it)
      }
    }
    row {
      Tile {
        Text(stringResource(R.string.preview_title), style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          if (state.liveVoice) {
            FilledTonalButton(onClick = { Engine.previewVoice(live = true) }, enabled = idle) {
              Text(stringResource(R.string.preview_live))
            }
          }
          FilledTonalButton(onClick = { Engine.previewVoice() }, enabled = idle) {
            Text(stringResource(if (state.liveVoice) R.string.preview_phone else R.string.preview))
          }
        }
        Hint(stringResource(R.string.voices_hint))
      }
    }
  }
  Group(stringResource(R.string.group_sound)) {
    row {
      SwitchRow(stringResource(R.string.glasses_mic), stringResource(R.string.glasses_mic_hint), state.glassesMic, idle) {
        Engine.setGlassesMic(it)
      }
    }
    if (state.glassesMic) {
      row {
        SwitchRow(stringResource(R.string.a2dp), stringResource(R.string.a2dp_hint), state.a2dpReply, idle) {
          Engine.setA2dpReply(it)
        }
      }
    }
  }
  Group(stringResource(R.string.group_recognition)) {
    row {
      PickerRow(
          stringResource(R.string.speech_language),
          state.language,
          stringResource(R.string.as_phone_language, Languages.name(Languages.ofPhone(LocalContext.current))),
          Languages.options,
          idle,
      ) {
        Engine.setLanguage(it)
      }
    }
    row {
      Tile {
        Field(state.wakeWord, R.string.wake_word, stringResource(R.string.wake_word_hint)) { Engine.setWakeWord(it) }
      }
    }
  }
}

@Composable
private fun Field(value: String, label: Int, hint: String, enabled: Boolean = true, onChange: (String) -> Unit) {
  OutlinedTextField(
      value = value,
      onValueChange = onChange,
      label = { Text(stringResource(label)) },
      supportingText = { Text(hint) },
      singleLine = true,
      enabled = enabled,
      shape = MaterialTheme.shapes.medium,
      modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
private fun ClaudePage(state: UiState) {
  val idle = !state.running
  Group(stringResource(R.string.group_server)) {
    row {
      Tile {
        Field(
            state.serverUrl,
            R.string.server,
            stringResource(if (state.serverTokenSet) R.string.server_token_saved else R.string.server_paste),
            idle,
        ) {
          Engine.setServerUrl(it)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilledTonalButton(onClick = { Engine.checkServer() }, enabled = state.serverUrl.isNotBlank()) {
            Text(stringResource(R.string.check_connection))
          }
          if (state.serverTokenSet) {
            TextButton(onClick = { Engine.clearServerToken() }) { Text(stringResource(R.string.delete_token)) }
          }
        }
        if (state.serverStatus.isNotEmpty()) Text(state.serverStatus, style = MaterialTheme.typography.bodyMedium)
      }
    }
  }
  Group(stringResource(R.string.notification_channel)) {
    row {
      SwitchRow(
          stringResource(R.string.continue_phrase),
          stringResource(R.string.continue_phrase_hint),
          state.continuePhrase,
          idle,
      ) {
        Engine.setContinuePhrase(it)
      }
    }
    row {
      Tile {
        FilledTonalButton(onClick = { Engine.resetClaude() }) { Text(stringResource(R.string.new_conversation)) }
      }
    }
  }
  Group(stringResource(R.string.group_battery)) {
    row {
      SwitchRow(stringResource(R.string.auto_stop), stringResource(R.string.auto_stop_hint), state.autoStop, idle) {
        Engine.setAutoStop(it)
      }
    }
    row {
      SwitchRow(
          stringResource(R.string.photo_session),
          stringResource(R.string.photo_session_hint),
          state.sessionOnDemand,
          idle,
      ) {
        Engine.setSessionOnDemand(it)
      }
    }
    row { Tile { Hint(stringResource(R.string.camera_hint)) } }
  }
}

@Composable
private fun LaunchPage(state: UiState, actions: AppActions) {
  Group {
    row {
      SwitchRow(stringResource(R.string.launch_switch), stringResource(R.string.launch_hint), state.standby) {
        Engine.setStandby(it)
      }
    }
    if (state.standbyAudio.isNotEmpty()) {
      row { Tile { Hint(stringResource(R.string.launch_watching, state.standbyAudio)) } }
    }
    if (!state.mediaAccess) {
      row {
        Tile {
          FilledTonalButton(onClick = actions.notificationAccess) { Text(stringResource(R.string.grant_notifications)) }
          Hint(stringResource(R.string.notifications_hint))
        }
      }
    }
    row {
      SwitchRow(stringResource(R.string.trigger_only), stringResource(R.string.trigger_only_hint), state.triggerOnly) {
        Engine.setTriggerOnly(it)
      }
    }
    row {
      Tile {
        Field(
            state.triggerPackage,
            R.string.trigger_app,
            stringResource(R.string.trigger_app_hint),
            enabled = !state.standby,
        ) {
          Engine.setTriggerPackage(it.trim())
        }
      }
    }
  }
}

@Composable
private fun GlassesPage(state: UiState, actions: AppActions) {
  val uri = LocalUriHandler.current
  Group {
    state.glassesUpdate?.let { update -> row { UpdateTile(update, actions.updateGlasses) } }
    row {
      Tile {
        StatusRow(state.registered, stringResource(R.string.link_state, state.registration))
        if (state.registered) {
          StatusRow(state.hasActiveDevice, stringResource(R.string.glasses_online, state.deviceCount))
          TextButton(onClick = actions.unregister) { Text(stringResource(R.string.unlink)) }
        } else {
          FilledTonalButton(onClick = actions.register, enabled = state.permissionsGranted) {
            Text(stringResource(R.string.link_glasses))
          }
        }
      }
    }
    if (state.serverUrl.isNotBlank()) {
      row {
        LinkRow(stringResource(R.string.battery_report), icon = R.drawable.ic_battery) {
          val token = if (state.serverTokenSet) "#" + ClaudeServer.token else ""
          runCatching { uri.openUri(state.serverUrl.trimEnd('/') + "/battery" + token) }
        }
      }
    }
    if (state.running) {
      row {
        Tile {
          Hint(stringResource(R.string.session_line, state.sessionState, state.streamState, state.frameInfo))
        }
      }
    }
  }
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
private fun EnginePage(state: UiState, actions: AppActions) {
  val idle = !state.running
  Group {
    val labels =
        listOf(
            AiEngine.CLAUDE to R.string.engine_claude,
            AiEngine.GEMINI to R.string.engine_gemini,
            AiEngine.CHATGPT to R.string.engine_chatgpt,
        )
    for ((engine, label) in labels) {
      row { RadioRow(stringResource(label), state.engine() == engine, idle) { selectEngine(engine) } }
    }
  }
  when (state.engine()) {
    AiEngine.CLAUDE -> Hint(stringResource(R.string.engine_claude_hint), Modifier.padding(horizontal = 16.dp))
    AiEngine.GEMINI ->
        Group("Gemini Live") {
          row { Tile { GeminiKey(state) } }
          row {
            SwitchRow(stringResource(R.string.barge_in), stringResource(R.string.barge_in_hint), state.bargeIn, idle) {
              Engine.setBargeIn(it)
            }
          }
        }
    AiEngine.CHATGPT ->
        Group("ChatGPT") {
          row {
            Tile {
              StatusRow(state.signedIn, stringResource(R.string.chatgpt_connected))
              if (state.signedIn) {
                TextButton(onClick = { Engine.signOut() }) { Text(stringResource(R.string.sign_out)) }
              } else {
                Button(onClick = actions.signIn) { Text(stringResource(R.string.sign_in)) }
              }
            }
          }
          if (state.signedIn) {
            row {
              PickerRow(
                  stringResource(R.string.model, "").trim(' ', ':'),
                  state.model,
                  state.model,
                  state.models.map { it to it },
              ) {
                Engine.setModel(it)
              }
            }
          }
          row {
            SwitchRow(
                stringResource(R.string.photo_mode),
                stringResource(R.string.photo_mode_hint),
                state.photoMode,
                idle,
            ) {
              Engine.setPhotoMode(it)
            }
          }
        }
  }
}

@Composable
private fun GeminiKey(state: UiState) {
  StatusRow(state.geminiKeySet, stringResource(R.string.gemini_key_saved))
  if (state.geminiKeySet) {
    TextButton(onClick = { Engine.clearGeminiKey() }) { Text(stringResource(R.string.delete_key)) }
    return
  }
  var draft by remember { mutableStateOf("") }
  OutlinedTextField(
      value = draft,
      onValueChange = { draft = it },
      label = { Text(stringResource(R.string.gemini_key)) },
      singleLine = true,
      shape = MaterialTheme.shapes.medium,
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

@Composable
private fun LogPage(state: UiState) {
  if (state.log.isEmpty()) {
    Hint(stringResource(R.string.log_empty))
    return
  }
  SelectionContainer {
    Text(
        state.log.takeLast(200).joinToString("\n"),
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
