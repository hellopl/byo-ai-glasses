package com.keonyrus.tupovision

import android.util.Base64
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONException
import org.json.JSONObject

/**
 * ai-glasses: our own server on the Home Assistant box, reached over Tailscale. It keeps one
 * Claude Code process running on the user's Claude plan and remembers the conversation itself,
 * so only the new question (and the camera frame) goes up.
 */
object ClaudeServer {
  /** Set at build time (GLASSES_SERVER_URL); usually empty, the address is entered in the app. */
  const val DEFAULT_URL = BuildConfig.DEFAULT_SERVER_URL

  /** Server access token; empty means the server needs none. */
  @Volatile var token: String = ""

  fun authorize(connection: HttpURLConnection) {
    if (token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $token")
  }

  data class Info(val model: String, val naturalVoice: Boolean, val grok: Boolean, val smartHome: Boolean)

  /** Connection check; throws on error. */
  suspend fun check(baseUrl: String): Info =
      withContext(Dispatchers.IO) {
        val connection = URL(baseUrl.trimEnd('/') + "/check").openConnection() as HttpURLConnection
        try {
          connection.connectTimeout = 6000
          connection.readTimeout = 8000
          authorize(connection)
          val status = connection.responseCode
          if (status !in 200..299) throw ApiException(status, "HTTP $status")
          val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
          Info(
              json.optString("model"),
              json.optBoolean("silero"),
              json.optJSONObject("grok") != null,
              json.optBoolean("homeAssistant"),
          )
        } finally {
          connection.disconnect()
        }
      }

  /**
   * Natural voices through the server: Silero (local, free, Russian only), Grok (needs a paid xAI key
   * on the server, otherwise Silero answers for it) and Gemini (a free key allows about 10 phrases a day).
   */
  val VOICES: List<Pair<String, Int>> =
      listOf(
          "eugene" to R.string.voice_eugene,
          "aidar" to R.string.voice_aidar,
          "rex" to R.string.voice_rex,
          "leo" to R.string.voice_leo,
          "sal" to R.string.voice_sal,
          "charon" to R.string.voice_charon,
          "puck" to R.string.voice_puck,
          "achird" to R.string.voice_achird,
          "orus" to R.string.voice_orus,
          "iapetus" to R.string.voice_iapetus,
          "algieba" to R.string.voice_algieba,
          "fenrir" to R.string.voice_fenrir,
      )
  const val DEFAULT_GEMINI_VOICE = "eugene"
  private val SILERO_VOICES = setOf("eugene", "aidar")
  private val GROK_VOICES = setOf("rex", "leo", "sal")

  /** The voice speaks only Russian. */
  fun russianOnly(voice: String) = voice.ifEmpty { DEFAULT_GEMINI_VOICE } in SILERO_VOICES

  /** Every request counts against a small daily limit, so an answer must take as few as possible. */
  fun scarce(voice: String) =
      voice.ifEmpty { DEFAULT_GEMINI_VOICE }.let { it !in SILERO_VOICES && it !in GROK_VOICES }

  /** [needCamera]: Claude needs to see what is in front of the user — send a frame and ask again. */
  data class Reply(val answer: String, val needCamera: Boolean)

  /**
   * [language]: tag of the conversation language, so that Claude answers in it. [cut]: the user
   * interrupted the previous answer. [onSentence] gets the answer sentence by sentence, on a
   * background thread; a server that cannot stream never calls it. Cancelling the coroutine drops
   * the connection, and then the server interrupts Claude.
   */
  suspend fun ask(
      baseUrl: String,
      question: String,
      jpeg: ByteArray?,
      language: String,
      cut: Boolean,
      onSentence: (String) -> Unit,
  ): Reply {
    val body = JSONObject().put("text", question).put("lang", language).put("stream", true)
    if (cut) body.put("cut", true)
    val bytes =
        withContext(Dispatchers.Default) {
          if (jpeg != null) {
            body.put("image", Base64.encodeToString(jpeg, Base64.NO_WRAP)).put("media_type", "image/jpeg")
          }
          body.toString().toByteArray(Charsets.UTF_8)
        }
    return send(baseUrl.trimEnd('/') + "/ask", bytes, 8000, 95_000) { readAnswer(it, onSentence) }
  }

  /** One JSON per line: sentences first, the complete answer last. */
  private fun readAnswer(response: Response, onSentence: (String) -> Unit): Reply {
    val source = response.body!!.source()
    while (true) {
      val line = source.readUtf8Line() ?: throw IOException("the connection was lost")
      if (line.isBlank()) continue
      val json =
          try {
            JSONObject(line)
          } catch (e: JSONException) {
            throw IOException("not an answer: " + line.take(100))
          }
      if (json.has("error")) throw ApiException(0, json.optString("error"))
      if (json.has("answer")) return Reply(json.optString("answer"), json.optBoolean("need_camera"))
      json.optString("text").ifEmpty { null }?.let(onSentence)
    }
  }

  /**
   * Natural voice: audio of the phrase through the server. [onAudio] gets it on a background thread
   * as soon as it starts arriving; the function returns when all of it is here. [timeoutMs] limits
   * the wait for the first sound and every pause after it. Any error throws, and then the phone
   * says the phrase; a stream that broke off is marked as incomplete.
   */
  suspend fun tts(
      baseUrl: String,
      text: String,
      voice: String,
      language: String,
      timeoutMs: Int,
      stream: Boolean,
      onAudio: (LiveAudio) -> Unit,
  ) {
    val body =
        JSONObject().put("text", text).put("voice", voice).put("lang", language).put("stream", stream)
    // The server stays silent until the audio is ready, so the read timeout is the generation timeout.
    send(
        baseUrl.trimEnd('/') + "/tts",
        body.toString().toByteArray(Charsets.UTF_8),
        minOf(3000, timeoutMs),
        timeoutMs,
    ) { response ->
      val engine = response.header("x-tts-engine").orEmpty()
      val rate = PCM.find(response.header("content-type").orEmpty())?.groupValues?.get(1)?.toInt()
      if (rate == null) {
        onAudio(LiveAudio.Whole(response.body!!.bytes(), engine))
      } else {
        val audio = LiveAudio.Stream(rate, engine)
        var whole = false
        try {
          val input = response.body!!.byteStream()
          val buffer = ByteArray(4800) // 100 ms
          var announced = false
          while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            audio.write(buffer, n)
            if (!announced) onAudio(audio)
            announced = true
          }
          if (!announced) throw IOException("no audio")
          whole = true
        } finally {
          audio.end(whole)
        }
      }
    }
  }

  private val PCM = Regex("""^audio/pcm;\s*rate=(\d+)""")

  // Every request on a new connection: a reused one may be dead, and a question must not be sent twice.
  private val http: OkHttpClient by lazy {
    OkHttpClient.Builder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()
  }

  private val JSON_TYPE = "application/json".toMediaType()

  /** POST that stops at once when the coroutine is cancelled. [read] runs on a background thread. */
  private suspend fun <T> send(
      url: String,
      body: ByteArray,
      connectMs: Int,
      readMs: Int,
      read: (Response) -> T,
  ): T {
    val request =
        Request.Builder()
            .url(url)
            .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }
            .post(
                object : RequestBody() {
                  override fun contentType() = JSON_TYPE

                  override fun contentLength() = body.size.toLong()

                  override fun isOneShot() = true

                  override fun writeTo(sink: BufferedSink) {
                    sink.write(body)
                  }
                },
            )
            .build()
    val call =
        http.newBuilder()
            .connectTimeout(connectMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(readMs.toLong(), TimeUnit.MILLISECONDS)
            .build()
            .newCall(request)
    return suspendCancellableCoroutine { waiting ->
      // Closing a socket touches the network, so it must not run on the main thread.
      waiting.invokeOnCancellation { Thread { call.cancel() }.start() }
      call.enqueue(
          object : Callback {
            override fun onFailure(call: Call, e: IOException) {
              if (waiting.isActive) waiting.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
              val result = runCatching {
                response.use {
                  if (!it.isSuccessful) throw ApiException(it.code, errorText(it))
                  read(it)
                }
              }
              if (!waiting.isActive) return
              result.fold({ waiting.resume(it) }, { waiting.resumeWithException(it) })
            }
          },
      )
    }
  }

  private fun errorText(response: Response): String {
    val text = response.body?.string().orEmpty()
    val detail = runCatching { JSONObject(text).optString("error") }.getOrDefault("").ifEmpty { text.take(200) }
    return "HTTP ${response.code}: $detail"
  }

  /** Something the home wants said in the glasses. */
  data class HomePhrase(val id: String, val text: String)

  /** Waits up to a minute for a phrase from the home; null: none came, ask again. */
  suspend fun nextPhrase(baseUrl: String): HomePhrase? =
      send(baseUrl.trimEnd('/') + "/say/wait", "{}".toByteArray(), 5000, 70_000) { response ->
        val json = JSONObject(response.body!!.string())
        if (json.has("text")) HomePhrase(json.getString("id"), json.getString("text")) else null
      }

  /** Tells the server whether the phone can say it. True: it is still wanted, say it now. */
  suspend fun claimPhrase(baseUrl: String, id: String, ok: Boolean): Boolean {
    val body = JSONObject().put("id", id).put("ok", ok).toString().toByteArray(Charsets.UTF_8)
    return send(baseUrl.trimEnd('/') + "/say/done", body, 3000, 5000) { response ->
      JSONObject(response.body!!.string()).optBoolean("play")
    }
  }

  suspend fun reset(baseUrl: String) =
      withContext(Dispatchers.IO) { post(baseUrl.trimEnd('/') + "/reset", JSONObject()) }

  private fun post(url: String, body: JSONObject): JSONObject {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
      connection.requestMethod = "POST"
      connection.doOutput = true
      connection.connectTimeout = 8000
      connection.readTimeout = 95_000
      connection.setRequestProperty("Content-Type", "application/json")
      authorize(connection)
      connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
      val status = connection.responseCode
      val text =
          (if (status in 200..299) connection.inputStream else connection.errorStream)
              ?.bufferedReader(Charsets.UTF_8)
              ?.use { it.readText() }
              .orEmpty()
      val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
      if (status !in 200..299) {
        throw ApiException(status, "HTTP $status: " + json.optString("error", text.take(200)))
      }
      return json
    } finally {
      connection.disconnect()
    }
  }
}
