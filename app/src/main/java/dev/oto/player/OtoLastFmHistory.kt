package dev.oto.player

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import java.io.File
import java.io.FileNotFoundException

/** Recent OTO-confirmed submissions only; never imports test history. */
object OtoLastFmHistory {
    private const val LIMIT = 100

    private fun file(context: Context, owner: String): AtomicFile {
        require(owner.matches(Regex("[0-9a-f]{64}")))
        return AtomicFile(File(context.noBackupFilesDir, "oto_sent_" + owner + ".json"))
    }

    private fun read(file: AtomicFile): List<OtoPendingScrobble> {
        val raw = try { file.readFully() } catch (e: FileNotFoundException) {
            if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) throw e
            return emptyList()
        }
        val array = JSONArray(String(raw, Charsets.UTF_8))
        return (0 until array.length()).map { OtoPendingScrobble.fromJson(array.getJSONObject(it)) }
    }

    @Synchronized
    fun record(context: Context, entry: OtoPendingScrobble) {
        try {
            val file = file(context, entry.owner)
            val previous = read(file)
            val entries = (listOf(entry) + previous.filterNot { it.id == entry.id }).take(LIMIT)
            val array = JSONArray()
            entries.forEach { array.put(it.toJson()) }
            val stream = file.startWrite()
            try {
                stream.write(array.toString().toByteArray(Charsets.UTF_8))
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        } catch (_: Exception) {
            // Server acceptance must not be retried if local history cannot be saved.
            Log.w("OTO_SYNC", "Accepted listen history could not be saved")
        }
    }

    fun heldLines(context: Context): List<String> {
        return try {
            val account = OtoLastFmAccountStore(context).load() ?: return listOf("Connect Last.fm first")
            val owner = OtoLiveScrobbling.ownerId(account)
            OtoScrobbleQueue(context).pendingFor(owner).filter {
                it.state == "held" || it.state == "sending" || it.state == "ignored"
            }.map {
                val status = if (it.state == "ignored") "Ignored ${it.reason}" else "Review"
                "$status: ${it.title} · ${it.artist}"
            }.ifEmpty { listOf("No held or ignored listens") }
        } catch (_: Exception) {
            listOf("Queue unavailable")
        }
    }

    @Synchronized
    fun lines(context: Context): List<String> {
        return try {
            val account = OtoLastFmAccountStore(context).load() ?: return listOf("Connect Last.fm first")
            val owner = OtoLiveScrobbling.ownerId(account)
            val pending = OtoScrobbleQueue(context).pendingFor(owner).map {
                val status = when (it.state) {
                    "held", "sending" -> "Held"
                    "ignored" -> "Ignored"
                    else -> "Queued"
                }
                "$status: ${it.title} · ${it.artist}"
            }
            val sent = read(file(context, owner)).map {
                "Sent (${it.source}): ${it.title} · ${it.artist}"
            }
            (pending + sent).ifEmpty { listOf("No OTO listens recorded yet") }
        } catch (_: Exception) {
            listOf("Listening history unavailable")
        }
    }
}
