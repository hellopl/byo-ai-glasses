package com.keonyrus.tupovision

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What the screens ask of the activity: things that need a system dialog or another app. */
class AppActions(
    val grantPermissions: () -> Unit = {},
    val installMetaAi: () -> Unit = {},
    val register: () -> Unit = {},
    val unregister: () -> Unit = {},
    val updateGlasses: () -> Unit = {},
    val updateApp: () -> Unit = {},
    val signIn: () -> Unit = {},
    val start: () -> Unit = {},
    val copyLog: () -> Unit = {},
    val notificationAccess: () -> Unit = {},
)

enum class AiEngine { CLAUDE, GEMINI, CHATGPT }

fun UiState.engine(): AiEngine =
    when {
      liveMode -> AiEngine.GEMINI
      claudeMode -> AiEngine.CLAUDE
      else -> AiEngine.CHATGPT
    }

private fun UiState.needsServer() = engine() == AiEngine.CLAUDE && serverUrl.isBlank()

private fun UiState.engineReady() =
    when (engine()) {
      AiEngine.GEMINI -> geminiKeySet
      AiEngine.CLAUDE -> !needsServer()
      AiEngine.CHATGPT -> signedIn
    }

private fun UiState.ready() = engineReady() && registered && permissionsGranted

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

/** The main screen: who is listening, what was said, and one button. */
@Composable
fun TalkScreen(state: UiState, actions: AppActions, onSettings: () -> Unit) {
  val talked = state.question.isNotEmpty() || state.answer.isNotEmpty() || state.partial.isNotEmpty()
  val setup = !state.running && !(state.ready() && state.metaInstalled)
  val scroll = rememberScrollState()
  // The answer grows sentence by sentence: keep its end in sight.
  LaunchedEffect(state.question, state.answer, state.partial) {
    if (talked) scroll.animateScrollTo(scroll.maxValue)
  }
  Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
    Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
      GlassesPill(state)
      Spacer(Modifier.weight(1f))
      IconButton(onClick = onSettings) {
        Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings))
      }
    }
    state.error?.let { ErrorBanner(it) }
    state.appUpdate?.let {
      if (!state.running) {
        Group { row { AppUpdateTile(it, actions.updateApp) } }
        Spacer(Modifier.height(8.dp))
      }
    }
    state.glassesUpdate?.let {
      Group { row { UpdateTile(it, actions.updateGlasses) } }
      Spacer(Modifier.height(8.dp))
    }
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (talked || setup) Arrangement.spacedBy(12.dp) else Arrangement.Center,
    ) {
      val orb by animateDpAsState(if (talked || setup) 132.dp else 248.dp, tween(500), label = "orb")
      Orb(if (state.running) state.phase else Phase.IDLE, orb)
      Headline(state, setup, small = talked || setup)
      if (setup) SetupSteps(state, actions)
      if (talked) Dialogue(state)
    }
    TalkButtons(state, talked, actions.start)
  }
}

@Composable
private fun Headline(state: UiState, setup: Boolean, small: Boolean) {
  Column(
      Modifier.fillMaxWidth().padding(bottom = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
        when {
          state.running -> phaseText(state.phase)
          setup -> stringResource(R.string.setup)
          else -> stringResource(R.string.ready_title)
        },
        style = if (small) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
        textAlign = TextAlign.Center,
    )
    if (!state.running) {
      Text(
          stringResource(
              when {
                setup -> R.string.finish_setup
                state.standby -> R.string.standby_hint
                else -> R.string.ready_hint
              },
          ),
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
      )
    }
  }
}

/** Battery of the glasses, or why there is none. */
@Composable
private fun GlassesPill(state: UiState) {
  val level = state.glassesBattery
  val low = level != null && level <= 20 && !state.glassesCharging
  Surface(
      shape = CircleShape,
      color = if (low) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
      contentColor = if (low) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
  ) {
    Row(
        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(painterResource(R.drawable.ic_glasses), contentDescription = null, modifier = Modifier.size(20.dp))
      Text(
          when {
            level != null -> "$level%"
            state.registered -> stringResource(R.string.header_linked)
            else -> stringResource(R.string.glasses_not_linked)
          },
          style = MaterialTheme.typography.labelLarge,
      )
      if (state.glassesCharging) {
        Icon(painterResource(R.drawable.ic_bolt), contentDescription = null, modifier = Modifier.size(16.dp))
      }
    }
  }
}

/** A newer version of the app: one tap downloads and installs it. */
@Composable
private fun AppUpdateTile(update: AppUpdate, onUpdate: () -> Unit) {
  Tile {
    Button(onClick = onUpdate, enabled = update.progress == null, modifier = Modifier.fillMaxWidth()) {
      Text(
          when (update.progress) {
            null -> stringResource(R.string.update_to, update.version)
            100 -> stringResource(R.string.update_installing)
            else -> stringResource(R.string.update_downloading, update.progress)
          },
      )
    }
    if (update.error.isNotEmpty()) Hint(update.error)
  }
}

/** The glasses do not work with the app until this is done. */
@Composable
fun UpdateTile(update: GlassesUpdate, onUpdate: () -> Unit) {
  Tile {
    Text(
        stringResource(
            when (update) {
              GlassesUpdate.APP -> R.string.update_app
              GlassesUpdate.FIRMWARE -> R.string.update_firmware
            },
        ),
        style = MaterialTheme.typography.bodyLarge,
    )
    Button(onClick = onUpdate) { Text(stringResource(R.string.update_open)) }
  }
}

@Composable
private fun ErrorBanner(error: String) {
  Surface(
      color = MaterialTheme.colorScheme.errorContainer,
      contentColor = MaterialTheme.colorScheme.onErrorContainer,
      shape = MaterialTheme.shapes.large,
      modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
  ) {
    Row(
        Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(painterResource(R.drawable.ic_warning), contentDescription = null)
      Text(error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
      TextButton(onClick = { Engine.clearError() }) { Text(stringResource(R.string.got_it)) }
    }
  }
}

/**
 * The robot from the icon in a glow that shows the phase: rings run outwards while it listens,
 * the glow turns while it thinks and beats while it speaks. Still when there is no conversation.
 */
@Composable
private fun Orb(phase: Phase, size: Dp) {
  val active = phase != Phase.IDLE && phase != Phase.PAUSED
  Box(Modifier.size(size), contentAlignment = Alignment.Center) {
    if (active) MovingGlow(phase) else Glow(phase, turn = 0.1f, beat = 0f)
    val robot = size * 0.56f
    Box(
        Modifier.size(robot).clip(CircleShape).background(Peach),
        contentAlignment = Alignment.Center,
    ) {
      Image(
          painterResource(R.drawable.ic_launcher_foreground),
          contentDescription = null,
          modifier = Modifier.requiredSize(robot * 1.45f),
      )
    }
  }
}

@Composable
private fun MovingGlow(phase: Phase) {
  val time = rememberInfiniteTransition(label = "glow")
  val turn by
      time.animateFloat(
          0f,
          1f,
          infiniteRepeatable(tween(if (phase == Phase.THINKING) 1600 else 7000, easing = LinearEasing)),
          label = "turn",
      )
  val beat by
      time.animateFloat(
          0f,
          1f,
          if (phase == Phase.SPEAKING) {
            infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse)
          } else {
            infiniteRepeatable(tween(2200, easing = LinearEasing))
          },
          label = "beat",
      )
  Glow(phase, turn, beat)
}

@Composable
private fun Glow(phase: Phase, turn: Float, beat: Float) {
  val colors = listOf(Peach, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)
  val ring = MaterialTheme.colorScheme.primary
  Canvas(Modifier.fillMaxSize()) {
    val half = this.size.minDimension / 2
    val swell = if (phase == Phase.SPEAKING) 0.86f + 0.14f * beat else 0.9f
    colors.forEachIndexed { i, color ->
      val angle = 2 * PI * (turn + i / 3f)
      val at = center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (half * 0.2f)
      val radius = half * swell * 0.8f
      drawCircle(
          Brush.radialGradient(listOf(color.copy(alpha = 0.5f), Color.Transparent), at, radius),
          radius,
          at,
      )
    }
    if (phase == Phase.LISTENING) {
      for (i in 0..1) {
        val t = (beat + i / 2f) % 1f
        drawCircle(
            ring.copy(alpha = 0.45f * (1 - t)),
            radius = half * (0.58f + 0.4f * t),
            style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()),
        )
      }
    }
  }
}

@Composable
private fun Dialogue(state: UiState) {
  Column(
      Modifier.fillMaxWidth().animateContentSize().padding(bottom = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    if (state.question.isNotEmpty()) Bubble(state.question, mine = true)
    if (state.partial.isNotEmpty()) Bubble("${state.partial}…", mine = true, faded = true)
    state.frame?.let { frame ->
      Image(
          bitmap = frame.asImageBitmap(),
          contentDescription = stringResource(R.string.frame_description),
          modifier = Modifier.align(Alignment.End).heightIn(max = 260.dp).clip(MaterialTheme.shapes.large),
          contentScale = ContentScale.Fit,
      )
    }
    if (state.answer.isNotEmpty()) Bubble(state.answer, mine = false)
    val latency = state.latencyMs
    if (latency != null) {
      val details =
          listOf(stringResource(R.string.first_sound, latency / 1000.0), state.voiceDebug, state.routeDebug)
      Text(
          details.filter { it.isNotEmpty() }.joinToString(" · "),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 8.dp),
      )
    }
  }
}

@Composable
private fun Bubble(text: String, mine: Boolean, faded: Boolean = false) {
  val colors = MaterialTheme.colorScheme
  Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
    Surface(
        color = if (mine) colors.primaryContainer else colors.surfaceContainerHigh,
        contentColor = if (mine) colors.onPrimaryContainer else colors.onSurface,
        shape =
            if (mine) RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp)
            else RoundedCornerShape(24.dp, 24.dp, 24.dp, 6.dp),
        modifier = Modifier.widthIn(max = 320.dp),
    ) {
      SelectionContainer {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (faded) colors.onPrimaryContainer.copy(alpha = 0.6f) else Color.Unspecified,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
      }
    }
  }
}

@Composable
private fun TalkButtons(state: UiState, talked: Boolean, onStart: () -> Unit) {
  Row(
      Modifier.fillMaxWidth().padding(vertical = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = { if (state.running) Engine.stop() else onStart() },
        enabled = state.running || state.ready(),
        shape = CircleShape,
        colors =
            if (state.running) ButtonDefaults.buttonColors(colors.surfaceContainerHighest, colors.onSurface)
            else ButtonDefaults.buttonColors(),
        modifier = Modifier.weight(1f).height(72.dp),
    ) {
      Icon(
          painterResource(if (state.running) R.drawable.ic_stop else R.drawable.ic_mic),
          contentDescription = null,
          modifier = Modifier.size(26.dp),
      )
      Spacer(Modifier.width(12.dp))
      Text(
          stringResource(if (state.running) R.string.stop else R.string.talk),
          style = MaterialTheme.typography.titleLarge,
      )
    }
    if (talked && !state.running && state.engine() == AiEngine.CLAUDE) {
      FilledTonalIconButton(onClick = { Engine.resetClaude() }, modifier = Modifier.size(72.dp)) {
        Icon(
            painterResource(R.drawable.ic_new_chat),
            contentDescription = stringResource(R.string.new_conversation),
            modifier = Modifier.size(26.dp),
        )
      }
    }
  }
}

/** Setup steps, visible only while something is not ready. */
@Composable
private fun SetupSteps(state: UiState, actions: AppActions) {
  Group {
    row {
      Tile {
        StatusRow(state.permissionsGranted, stringResource(R.string.setup_permissions))
        if (!state.permissionsGranted) {
          FilledTonalButton(onClick = actions.grantPermissions) { Text(stringResource(R.string.grant_permissions)) }
        }
      }
    }
    row {
      Tile {
        StatusRow(state.metaInstalled, stringResource(R.string.setup_meta))
        if (!state.metaInstalled) {
          FilledTonalButton(onClick = actions.installMetaAi) { Text(stringResource(R.string.open_meta)) }
        }
      }
    }
    if (state.engine() == AiEngine.CLAUDE) {
      row { Tile { StatusRow(!state.needsServer(), stringResource(R.string.setup_server)) } }
    } else if (!state.engineReady()) {
      row { Tile { StatusRow(false, stringResource(R.string.ai_engine)) } }
    }
    row {
      Tile {
        StatusRow(state.registered, stringResource(R.string.setup_linked, state.registration))
        if (!state.registered) {
          FilledTonalButton(onClick = actions.register, enabled = state.permissionsGranted) {
            Text(stringResource(R.string.link_glasses))
          }
          Hint(stringResource(R.string.link_hint))
        }
      }
    }
  }
}
