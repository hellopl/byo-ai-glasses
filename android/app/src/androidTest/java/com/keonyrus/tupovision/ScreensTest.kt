package com.keonyrus.tupovision

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Draws every screen and saves a picture of it; fails only if a screen crashes. */
@RunWith(AndroidJUnit4::class)
class ScreensTest {
  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val russian =
      InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.locales[0].language == "ru"

  private fun say(english: String, inRussian: String) = if (russian) inRussian else english

  private val ready =
      UiState(
          metaInstalled = true,
          permissionsGranted = true,
          registration = "REGISTERED",
          registered = true,
          deviceCount = 1,
          hasActiveDevice = true,
          serverUrl = "http://192.0.2.1:8787",
          glassesBattery = 87,
          standby = true,
          mediaAccess = true,
          ttsVoices = listOf("ru-RU-one" to "ru-RU-one", "ru-RU-two" to "ru-RU-two"),
          log = listOf("12:00:01  Live voice (silero): sound in 910 ms, all in 2410 ms"),
      )
  private val talk =
      ready.copy(
          running = true,
          phase = Phase.SPEAKING,
          question =
              say("What's the weather tomorrow, is it time for winter tyres?", "Что там с погодой завтра, резину менять пора?"),
          answer =
              say(
                  "Minus three and light snow. I would change them today: the roads freeze by the evening.",
                  "Завтра минус три и небольшой снег. Я бы поменял уже сегодня: к вечеру дороги подмёрзнут.",
              ),
          latencyMs = 1640,
          voiceDebug = say("silero in 0.9 s", "silero за 0,9 с"),
      )

  private fun shot(name: String, state: UiState, dark: Boolean, page: Page = Page.TALK, tap: String? = null) {
    rule.activityRule.scenario.onActivity { 
      val bars =
          if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
          else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
      it.enableEdgeToEdge(bars, bars)
    }
    rule.setContent { AppTheme(dark) { AppScreen(state, AppActions(), page) } }
    rule.waitForIdle()
    if (tap != null) rule.onNodeWithText(tap).performClick()
    rule.waitForIdle()
    Thread.sleep(600)
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "screens").apply { mkdirs() }
    // A busy emulator sometimes gives no picture at the first attempt.
    val picture =
        generateSequence { instrumentation.uiAutomation.takeScreenshot().also { if (it == null) Thread.sleep(2000) } ?: Unit }
            .take(10)
            .filterIsInstance<Bitmap>()
            .first()
    File(dir, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }

  @Test fun idleDark() = shot("1-idle-dark", ready, true)
  @Test fun idleLight() = shot("1-idle-light", ready, false)
  @Test fun listening() = shot("2-listening-dark", ready.copy(running = true, phase = Phase.LISTENING), true)
  @Test fun talkDark() = shot("3-talk-dark", talk, true)
  @Test fun talkLight() = shot("3-talk-light", talk, false)
  @Test fun error() =
      shot("4-error-dark", ready.copy(glassesBattery = 14, error =
                  say("Glasses camera unavailable: PEAK_POWER_LIMIT", "Камера очков недоступна: PEAK_POWER_LIMIT")), true)
  @Test fun update() = shot("4-update-dark", ready.copy(glassesUpdate = GlassesUpdate.APP), true)
  @Test fun appUpdate() = shot("4-app-update-dark", ready.copy(appUpdate = AppUpdate("0.1.99", "", true)), true)
  @Test fun setup() = shot("5-setup-dark", UiState(permissionsGranted = true), true)
  @Test fun settingsDark() = shot("6-settings-dark", ready, true, Page.SETTINGS)
  @Test fun settingsLight() = shot("6-settings-light", ready, false, Page.SETTINGS)
  @Test fun voice() = shot("7-voice-dark", ready, true, Page.VOICE)
  @Test fun claude() = shot("8-claude-dark", ready, true, Page.CLAUDE)
  @Test fun launch() = shot("9-launch-dark", ready, true, Page.LAUNCH)
  @Test fun glasses() = shot("10-glasses-dark", ready, true, Page.GLASSES)
  @Test fun engine() = shot("11-engine-dark", ready.copy(liveMode = true), true, Page.ENGINE)
  @Test fun log() = shot("12-log-dark", ready, true, Page.LOG)

  @Test
  fun voicePicker() {
    val label = rule.activity.getString(R.string.live_voice_picker)
    shot("13-voice-picker-dark", ready, true, Page.VOICE, tap = label)
  }
}
