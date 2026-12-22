package dev.oto.player

import android.content.Context
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Best-effort Now Playing notifications, never queued or retried.
 * The latest request supersedes stale ones from either playback source.
 */
object OtoNowPlaying {
    private class Request(val id: Long, val track: OtoListeningTrack, val owner: String)
    private val ids = AtomicLong()
    private val current = AtomicReference<Request?>()
    private val worker = Executors.newSingleThreadExecutor()

    fun publish(context: Context, track: OtoListeningTrack, owner: String): Long {
        val app = context.applicationContext
        val request = Request(ids.incrementAndGet(), track, owner)
        current.set(request)
        worker.execute {
            fun allowed() = current.get() === request &&
                OtoLiveScrobbling.automaticOwner(app) == owner

            try {
                if (!allowed()) return@execute
                val account = OtoLastFmAccountStore(app).load() ?: return@execute
                if (OtoLiveScrobbling.ownerId(account) != owner || !allowed()) return@execute
                val result = OtoLastFmClient(account.apiKey, account.sharedSecret)
                    .nowPlaying(track, account.sessionKey)
                if (result == OtoLastFmClient.Outcome.Accepted) {
                    Log.d("OTO_HEARTS", "Now Playing accepted: " + track.source)
                } else {
                    Log.d("OTO_HEARTS", "Now Playing not confirmed")
                }
            } catch (_: Exception) {
                Log.d("OTO_HEARTS", "Now Playing unavailable")
            }
        }
        return request.id
    }

    fun cancel(id: Long) {
        val request = current.get()
        if (request?.id == id) current.compareAndSet(request, null)
    }
}
