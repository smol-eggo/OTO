package dev.oto.player

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Manual synchronization first: the same drain engine can later be invoked
 * by an Android network-constrained job. No dry-run entries are imported.
 */
object OtoScrobbleSync {
    private val worker = Executors.newSingleThreadExecutor()
    private const val LIMIT = 20

    private class Report(
        var accepted: Int = 0,
        var held: Int = 0,
        var ignored: Int = 0,
        var message: String = "Queue checked",
        var retry: Boolean = false,
        var block: Boolean = false
    )

    private fun drain(
        queue: OtoScrobbleQueue,
        owner: String,
        allowed: () -> Boolean,
        onAccepted: (OtoPendingScrobble) -> Unit = {},
        send: (OtoPendingScrobble) -> OtoLastFmClient.Outcome
    ): Report {
        val report = Report()
        if (!allowed()) {
            report.message = "Live capture is off"
            return report
        }
        queue.recoverInterrupted(owner)
        val ready = queue.pendingFor(owner).filter { it.state == "pending" }.take(LIMIT)
        for (entry in ready) {
            if (!allowed()) {
                report.message = "Sync paused"
                break
            }
            // Persist in-flight before touching the network.
            check(queue.transition(entry.id, owner, "pending", "sending"))
            if (!allowed()) {
                check(queue.transition(entry.id, owner, "sending", "pending"))
                report.message = "Sync paused"
                break
            }
            val result = try { send(entry) } catch (_: Exception) {
                OtoLastFmClient.Outcome.Unknown
            }

            when (result) {
                OtoLastFmClient.Outcome.Accepted -> {
                    check(queue.acknowledge(entry.id))
                    report.accepted++
                    onAccepted(entry)
                }
                is OtoLastFmClient.Outcome.Ignored -> {
                    check(queue.transition(entry.id, owner, "sending", "ignored", result.code))
                    report.ignored++
                }
                is OtoLastFmClient.Outcome.ApiError -> {
                    // The API explicitly rejected the request. Retain the original.
                    check(queue.transition(entry.id, owner, "sending", "pending", result.code))
                    report.message = "Last.fm error: ${result.code}"
                    report.retry = result.code in listOf(11, 16, 29)
                    report.block = !report.retry
                    break
                }
                is OtoLastFmClient.Outcome.HttpError -> {
                    check(queue.transition(entry.id, owner, "sending", "held", result.status))
                    report.held++
                    report.message = "HTTP ${result.status}: review"
                    report.retry = true
                    break
                }
                OtoLastFmClient.Outcome.Unknown -> {
                    check(queue.transition(entry.id, owner, "sending", "held"))
                    report.held++
                    report.message = "Unconfirmed: review"
                    report.retry = true
                    break
                }
            }
        }
        return report
    }

    private class RunResult(
        val lines: List<String>,
        val retry: Boolean = false,
        val block: Boolean = false,
        val status: String = "Queue checked"
    )

    private fun perform(
        context: Context,
        automatic: Boolean,
        continueWork: () -> Boolean
    ): RunResult {
        return try {
            val account = OtoLastFmAccountStore(context).load()
                ?: return RunResult(listOf("Connect Last.fm first"), block = true,
                    status = "Connect account")
            val owner = OtoLiveScrobbling.ownerId(account)
            val allowed = {
                continueWork() && OtoLiveScrobbling.trackingMode(context) == "live:" + owner &&
                    (!automatic || OtoLiveScrobbling.automaticOwner(context) == owner)
            }
            if (!allowed()) return RunResult(listOf("Sync paused"), status = "Paused")
            val queue = OtoScrobbleQueue(context)
            val client = OtoLastFmClient(account.apiKey, account.sharedSecret)
            val report = drain(queue, owner, allowed, { accepted ->
                OtoLastFmHistory.record(context, accepted)
            }) {
                client.scrobble(it, account.sessionKey)
            }
            val remaining = queue.pendingFor(owner)
            val pending = remaining.count { it.state == "pending" }
            Log.d("OTO_SYNC", "Accepted=${report.accepted} ignored=${report.ignored} held=${report.held}")
            RunResult(
                listOf(
                    "Accepted: " + report.accepted,
                    "Ignored: " + report.ignored,
                    "Held: " + remaining.count { it.state == "held" || it.state == "sending" },
                    "Pending: " + pending,
                    report.message
                ),
                retry = report.retry && pending > 0,
                block = report.block,
                status = if (report.message == "Queue checked") "Sent: ${report.accepted}" else report.message
            )
        } catch (_: Exception) {
            Log.w("OTO_SYNC", "Queue or account unavailable")
            RunResult(listOf("Sync failed", "Queue retained for review"),
                block = true, status = "Storage error")
        }
    }

    fun sync(context: Context, complete: (List<String>) -> Unit) {
        val app = context.applicationContext
        worker.execute {
            val result = perform(app, false) { true }
            if (result.block && OtoLiveScrobbling.automaticEnabled(app)) {
                OtoLiveScrobbling.disableAutomatic(app, result.status)
            }
            complete(result.lines)
        }
    }

    /**
     * All real sends, even manual and job requests, share this serial worker.
     * The OS only starts automatic work with its network constraint satisfied.
     */
    fun automaticSync(context: Context, running: () -> Boolean, complete: (Boolean) -> Unit) {
        val app = context.applicationContext
        worker.execute {
            if (!running()) return@execute
            val result = perform(app, true, running)
            if (OtoLiveScrobbling.automaticEnabled(app)) {
                if (result.block) OtoLiveScrobbling.disableAutomatic(app, result.status)
                else OtoLiveScrobbling.noteAutomaticStatus(app, result.status)
            }
            complete(result.retry && OtoLiveScrobbling.automaticEnabled(app))
        }
    }

    /** Called on new qualifying listens, enabling auto, and OTO startup. */
    fun kickIfPending(context: Context) {
        val app = context.applicationContext
        // Avoid scheduling work at all while automatic sync is off.
        if (!OtoLiveScrobbling.automaticEnabled(app)) return
        worker.execute {
            try {
                val owner = OtoLiveScrobbling.automaticOwner(app) ?: return@execute
                if (OtoScrobbleQueue(app).pendingFor(owner).any {
                    it.state == "pending" || it.state == "sending"
                }) {
                    OtoScrobbleJob.schedule(app)
                }
            } catch (_: Exception) {
                OtoLiveScrobbling.noteAutomaticStatus(app, "Schedule failed")
                Log.w("OTO_SYNC", "Automatic scheduling failed")
            }
        }
    }

    /** Entirely synthetic data, with no network calls or real queue access. */
    fun diagnostics(context: Context): List<String> {
        val path = File(context.noBackupFilesDir, "oto_sync_test_" + UUID.randomUUID() + ".json")
        val queue = OtoScrobbleQueue(path)
        val lines = mutableListOf<String>()
        try {
            val first = OtoPendingScrobble(
                "first", "Local", "Test artist", "First", "Test", 120_000L,
                1_700_000_000L, "owner-a"
            )
            val second = first.copy(id = "second", source = "Radio")
            val other = first.copy(id = "other", owner = "owner-b")
            check(queue.enqueue(first) && queue.enqueue(second) && queue.enqueue(other))
            val result = drain(queue, "owner-a", { true }) {
                if (it.id == first.id) OtoLastFmClient.Outcome.Accepted
                else OtoLastFmClient.Outcome.ApiError(16)
            }
            check(result.accepted == 1 && queue.snapshot().none { it.id == "first" })
            lines.add("Accepted removal: OK")
            check(queue.pendingFor("owner-a").single().state == "pending")
            check(result.retry && !result.block)
            lines.add("API retry retained: OK")
            check(queue.pendingFor("owner-b").single() == other)
            lines.add("Account isolation: OK")
            drain(queue, "owner-a", { true }) { OtoLastFmClient.Outcome.Unknown }
            check(queue.pendingFor("owner-a").single().state == "held")
            var calls = 0
            drain(queue, "owner-a", { true }) {
                calls++
                OtoLastFmClient.Outcome.Unknown
            }
            check(calls == 0)
            lines.add("Unknown reply held: OK")
            val third = first.copy(id = "third", state = "sending")
            check(queue.enqueue(third))
            drain(queue, "owner-a", { true }) {
                calls++
                OtoLastFmClient.Outcome.Unknown
            }
            check(calls == 0 && queue.pendingFor("owner-a").all { it.state == "held" })
            lines.add("Crash recovery: OK")
            val fourth = first.copy(id = "fourth")
            check(queue.enqueue(fourth))
            drain(queue, "owner-a", { true }) { OtoLastFmClient.Outcome.Ignored(3) }
            check(queue.pendingFor("owner-a").first { it.id == "fourth" }.state == "ignored")
            lines.add("Ignored retained: OK")
        } catch (_: Exception) {
            lines.add("Diagnostics: FAILED")
        } finally {
            AtomicFile(path).delete()
        }
        return lines
    }
}
