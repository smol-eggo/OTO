package dev.oto.player

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

/** A qualified listen. Its ID must stay unchanged across submission retries. */
data class OtoPendingScrobble(
    val id: String,
    val source: String,
    val artist: String,
    val title: String,
    val album: String,
    val durationMs: Long,
    val startedAt: Long,
    val owner: String = "",
    val state: String = "pending",
    val reason: Int = 0
) {
    init {
        require(id.isNotBlank())
        require(source == "Local" || source == "Radio")
        require(artist.isNotBlank() && title.isNotBlank())
        require(durationMs > 30_000L && startedAt > 0L)
        require(state in listOf("pending", "sending", "held", "ignored"))
    }

    internal fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("source", source)
        .put("artist", artist)
        .put("title", title)
        .put("album", album)
        .put("durationMs", durationMs)
        .put("startedAt", startedAt)
        .put("owner", owner)
        .put("state", state)
        .put("reason", reason)

    companion object {
        internal fun fromJson(json: JSONObject): OtoPendingScrobble =
            OtoPendingScrobble(
                id = json.getString("id"),
                source = json.getString("source"),
                artist = json.getString("artist"),
                title = json.getString("title"),
                album = json.getString("album"),
                durationMs = json.getLong("durationMs"),
                startedAt = json.getLong("startedAt"),
                owner = json.optString("owner", ""),
                state = json.optString("state", "pending"),
                reason = json.optInt("reason", 0)
            )
    }
}

/**
 * Persistent FIFO for future authenticated submissions.
 * Never imports dry-run history. No network or automatic dispatch.
 * All access is serialized across instances in OTO's single app process.
 * Future callers must perform disk operations off the UI thread.
 */
class OtoScrobbleQueue internal constructor(private val path: File) {

    private val file = AtomicFile(path)

    constructor(context: Context) : this(
        File(context.noBackupFilesDir, "oto_pending_scrobbles.json")
    )

    private fun read(): List<OtoPendingScrobble> {
        val bytes = try {
            file.readFully()
        } catch (e: FileNotFoundException) {
            // An inaccessible existing file is an error, not an empty queue.
            if (path.exists() || File(path.path + ".bak").exists()) throw e
            return emptyList()
        }

        val root = JSONObject(String(bytes, Charsets.UTF_8))
        check(root.getInt("version") == 1) { "Unsupported queue format" }
        val entries = root.getJSONArray("entries")
        val result = (0 until entries.length()).map {
            OtoPendingScrobble.fromJson(entries.getJSONObject(it))
        }
        check(result.distinctBy { it.id }.size == result.size) {
            "Duplicate IDs in stored queue"
        }
        return result
    }

    private fun write(entries: List<OtoPendingScrobble>) {
        val array = JSONArray()
        entries.forEach { array.put(it.toJson()) }
        val bytes = JSONObject()
            .put("version", 1)
            .put("entries", array)
            .toString().toByteArray(Charsets.UTF_8)

        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
        // Android AtomicFile may log certain commit failures rather than throw.
        check(read() == entries) { "Queue commit could not be verified" }
    }

    fun snapshot(): List<OtoPendingScrobble> = synchronized(LOCK) {
        read()
    }

    fun pendingFor(owner: String): List<OtoPendingScrobble> {
        require(owner.isNotBlank())
        return snapshot().filter { it.owner == owner }
    }

    fun enqueue(entry: OtoPendingScrobble): Boolean = synchronized(LOCK) {
        val entries = read()
        if (entries.any { it.id == entry.id }) return@synchronized false
        write(entries + entry)
        true
    }

    fun transition(
        id: String, owner: String, from: String, to: String, reason: Int = 0
    ): Boolean = synchronized(LOCK) {
        require(owner.isNotBlank())
        val entries = read()
        val entry = entries.firstOrNull {
            it.id == id && it.owner == owner && it.state == from
        } ?: return@synchronized false
        write(entries.map {
            if (it.id == entry.id) it.copy(state = to, reason = reason) else it
        })
        true
    }

    /** Interrupted requests may already have reached Last.fm. Never replay automatically. */
    fun recoverInterrupted(owner: String) = synchronized(LOCK) {
        require(owner.isNotBlank())
        val entries = read()
        if (entries.any { it.owner == owner && it.state == "sending" }) {
            write(entries.map {
                if (it.owner == owner && it.state == "sending") it.copy(state = "held")
                else it
            })
        }
    }

    fun retryHeld(owner: String): Int = synchronized(LOCK) {
        require(owner.isNotBlank())
        val entries = read()
        val count = entries.count { it.owner == owner && it.state == "held" }
        if (count > 0) write(entries.map {
            if (it.owner == owner && it.state == "held") it.copy(state = "pending", reason = 0)
            else it
        })
        count
    }

    /** Remove only a confirmed entry, never the entire queue. */
    fun acknowledge(id: String): Boolean = synchronized(LOCK) {
        val entries = read()
        if (entries.none { it.id == id }) return@synchronized false
        write(entries.filterNot { it.id == id })
        true
    }

    companion object {
        private val LOCK = Any()

        /**
         * Exercises the exact queue implementation with synthetic entries in a
         * separate, disposable file. Never writes to the real queue.
         */
        fun diagnostics(context: Context): List<String> {
            val lines = mutableListOf<String>()
            val testPath = File(
                context.noBackupFilesDir,
                "oto_queue_test_" + UUID.randomUUID().toString() + ".json"
            )
            val test = OtoScrobbleQueue(testPath)

            try {
                val live = OtoScrobbleQueue(context)
                val before = live.snapshot()
                lines.add("Pending: ${before.size}")

                val local = OtoPendingScrobble(
                    UUID.randomUUID().toString(), "Local",
                    "OTO Test Artist", "Local Test", "Diagnostics", 120_000L, 1_700_000_000L, "test-owner-local"
                )
                val radio = local.copy(
                    id = UUID.randomUUID().toString(),
                    source = "Radio",
                    title = "Radio Test",
                    owner = "test-owner-radio"
                )

                check(test.enqueue(local) && test.enqueue(radio))
                check(test.snapshot() == listOf(local, radio))
                lines.add("Queue storage: OK")

                val reopened = OtoScrobbleQueue(testPath)
                check(reopened.snapshot() == listOf(local, radio))
                lines.add("Reopen + FIFO: OK")

                check(!reopened.enqueue(local))
                check(reopened.snapshot() == listOf(local, radio))
                lines.add("Duplicate guard: OK")

                check(reopened.pendingFor("test-owner-local") == listOf(local))
                check(reopened.pendingFor("test-owner-radio") == listOf(radio))
                check(reopened.pendingFor("other-owner").isEmpty())
                lines.add("Account isolation: OK")

                check(!reopened.acknowledge("unknown-id"))
                check(reopened.acknowledge(local.id))
                check(OtoScrobbleQueue(testPath).snapshot() == listOf(radio))
                check(reopened.acknowledge(radio.id))
                check(OtoScrobbleQueue(testPath).snapshot().isEmpty())
                lines.add("Acknowledgement: OK")

                check(live.snapshot() == before)
                lines.add("Test isolation: OK")
            } catch (e: Exception) {
                Log.w("OTO_HEARTS", "Queue test failed: ${e.javaClass.simpleName}")
                lines.add("Diagnostics: FAILED")
            } finally {
                synchronized(LOCK) { AtomicFile(testPath).delete() }
            }
            return lines
        }
    }
}
