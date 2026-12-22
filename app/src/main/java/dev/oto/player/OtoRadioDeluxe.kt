package dev.oto.player

import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.SystemClock
import android.util.Log

fun OtoRadio.seekBy(deltaMs: Long): Boolean {

    val remote = controller ?: return false
    val state = remote.playbackState ?: return false

    if (
        state.actions and PlaybackState.ACTION_SEEK_TO == 0L
    ) {

        return false
    }

    var position = state.position.coerceAtLeast(0L)

    if (
        state.state == PlaybackState.STATE_PLAYING &&
        state.lastPositionUpdateTime > 0L
    ) {

        val elapsed = (
                SystemClock.elapsedRealtime() -
                        state.lastPositionUpdateTime
                ).coerceAtLeast(0L)

        position += (
                elapsed * state.playbackSpeed
                ).toLong()
    }

    val duration = remote.metadata?.getLong(
        MediaMetadata.METADATA_KEY_DURATION
    ) ?: 0L

    val target = if (duration > 0L) {

        (position + deltaMs).coerceIn(
            0L,
            duration
        )

    } else {

        (position + deltaMs).coerceAtLeast(0L)
    }

    return try {

        remote.transportControls.seekTo(target)

        true

    } catch (e: Exception) {

        Log.w(
            "OTO_DELUXE",
            "Radio seek failed",
            e
        )

        false
    }
}

fun OtoRadio.logCapabilities() {

    val remote = controller ?: return

    val state = remote.playbackState

    Log.d(
        "OTO_DELUXE",
        "=== RADIO CAPABILITIES ==="
    )

    Log.d(
        "OTO_DELUXE",
        "ACTIONS=${state?.actions}"
    )

    state?.customActions?.forEach { action ->

        Log.d(
            "OTO_DELUXE",
            "CUSTOM=${action.name} ID=${action.action}"
        )
    }

    val queue = remote.queue.orEmpty()

    Log.d(
        "OTO_DELUXE",
        "QUEUE_SIZE=${queue.size}"
    )

    Log.d(
        "OTO_DELUXE",
        "ACTIVE_QUEUE_ID=${state?.activeQueueItemId}"
    )

    queue.take(30).forEach { item ->

        Log.d(
            "OTO_DELUXE",
            "QUEUE_ITEM=${item.description.title} " +
                    "QUEUE_ID=${item.queueId}"
        )
    }

    Log.d(
        "OTO_DELUXE",
        "=== CAPABILITIES COMPLETE ==="
    )
}

fun OtoRadio.customActionLabel(
    actionId: String
): String? {

    return controller?.playbackState
        ?.customActions
        ?.firstOrNull {
            it.action == actionId
        }
        ?.name
        ?.toString()
}

fun OtoRadio.sendRadioAction(
    actionId: String
): Boolean {

    val remote = controller ?: return false

    val action = remote.playbackState
        ?.customActions
        ?.firstOrNull {
            it.action == actionId
        } ?: return false

    return try {

        remote.transportControls.sendCustomAction(
            action.action,
            action.extras
        )

        true

    } catch (e: Exception) {

        Log.w(
            "OTO_DELUXE",
            "Radio action failed",
            e
        )

        false
    }
}