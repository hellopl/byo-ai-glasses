package com.keonyrus.tupovision

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A newer version of the app. [progress]: percent while it downloads, null when it is not. */
data class AppUpdate(
    val version: String,
    val url: String,
    val fromServer: Boolean,
    val progress: Int? = null,
    val error: String = "",
)

/**
 * Updates of the app itself. The user's own server is asked first (build/byo-ai-glasses.json next to
 * the APK), then the releases of the repository this build came from. Android accepts an update only
 * if it is signed with the same key, so neither place can slip in somebody else's app.
 */
object Updates {
  private const val FILE = "update.apk"

  /** The newest version above [current], or null. A source that does not answer is skipped. */
  suspend fun find(serverUrl: String, current: String): AppUpdate? =
      withContext(Dispatchers.IO) {
        val found =
            listOfNotNull(
                attempt { if (serverUrl.isBlank()) null else onServer(serverUrl.trimEnd('/')) },
                attempt { if (BuildConfig.ISSUES_REPO.isEmpty()) null else onGitHub(BuildConfig.ISSUES_REPO) },
            )
        // The server comes first, so it wins when both have the same version.
        found.filter { compare(it.version, current) > 0 }.maxWithOrNull { a, b -> compare(a.version, b.version) }
      }

  private inline fun attempt(block: () -> AppUpdate?): AppUpdate? =
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Engine.log("Update check: ${e.message}")
        null
      }

  private fun onServer(server: String): AppUpdate? {
    val text =
        try {
          read("$server/files/byo-ai-glasses.json", withToken = true)
        } catch (e: ApiException) {
          if (e.status == 404) return null // this server has no builds of its own
          throw e
        }
    return AppUpdate(JSONObject(text).getString("version"), "$server/apk", fromServer = true)
  }

  private fun onGitHub(repository: String): AppUpdate? =
      newestRelease(read("https://api.github.com/repos/$repository/releases?per_page=10", withToken = false))

  /** The highest release that has an APK. */
  fun newestRelease(json: String): AppUpdate? {
    val releases = JSONArray(json)
    return (0 until releases.length())
        .map { releases.getJSONObject(it) }
        .filter { !it.optBoolean("draft") }
        .mapNotNull { release ->
          val assets = release.getJSONArray("assets")
          (0 until assets.length())
              .map { assets.getJSONObject(it) }
              .firstOrNull { it.getString("name").endsWith(".apk") }
              ?.let {
                val version = release.getString("tag_name").removePrefix("v")
                AppUpdate(version, it.getString("browser_download_url"), fromServer = false)
              }
        }
        .maxWithOrNull { a, b -> compare(a.version, b.version) }
  }

  /** 0.1.9 < 0.1.10; anything that is not a number counts as 0. */
  fun compare(a: String, b: String): Int {
    val x = a.split('.').map { it.toIntOrNull() ?: 0 }
    val y = b.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(x.size, y.size)) {
      val order = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
      if (order != 0) return order
    }
    return 0
  }

  private fun open(url: String, withToken: Boolean): HttpURLConnection {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 5000
    connection.readTimeout = 15_000
    if (withToken) ClaudeServer.authorize(connection)
    val status = connection.responseCode
    if (status !in 200..299) {
      connection.disconnect()
      throw ApiException(status, "HTTP $status")
    }
    return connection
  }

  private fun read(url: String, withToken: Boolean): String {
    val connection = open(url, withToken)
    try {
      return connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
      connection.disconnect()
    }
  }

  /** Android asks once whether this app may install others. */
  fun allowed(context: Context) = context.packageManager.canRequestPackageInstalls()

  fun askPermission(activity: Activity) {
    val page = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
    runCatching { activity.startActivity(page) }
  }

  suspend fun download(context: Context, update: AppUpdate, onProgress: (Int) -> Unit): File =
      withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, FILE)
        val connection = open(update.url, update.fromServer)
        try {
          val total = connection.contentLengthLong
          var done = 0L
          var shown = -1
          connection.inputStream.use { input ->
            file.outputStream().use { output ->
              val buffer = ByteArray(64 * 1024)
              while (true) {
                ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                output.write(buffer, 0, n)
                done += n
                val percent = if (total > 0) (done * 100 / total).toInt() else 0
                if (percent != shown) onProgress(percent)
                shown = percent
              }
            }
          }
          if (total > 0 && done != total) throw IOException("the download broke off")
        } finally {
          connection.disconnect()
        }
        check(context, file)
        file
      }

  /** Android would refuse such a file too, but without saying why in words. */
  private fun check(context: Context, file: File) {
    val packages = context.packageManager
    val flags = PackageManager.GET_SIGNING_CERTIFICATES
    val new = packages.getPackageArchiveInfo(file.path, flags) ?: throw IOException("not an app")
    val own = packages.getPackageInfo(context.packageName, flags)
    if (new.packageName != own.packageName) throw IOException("a different app: ${new.packageName}")
    if (signers(new) != signers(own)) throw IOException("signed with another key")
    if (new.longVersionCode <= own.longVersionCode) throw IOException("build ${new.longVersionCode} is not newer")
  }

  private fun signers(info: PackageInfo) =
      info.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()

  /** Hands the file to Android. If it needs a confirmation, [UpdateReceiver] shows it. */
  suspend fun install(context: Context, file: File) =
      withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(file.length())
        params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        try {
          installer.openSession(id).use { session ->
            session.openWrite(FILE, 0, file.length()).use { output ->
              file.inputStream().use { it.copyTo(output) }
              session.fsync(output)
            }
            val result = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.RESULT)
            // Mutable: Android puts the outcome into it.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
          }
        } catch (e: Exception) {
          runCatching { installer.abandonSession(id) }
          throw e
        }
      }
}

/** Outcome of an installation, and the first broadcast to the new version once it is in place. */
class UpdateReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    when (intent.action) {
      Intent.ACTION_MY_PACKAGE_REPLACED -> notifyUpdated(context)
      RESULT -> onResult(context, intent)
    }
  }

  private fun onResult(context: Context, intent: Intent) {
    val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
    if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
      @Suppress("DEPRECATION") val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
      runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
          .onFailure { Engine.updateFailed(it.message.orEmpty()) }
    } else if (status != PackageInstaller.STATUS_SUCCESS) {
      // Declined by the user: nothing to explain.
      val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
      Engine.updateFailed(if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "" else why)
    }
  }

  /** An update closes the app, and the gesture on the glasses works again only after it is opened. */
  private fun notifyUpdated(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    val name = context.getString(R.string.update_channel)
    manager.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_DEFAULT))
    val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val tap = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE)
    val notification =
        android.app.Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(context.getString(R.string.updated_title, Engine.versionName()))
            .setContentText(context.getString(R.string.updated_text))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
    runCatching { manager.notify(NOTIFICATION, notification) }
  }

  companion object {
    const val RESULT = "pl.hellopl.byoaiglasses.UPDATE_RESULT"
    const val NOTIFICATION = 1002
    private const val CHANNEL = "updates"
  }
}
