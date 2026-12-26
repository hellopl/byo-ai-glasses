package com.keonyrus.tupovision

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log

/**
 * Keeps the conversation alive with the screen off: a foreground service with a notification. In
 * standby it only waits for the gesture, which needs no wake lock (see [ConversationWakeLock]). The
 * work itself lives in [Engine].
 */
class KeepAliveService : Service() {

  companion object {
    private const val TAG = "TupoVision"
    private const val CHANNEL_ID = "conversation"
    private const val NOTIFICATION_ID = 1001
    private const val ACTION_STOP = "com.keonyrus.tupovision.STOP"

    /** Android withheld the microphone (started from the background): the app must be opened. */
    @Volatile var micDenied = false
      private set

    fun start(context: Context) {
      context.startForegroundService(Intent(context, KeepAliveService::class.java))
    }

    fun stop(context: Context) {
      // The service is already running here, so a plain start delivers the stop request to
      // onStartCommand without a new foreground promise.
      val intent = Intent(context, KeepAliveService::class.java).setAction(ACTION_STOP)
      try {
        context.startService(intent)
      } catch (e: Exception) {
        context.stopService(Intent(context, KeepAliveService::class.java))
      }
    }
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    try {
      startForeground(NOTIFICATION_ID, buildNotification(), serviceTypes())
      micDenied = false
    } catch (e: Exception) {
      Log.e(TAG, "Could not enter the foreground with the microphone", e)
      micDenied = true
      // Even without the microphone the service keeps waiting for the gesture.
      try {
        startForeground(
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
      } catch (e2: Exception) {
        Log.e(TAG, "Could not enter the foreground", e2)
        stopSelf()
        return START_NOT_STICKY
      }
    }
    if (intent?.action == ACTION_STOP) {
      stopForeground(STOP_FOREGROUND_REMOVE)
      stopSelf()
      return START_NOT_STICKY
    }
    return START_NOT_STICKY
  }

  /** The microphone type is only legal once the user has granted the microphone. */
  private fun serviceTypes(): Int {
    val micGranted =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    return if (micGranted) {
      ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
    } else {
      ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
    }
  }

  private fun buildNotification(): Notification {
    val manager = getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW).apply {
          setShowBadge(false)
        },
    )
    val open =
        PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    return Notification.Builder(this, CHANNEL_ID)
        .setContentTitle(getString(R.string.notification_title))
        .setContentText(getString(R.string.notification_text))
        .setSmallIcon(R.drawable.ic_stat)
        .setOngoing(true)
        .setContentIntent(open)
        .setCategory(Notification.CATEGORY_SERVICE)
        .build()
  }
}

/**
 * Keeps the CPU awake while a conversation runs, and only then. Standby holds none: the gesture
 * arrives as a media session event, which wakes the app by itself. Call on the main thread.
 */
object ConversationWakeLock {
  private const val TAG = "TupoVision::Conversation"
  // Backstop for a leaked lock; the normal release is when the conversation ends.
  private const val TIMEOUT_MS = 3L * 60L * 60L * 1000L
  private var lock: PowerManager.WakeLock? = null

  fun acquire(context: Context) {
    val current =
        lock
            ?: context
                .getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG)
                .apply { setReferenceCounted(false) }
                .also { lock = it }
    // Every conversation arms it anew, so a lock that timed out earlier is held again.
    current.acquire(TIMEOUT_MS)
  }

  fun release() {
    lock?.let { if (it.isHeld) it.release() }
  }
}
