package dev.oto.player

import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/**
 * Runtime credentials only. No queue access, automatic retries or logging.
 * Blocking API calls must be made from a background worker.
 */
class OtoLastFmClient private constructor(
    private val apiKey: String,
    private val sharedSecret: String,
    private val transport: (String) -> HttpReply,
    private val authTransport: (String) -> HttpReply
) {
    constructor(apiKey: String, sharedSecret: String) :
        this(apiKey, sharedSecret, Companion::httpsPost, Companion::httpsGet)

    init {
        require(apiKey.isNotBlank() && sharedSecret.isNotBlank())
    }

    sealed class Outcome {
        object Accepted : Outcome()
        data class Ignored(val code: Int) : Outcome()
        data class ApiError(val code: Int) : Outcome()
        data class HttpError(val status: Int) : Outcome()
        // The server might have processed a request even if its reply was lost.
        object Unknown : Outcome()
    }

    sealed class AuthResult {
        class Token(val value: String) : AuthResult()
        class Session(val username: String, val key: String) : AuthResult()
        data class Error(val code: Int) : AuthResult()
        object Unavailable : AuthResult()
    }

    fun requestToken(): AuthResult = authenticate("auth.getToken", null)

    fun requestSession(token: String): AuthResult = authenticate("auth.getSession", token)

    private fun authenticate(method: String, token: String?): AuthResult {
        val params = linkedMapOf("method" to method, "api_key" to apiKey)
        if (token != null) params["token"] = token
        params["api_sig"] = signature(params, sharedSecret)
        params["format"] = "json"
        return try {
            val reply = authTransport(formEncode(params))
            // Do not log request query, response body, token, or any secret.
            Log.d("OTO_AUTH", "$method HTTP=${reply.status} bytes=${reply.body.toByteArray(Charsets.UTF_8).size}")
            val json = try {
                JSONObject(reply.body)
            } catch (_: Exception) {
                Log.w("OTO_AUTH", "$method response was not a JSON object")
                return AuthResult.Unavailable
            }
            val error = json.optInt("error", 0)
            if (error > 0) {
                Log.w("OTO_AUTH", "$method API error=$error")
                return AuthResult.Error(error)
            }
            if (reply.status !in 200..299) {
                Log.w("OTO_AUTH", "$method unexpected HTTP status")
                return AuthResult.Unavailable
            }
            if (method == "auth.getToken") {
                val value = json.optString("token", "")
                // Treat the server-issued token as opaque; URL encoding handles it.
                if (value.isBlank() || value.length > 512) {
                    Log.w("OTO_AUTH", "$method missing or invalid token")
                    return AuthResult.Unavailable
                }
                Log.d("OTO_AUTH", "$method token received")
                AuthResult.Token(value)
            } else {
                val session = json.optJSONObject("session")
                val name = session?.optString("name", "").orEmpty()
                val key = session?.optString("key", "").orEmpty()
                if (name.isBlank() || key.isBlank() || key.length > 512) {
                    Log.w("OTO_AUTH", "$method invalid session response")
                    return AuthResult.Unavailable
                }
                Log.d("OTO_AUTH", "$method session received")
                AuthResult.Session(name, key)
            }
        } catch (e: Exception) {
            // Exception messages can contain request URLs. Only log the class.
            Log.w("OTO_AUTH", "$method transport failure: ${e.javaClass.simpleName}")
            AuthResult.Unavailable
        }
    }

    fun authorizationUrl(token: String): String =
        "https://www.last.fm/api/auth/?" + formEncode(
            mapOf("api_key" to apiKey, "token" to token)
        )

    private data class HttpReply(val status: Int, val body: String)

    fun scrobble(entry: OtoPendingScrobble, sessionKey: String): Outcome =
        send(
            "track.scrobble", sessionKey,
            entry.artist, entry.title, entry.album, entry.durationMs, entry.startedAt
        )

    fun nowPlaying(track: OtoListeningTrack, sessionKey: String): Outcome =
        send(
            "track.updateNowPlaying", sessionKey,
            track.artist, track.title, track.album, track.durationMs, null
        )

    private fun send(
        method: String,
        sessionKey: String,
        artist: String,
        title: String,
        album: String,
        durationMs: Long,
        timestamp: Long?
    ): Outcome {
        require(sessionKey.isNotBlank() && artist.isNotBlank() && title.isNotBlank())

        val params = linkedMapOf(
            "method" to method,
            "api_key" to apiKey,
            "sk" to sessionKey,
            "artist" to artist,
            "track" to title
        )
        if (album.isNotBlank()) params["album"] = album
        if (durationMs >= 1000L) params["duration"] = (durationMs / 1000L).toString()
        if (timestamp != null) params["timestamp"] = timestamp.toString()
        params["api_sig"] = signature(params, sharedSecret)
        params["format"] = "json"

        val response = try {
            transport(formEncode(params))
        } catch (_: Exception) {
            return Outcome.Unknown
        }
        return parse(response, method)
    }

    companion object {
        private const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"
        private const val RESPONSE_LIMIT = 256 * 1024

        private fun signature(params: Map<String, String>, secret: String): String {
            val raw = params.filterKeys {
                it != "format" && it != "callback" && it != "api_sig"
            }.toSortedMap().entries.joinToString("") { it.key + it.value } + secret

            val digest = MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
            val hex = "0123456789abcdef"
            return buildString {
                for (byte in digest) {
                    val number = byte.toInt() and 0xff
                    append(hex[number ushr 4])
                    append(hex[number and 15])
                }
            }
        }

        private fun formEncode(params: Map<String, String>): String =
            params.entries.joinToString("&") {
                URLEncoder.encode(it.key, "UTF-8") + "=" +
                    URLEncoder.encode(it.value, "UTF-8")
            }

        private fun httpsPost(body: String): HttpReply = httpsRequest(body, true)

        private fun httpsGet(query: String): HttpReply = httpsRequest(query, false)

        private fun httpsRequest(parameters: String, post: Boolean): HttpReply {
            val conn = URL(if (post) ENDPOINT else ENDPOINT + "?" + parameters)
                .openConnection() as HttpsURLConnection
            return try {
                conn.requestMethod = if (post) "POST" else "GET"
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 10_000
                conn.readTimeout = 15_000
                conn.useCaches = false
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("User-Agent", "OTO/" + OtoRelease.version + " (Sidephone; smol-eggo)")
                if (post) {
                    val bytes = parameters.toByteArray(Charsets.UTF_8)
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                }
                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val response = stream?.use {
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = it.read(buffer)
                        if (count < 0) break
                        if (output.size() + count > RESPONSE_LIMIT) {
                            throw java.io.IOException("Response too large")
                        }
                        output.write(buffer, 0, count)
                    }
                    String(output.toByteArray(), Charsets.UTF_8)
                }.orEmpty()
                HttpReply(status, response)
            } finally {
                conn.disconnect()
            }
        }

        private fun parse(reply: HttpReply, method: String): Outcome {
            val json = try {
                JSONObject(reply.body)
            } catch (_: Exception) {
                return if (reply.status in 200..299) Outcome.Unknown
                else Outcome.HttpError(reply.status)
            }
            if (json.has("error")) {
                val error = json.optInt("error", -1)
                return if (error > 0) Outcome.ApiError(error) else Outcome.Unknown
            }
            if (reply.status !in 200..299) return Outcome.HttpError(reply.status)

            return try {
                if (method == "track.scrobble") {
                    val scrobbles = json.getJSONObject("scrobbles")
                    val counts = scrobbles.getJSONObject("@attr")
                    val accepted = counts.getInt("accepted")
                    val ignored = counts.getInt("ignored")
                    val code = scrobbles.getJSONObject("scrobble")
                        .getJSONObject("ignoredMessage").getInt("code")
                    when {
                        accepted == 1 && ignored == 0 && code == 0 -> Outcome.Accepted
                        accepted == 0 && ignored == 1 && code > 0 -> Outcome.Ignored(code)
                        else -> Outcome.Unknown
                    }
                } else {
                    val code = json.getJSONObject("nowplaying")
                        .getJSONObject("ignoredMessage").getInt("code")
                    when {
                        code == 0 -> Outcome.Accepted
                        code > 0 -> Outcome.Ignored(code)
                        else -> Outcome.Unknown
                    }
                }
            } catch (_: Exception) {
                Outcome.Unknown
            }
        }

        fun authDiagnostics(): List<String> {
            val lines = mutableListOf<String>()
            try {
                val token = "a".repeat(32)
                val session = "b".repeat(32)
                var query = ""
                var reply = HttpReply(200, JSONObject().put("token", token).toString())
                val client = OtoLastFmClient("test-key", "test-secret",
                    { error("Unexpected write call") },
                    { query = it; reply }
                )
                val result = client.requestToken()
                check(result is AuthResult.Token && result.value == token)
                check(query.contains("method=auth.getToken") && !query.contains("test-secret"))
                check(query.contains("api_sig=39bae77d40858d61e776b52ae9d3120a"))
                check(client.authorizationUrl(token) ==
                    "https://www.last.fm/api/auth/?api_key=test-key&token=" + token)
                lines.add("Request token: OK")
                reply = HttpReply(403, """{"error":14}""")
                check(client.requestSession(token) == AuthResult.Error(14))
                lines.add("Approval required: OK")
                reply = HttpReply(200, JSONObject().put("session",
                    JSONObject().put("name", "OTO Test").put("key", session)).toString())
                val approved = client.requestSession(token)
                check(approved is AuthResult.Session && approved.key == session)
                check(query.contains("method=auth.getSession") && query.contains("token=" + token))
                check(query.contains("api_sig=5c25e41a63661c406a6fc88ab01d7338"))
                lines.add("Session reply: OK")
            } catch (_: Exception) {
                lines.add("Auth test: FAILED")
            }
            return lines
        }

        /** In-memory fixtures only; the HTTPS transport is never invoked. */
        fun diagnostics(): List<String> {
            val lines = mutableListOf<String>()
            try {
                val entry = OtoPendingScrobble(
                    "test-only", "Local", "Björk & friends", "Pink + Riot?", "雪",
                    120_000L, 1_700_000_000L
                )
                val track = OtoListeningTrack(
                    "test-only", "Radio", entry.title, entry.artist, entry.album, entry.durationMs
                )
                var body = ""
                var reply = HttpReply(200, """{"scrobbles":{"@attr":{"accepted":"1","ignored":"0"},"scrobble":{"ignoredMessage":{"code":"0"}}}}""")
                var receiveFailure = false
                val client = OtoLastFmClient("test-key", "test-secret", {
                    body = it
                    if (receiveFailure) throw java.io.IOException("Simulated timeout")
                    reply
                }, { error("Unexpected authentication call") })

                check(client.scrobble(entry, "test-session") == Outcome.Accepted)
                val decoded = body.split("&").associate { field ->
                    val pair = field.split("=", limit = 2)
                    URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair[1], "UTF-8")
                }
                check(decoded["api_sig"] == "b3bea32819671861cb20152dea86743d")
                check(decoded["format"] == "json" && decoded["method"] == "track.scrobble")
                check(decoded["api_key"] == "test-key" && decoded["sk"] == "test-session")
                check(decoded["timestamp"] == "1700000000" && decoded["duration"] == "120")
                lines.add("API signature: OK")
                check(decoded["artist"] == entry.artist && decoded["track"] == entry.title && decoded["album"] == entry.album)
                check(!body.contains("test-secret"))
                lines.add("UTF-8 encoding: OK")
                lines.add("Accepted reply: OK")

                reply = HttpReply(200, """{"scrobbles":{"@attr":{"accepted":0,"ignored":1},"scrobble":{"ignoredMessage":{"code":"3"}}}}""")
                check(client.scrobble(entry, "test-session") == Outcome.Ignored(3))
                reply = HttpReply(403, """{"error":9,"message":"Invalid session"}""")
                check(client.scrobble(entry, "test-session") == Outcome.ApiError(9))
                lines.add("API errors: OK")

                reply = HttpReply(200, """{"nowplaying":{"ignoredMessage":{"code":"0"}}}""")
                check(client.nowPlaying(track, "test-session") == Outcome.Accepted)
                check(body.contains("method=track.updateNowPlaying") && !body.contains("timestamp="))
                lines.add("Now Playing: OK")

                reply = HttpReply(200, "not json")
                check(client.scrobble(entry, "test-session") == Outcome.Unknown)
                reply = HttpReply(503, "Unavailable")
                check(client.scrobble(entry, "test-session") == Outcome.HttpError(503))
                receiveFailure = true
                check(client.scrobble(entry, "test-session") == Outcome.Unknown)
                lines.add("Network failures: OK")
                lines.add("Offline tests only")
            } catch (_: Exception) {
                lines.add("Diagnostics: FAILED")
            }
            return lines
        }
    }
}
