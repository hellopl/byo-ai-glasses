package com.keonyrus.tupovision

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Choosing a version. The installation itself is checked in scripts/device-check.sh. */
@RunWith(AndroidJUnit4::class)
class UpdatesTest {
  @Test
  fun versionsAreComparedAsNumbers() {
    assertTrue(Updates.compare("0.1.10", "0.1.9") > 0)
    assertTrue(Updates.compare("0.1.9", "0.1.45") < 0)
    assertTrue(Updates.compare("0.2", "0.1.99") > 0)
    assertEquals(0, Updates.compare("1.0", "1.0.0"))
    assertTrue(Updates.compare("?", "0.0.1") < 0)
  }

  private fun release(tag: String, asset: String?, draft: Boolean = false): String {
    val assets = if (asset == null) "" else """{"name":"$asset","browser_download_url":"https://example.com/$tag"}"""
    return """{"tag_name":"$tag","draft":$draft,"prerelease":true,"assets":[$assets]}"""
  }

  @Test
  fun newestReleaseWithAnApkWins() {
    val json =
        listOf(
                release("v0.1.9", "app.apk"),
                release("v0.1.47", "notes.txt"),
                release("v0.1.46", "app.apk"),
                release("v0.1.48", "app.apk", draft = true),
                release("v0.1.50", null),
            )
            .joinToString(",", "[", "]")
    val found = Updates.newestRelease(json)
    assertEquals("0.1.46", found?.version)
    assertEquals("https://example.com/v0.1.46", found?.url)
    assertNull(Updates.newestRelease("[]"))
  }
}
