package dev.oto.player

import android.content.Context
import android.util.Log
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Explicit live-capture opt-in. Real listens are stored, not dispatched yet.
 * All writes occur on a single I/O worker. Dry-run history is never read here.
 */
object OtoLiveScrobbling {
    private const val PREFS = "oto_live_scrobbling"
    private const val OWNER = "enabled_owner"
    private const val AUTO = "automatic_owner"
    private const val AUTO_STATUS = "automatic_status"
    private val worker = Executors.newSingleThreadExecutor()

    @Volatile private var storageError = false

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun ownerId(account: OtoLastFmAccount): String {
        val raw = account.apiKey.lowercase(Locale.ROOT) + "\u0000" +
            account.username.lowercase(Locale.ROOT)
        return MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun enabledOwner(context: Context): String? =
        prefs(context).getString(OWNER, null)?.takeIf { it.isNotBlank() }

    fun isEnabled(context: Context): Boolean = enabledOwner(context) != null

    fun enable(context: Context, owner: String) {
        require(owner.matches(Regex("[0-9a-f]{64}")))
        // The user explicitly chose live capture, so test tracking must stop.
        OtoDryRunHistory.setEnabled(context, false)
        prefs(context).edit().putString(OWNER, owner).remove(AUTO).remove(AUTO_STATUS).apply()
    }

    fun disable(context: Context) {
        prefs(context).edit().remove(OWNER).remove(AUTO).remove(AUTO_STATUS).apply()
        OtoScrobbleJob.cancel(context)
    }

    fun automaticOwner(context: Context): String? =
        enabledOwner(context)?.takeIf {
            !OtoDryRunHistory.isEnabled(context) && prefs(context).getString(AUTO, null) == it
        }

    fun automaticEnabled(context: Context): Boolean = automaticOwner(context) != null

    fun enableAutomatic(context: Context): Boolean {
        val owner = enabledOwner(context) ?: return false
        if (OtoDryRunHistory.isEnabled(context)) return false
        prefs(context).edit().putString(AUTO, owner).putString(AUTO_STATUS, "Waiting").apply()
        OtoScrobbleSync.kickIfPending(context)
        return true
    }

    fun disableAutomatic(context: Context, status: String = "Off") {
        prefs(context).edit().remove(AUTO).putString(AUTO_STATUS, status).apply()
        OtoScrobbleJob.cancel(context)
    }

    fun noteAutomaticStatus(context: Context, status: String) {
        prefs(context).edit().putString(AUTO_STATUS, status).apply()
    }

    // One mode at a time; each tracker resets its elapsed time when mode changes.
    fun trackingMode(context: Context): String? =
        if (OtoDryRunHistory.isEnabled(context)) "test"
        else enabledOwner(context)?.let { "live:" + it }

    private fun entry(track: OtoListeningTrack, startedAt: Long, owner: String) =
        OtoPendingScrobble(
            id = UUID.randomUUID().toString(),
            source = track.source,
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            startedAt = startedAt,
            owner = owner
        )

    /** Accept only an already-qualified listen from the current live mode. */
    fun capture(context: Context, track: OtoListeningTrack, startedAt: Long, owner: String) {
        val app = context.applicationContext
        val listen = entry(track, startedAt, owner)
        worker.execute {
            try {
                if (trackingMode(app) != "live:" + owner) return@execute
                val account = OtoLastFmAccountStore(app).load() ?: return@execute
                if (ownerId(account) != owner) return@execute
                OtoScrobbleQueue(app).enqueue(listen)
                storageError = false
                Log.d("OTO_HEARTS", "Live listen queued: " + listen.source)
                OtoScrobbleSync.kickIfPending(app)
            } catch (_: Exception) {
                storageError = true
                Log.w("OTO_HEARTS", "Live queue write failed")
            }
        }
    }

    fun status(context: Context): List<String> {
        val owner = enabledOwner(context)
        return try {
            val account = OtoLastFmAccountStore(context).load()
            val active = account?.let { ownerId(it) }
            val entries = OtoScrobbleQueue(context).snapshot()
            val own = entries.filter { active != null && it.owner == active }
            listOf(
                "Account: " + if (account == null) "Not connected" else "Connected",
                "Scrobbling: " + if (owner != null && owner == active) {
                    if (automaticEnabled(context)) "On" else "Paused"
                } else "Off",
                "Pending listens: " + own.count { it.state == "pending" },
                "Held for review: " + own.count { it.state == "held" || it.state == "sending" },
                "Ignored: " + own.count { it.state == "ignored" },
                "Other account: " + (entries.size - own.size),
                "Storage: " + if (storageError) "Write failed" else "OK",
                "Upload: " + if (automaticEnabled(context)) "Automatic" else "Manual",
                "Auto: " + prefs(context).getString(AUTO_STATUS, "Off")
            )
        } catch (_: Exception) {
            listOf("Account or queue unavailable", "Upload: Manual")
        }
    }
}
