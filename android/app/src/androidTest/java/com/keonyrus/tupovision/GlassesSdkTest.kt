package com.keonyrus.tupovision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.meta.wearable.dat.mockdevice.MockDeviceKit
import com.meta.wearable.dat.mockdevice.api.GlassesModel
import com.meta.wearable.dat.mockdevice.api.MockDeviceKitConfig
import com.meta.wearable.dat.mockdevice.api.MockGlasses
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The real photo code of the app against the glasses simulated by Meta's SDK. */
@RunWith(AndroidJUnit4::class)
class GlassesSdkTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val kit = MockDeviceKit.getInstance(context)

  @Before
  fun setUp() {
    kit.enable(MockDeviceKitConfig())
    runBlocking(Dispatchers.Main) { Engine.refreshEnvironment() }
  }

  @After
  fun tearDown() {
    kit.pairedDevices.toList().forEach { kit.unpairDevice(it) }
    kit.disable()
  }

  private fun pair(model: GlassesModel): MockGlasses {
    val glasses = kit.pairGlasses(model).getOrThrow()
    val file = File(context.cacheDir, "photo.jpg")
    val picture = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
    file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    glasses.services.cameraCapture.setCapturedPhoto(Uri.fromFile(file))
    glasses.powerOn()
    glasses.unfold()
    glasses.don()
    return glasses
  }

  private fun photo(): Pair<ByteArray?, String> = runBlocking {
    withContext(Dispatchers.Main) {
      withTimeout(10_000) { while (!Engine.state.value.hasActiveDevice) delay(100) }
      Engine.photoForTest()
    }
  }

  private fun takesPhoto(model: GlassesModel) {
    pair(model)
    val (jpeg, code) = photo()
    assertNotNull("no photo: $code\n${Engine.logText()}", jpeg)
    assertEquals(640, BitmapFactory.decodeByteArray(jpeg, 0, jpeg!!.size).width)
  }

  @Test fun photoFromRayBanMeta() = takesPhoto(GlassesModel.RAYBAN_META)

  @Test fun photoFromMetaGlasses() = takesPhoto(GlassesModel.META_GLASSES)

  @Test
  fun updateOfTheGlassesAppIsAskedForAndForgotten() {
    val glasses = pair(GlassesModel.RAYBAN_META)
    glasses.services.setDATAppUpdateRequirementEnabled(true)
    val started = SystemClock.elapsedRealtime()
    val (jpeg, code) = photo()
    assertNull(jpeg)
    assertEquals(Engine.logText(), "DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED", code)
    assertEquals(GlassesUpdate.APP, Engine.state.value.glassesUpdate)
    assertTrue("no pointless retries", SystemClock.elapsedRealtime() - started < 9_000)
    glasses.services.setDATAppUpdateRequirementEnabled(false)
    assertNotNull(Engine.logText(), photo().first)
    assertNull(Engine.state.value.glassesUpdate)
  }

  @Test
  fun glassesTakenOffAreNamedAsTheReason() {
    val glasses = pair(GlassesModel.META_GLASSES)
    runBlocking { withTimeout(10_000) { while (!Engine.state.value.hasActiveDevice) delay(100) } }
    glasses.doff()
    runBlocking { delay(1000) }
    val (jpeg, code) = runBlocking(Dispatchers.Main) { Engine.photoForTest() }
    assertNull(jpeg)
    assertEquals(Engine.logText(), "DEVICE_NOT_WORN", code)
  }
}
