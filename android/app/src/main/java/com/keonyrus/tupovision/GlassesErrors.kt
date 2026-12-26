package com.keonyrus.tupovision

/** What has to be updated before the glasses let the app in; both updates are done in Meta AI. */
enum class GlassesUpdate { APP, FIRMWARE }

/**
 * Error codes of the glasses SDK. Sessions, streams and photos have separate enums with the same
 * meanings, so the app works with their names.
 */
object GlassesErrors {
  /** Informational: the work goes on. */
  private val HARMLESS = setOf("DWA_OUT_OF_STU_RANGE", "STREAM_ERROR")

  /** Trying again at once cannot help, and may drain a weak battery further. */
  private val FINAL =
      setOf(
          "DEVICE_NOT_WORN", "HINGE_CLOSED", "PEAK_POWER_LIMIT", "PEAK_POWER_SHUTDOWN", "BATTERY_LOW",
          "BATTERY_CRITICAL", "THERMAL_HOT", "THERMAL_CRITICAL", "THERMAL_EMERGENCY",
          "DEVICE_HEALTH_CRITICAL", "PERMISSION_DENIED", "PERMISSIONS_DENIED", "NOT_REGISTERED",
          "DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED", "INSUFFICIENT_SDK_VERSION",
      )

  fun harmless(code: String) = code in HARMLESS

  fun final(code: String) = code in FINAL

  /** The reason in words to be spoken, or null if only the SDK's own description is known. */
  fun reason(code: String): Int? =
      when (code) {
        "DEVICE_NOT_WORN" -> R.string.why_not_worn
        "HINGE_CLOSED" -> R.string.why_folded
        "PEAK_POWER_LIMIT", "PEAK_POWER_SHUTDOWN" -> R.string.why_power
        "BATTERY_LOW", "BATTERY_CRITICAL" -> R.string.why_low
        "THERMAL_HOT", "THERMAL_CRITICAL", "THERMAL_EMERGENCY" -> R.string.why_hot
        "DEVICE_HEALTH_CRITICAL" -> R.string.why_health
        "PERMISSION_DENIED", "PERMISSIONS_DENIED" -> R.string.err_camera_denied
        "DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED" -> R.string.why_update
        "INSUFFICIENT_SDK_VERSION" -> R.string.why_old_app
        "DEVICE_DISCONNECTED" -> R.string.why_link
        else -> null
      }
}
