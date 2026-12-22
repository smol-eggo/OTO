package dev.oto.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class OtoListeningTrack(
    val instanceId: String,
    val source: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long
)

/** Dry-run history is deliberately separate from any future submission queue. */
object OtoDryRunHistory {
    private const val PREFERENCES = "oto_listening_settings"
    private const val ENABLED = "dry_run_enabled"
    private const val MAX_ENTRIES = 100

    fun isEnabled(context: Context): Boolean =
        BuildConfig.DEBUG && context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getBoolean(ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        if (enabled && !BuildConfig.DEBUG) return
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putBoolean(ENABLED, enabled).apply()
    }

    private fun historyFile(context: Context): AtomicFile =
        AtomicFile(File(context.noBackupFilesDir, "oto_dry_run_history.json"))

    private fun read(context: Context): JSONArray {
        return try {
            JSONArray(String(historyFile(context).readFully(), Charsets.UTF_8))
        } catch (_: java.io.FileNotFoundException) {
            JSONArray()
        } catch (e: Exception) {
            Log.w("OTO_HEARTS", "Cannot read test history: ${e.javaClass.simpleName}")
            JSONArray()
        }
    }

    @Synchronized
    fun record(
        context: Context,
        track: OtoListeningTrack,
        startedAt: Long,
        listenedMs: Long
    ): Boolean {
        val old = read(context)
        val entries = JSONArray().put(
            JSONObject()
                .put("id", UUID.randomUUID().toString())
                .put("source", track.source)
                .put("title", track.title)
                .put("artist", track.artist)
                .put("album", track.album)
                .put("durationMs", track.durationMs)
                .put("listenedMs", listenedMs)
                .put("startedAt", startedAt)
                .put("testOnly", true)
        )
        for (i in 0 until minOf(old.length(), MAX_ENTRIES - 1)) {
            old.optJSONObject(i)?.let { entries.put(it) }
        }

        val file = historyFile(context)
        return try {
            val stream = file.startWrite()
            try {
                stream.write(entries.toString().toByteArray(Charsets.UTF_8))
                file.finishWrite(stream)
                true
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        } catch (e: Exception) {
            Log.w("OTO_HEARTS", "Cannot save test history: ${e.javaClass.simpleName}")
            false
        }
    }

    @Synchronized
    fun lines(context: Context): List<String> {
        val entries = read(context)
        return (0 until entries.length()).mapNotNull { i ->
            entries.optJSONObject(i)?.let {
                "${it.optString("source")}: ${it.optString("title")} · ${it.optString("artist")}"
            }
        }
    }
}

/**
 * Main-thread tracker. Accumulates elapsed listening time, not track position.
 * It schedules only a single qualification timer while a valid track plays.
 */
class OtoListeningTracker(context: Context) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var active: OtoListeningTrack? = null
    private var mode: String? = null
    private var startedAt = 0L
    private var listenedMs = 0L
    private var runningSince: Long? = null
    private var recorded = false
    private var saveFailed = false
    private var nowPlayingTicket: Long? = null

    private val timer = Runnable {
        if (mode != null && mode == OtoLiveScrobbling.trackingMode(appContext)) {
            accrue(SystemClock.elapsedRealtime())
            qualify()
            schedule()
        } else {
            reset()
            mode = null
        }
    }

    fun update(track: OtoListeningTrack?, playing: Boolean) {
        val currentMode = OtoLiveScrobbling.trackingMode(appContext)
        if (mode != currentMode) {
            reset()
            mode = currentMode
        }
        if (mode == null) return

        val now = SystemClock.elapsedRealtime()
        accrue(now)
        qualify()

        if (active?.instanceId != track?.instanceId) {
            reset()
            active = track
        } else {
            active = track
        }

        if (track != null && playing) {
            if (startedAt == 0L) startedAt = System.currentTimeMillis() / 1000L
            runningSince = now
            val owner = OtoLiveScrobbling.automaticOwner(appContext)
            if (owner != null && mode == "live:" + owner &&
                nowPlayingTicket == null && validMetadata(track)
            ) {
                nowPlayingTicket = OtoNowPlaying.publish(appContext, track, owner)
            } else if (owner == null) {
                cancelNowPlaying()
            }
        } else {
            runningSince = null
            cancelNowPlaying()
        }

        schedule()
    }

    private fun accrue(now: Long) {
        val since = runningSince ?: return
        listenedMs += (now - since).coerceAtLeast(0L)
        runningSince = now
    }

    private fun validMetadata(track: OtoListeningTrack): Boolean =
        track.title.isNotBlank() && track.artist.isNotBlank() &&
            !track.title.equals("Unknown track", true) &&
            !track.artist.equals("Unknown artist", true) &&
            !track.artist.equals("<unknown>", true)

    private fun threshold(): Long? {
        val track = active ?: return null
        if (track.durationMs <= 30000L || !validMetadata(track)) return null
        return minOf(track.durationMs / 2L, 240000L)
    }

    private fun qualify() {
        val track = active ?: return
        val required = threshold() ?: return
        if (recorded || saveFailed || startedAt == 0L || listenedMs < required) return

        val currentMode = mode ?: return
        if (currentMode != OtoLiveScrobbling.trackingMode(appContext)) return
        if (currentMode == "test") {
            recorded = OtoDryRunHistory.record(appContext, track, startedAt, listenedMs)
            saveFailed = !recorded
            if (recorded) {
                Log.d("OTO_HEARTS", "Dry-run qualified: ${track.source}, ${listenedMs / 1000}s listened")
            }
        } else if (currentMode.startsWith("live:")) {
            OtoLiveScrobbling.capture(appContext, track, startedAt, currentMode.removePrefix("live:"))
            // A qualified playback event is handed to the queue worker only once.
            recorded = true
        }
    }

    private fun schedule() {
        handler.removeCallbacks(timer)
        val required = threshold() ?: return
        if (runningSince == null || recorded || saveFailed) return
        handler.postDelayed(timer, (required - listenedMs).coerceAtLeast(1L))
    }

    private fun cancelNowPlaying() {
        nowPlayingTicket?.let { OtoNowPlaying.cancel(it) }
        nowPlayingTicket = null
    }

    private fun reset() {
        cancelNowPlaying()
        handler.removeCallbacks(timer)
        active = null
        startedAt = 0L
        listenedMs = 0L
        runningSince = null
        recorded = false
        saveFailed = false
    }

    fun close() {
        if (mode != null && mode == OtoLiveScrobbling.trackingMode(appContext)) {
            accrue(SystemClock.elapsedRealtime())
            qualify()
        }
        reset()
        mode = null
    }
}
