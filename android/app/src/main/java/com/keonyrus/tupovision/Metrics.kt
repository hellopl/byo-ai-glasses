package com.keonyrus.tupovision

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * ai-glasses: battery metrics. Each event (glasses battery or state change, a conversation start
 * or end) is one JSON line in the app's files; unsent lines go to the server's /metrics, which
 * builds the report at /battery. Nothing is lost while the server is unreachable: the next event
 * sends the backlog.
 */
object Metrics {
  private const val FILE = "battery.jsonl"
  private const val SENT_KEY = "metrics_sent_bytes"
  private const val MAX_BATCH = 500
  private val lock = Mutex()

  private fun file(context: Context) = File(context.filesDir, FILE)

  fun record(context: Context, type: String, fields: Map<String, Any?>) {
    val line = JSONObject().put("t", System.currentTimeMillis()).put("type", type)
    fields.forEach { (key, value) -> if (value != null) line.put(key, value) }
    synchronized(this) { file(context).appendText(line.toString() + "\n") }
  }

  /** Sends the lines the server has not seen yet. Returns how many went. */
  suspend fun flush(context: Context, baseUrl: String): Int =
      lock.withLock {
        withContext(Dispatchers.IO) {
          val prefs = context.getSharedPreferences("metrics", Context.MODE_PRIVATE)
          val f = file(context)
          if (!f.exists()) return@withContext 0
          var sent = prefs.getLong(SENT_KEY, 0L)
          if (sent > f.length()) sent = 0L
          val bytes = f.readBytes()
          val unsent = String(bytes, sent.toInt(), bytes.size - sent.toInt(), Charsets.UTF_8)
          val lines = unsent.split('\n').filter { it.isNotBlank() }.take(MAX_BATCH)
          if (lines.isEmpty()) return@withContext 0
          val events = JSONArray()
          lines.forEach { events.put(JSONObject(it)) }
          post(baseUrl.trimEnd('/') + "/metrics", JSONObject().put("events", events))
          val consumed = lines.sumOf { it.toByteArray(Charsets.UTF_8).size + 1 }
          prefs.edit().putLong(SENT_KEY, sent + consumed).apply()
          lines.size
        }
      }

  private fun post(url: String, body: JSONObject) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
      connection.requestMethod = "POST"
      connection.doOutput = true
      connection.connectTimeout = 8000
      connection.readTimeout = 15_000
      connection.setRequestProperty("Content-Type", "application/json")
      ClaudeServer.authorize(connection)
      connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
      val status = connection.responseCode
      if (status !in 200..299) throw ApiException(status, "HTTP $status from /metrics")
    } finally {
      connection.disconnect()
    }
  }
}
