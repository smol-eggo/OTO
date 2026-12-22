package dev.oto.player

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.Log

data class OtoRadioItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val browsable: Boolean,
    val playable: Boolean
)

class OtoRadio(
    private val context: Context
) {

    companion object {

        const val PACKAGE =
            "app.morphe.android.apps.youtube.music"

        const val LIBRARY =
            "morphe:aa:library"

        const val HOME =
            "morphe:aa:home"

        const val PLAYLISTS =
            "morphe-aa-library://collection/PLAYLISTS"

        const val ARTISTS =
            "morphe-aa-library://collection/ARTISTS"

        const val ALBUMS =
            "morphe-aa-library://collection/ALBUMS"

        const val SONGS =
            "morphe-aa-library://collection/SONGS"

        const val RECENT =
            "morphe-aa-library://collection/LAST_PLAYED"
    }

    private val component = ComponentName(
        PACKAGE,
        "com.google.android.apps.youtube.music.mediabrowser.MusicBrowserService"
    )

    private var browser: MediaBrowser? = null

    var controller: MediaController? = null
        private set

    private val listeningTracker by lazy { OtoListeningTracker(context.applicationContext) }
    private var listeningActive = false
    private var observedTrack: String? = null
    private var observedQueueId: Long? = null
    private var radioInstance = 0L

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            refreshListeningTracking()
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            refreshListeningTracking()
        }

        override fun onSessionDestroyed() {
            resetListening()
        }
    }

    val isConnected: Boolean
        get() = browser?.isConnected == true

    private class BrowseRequest(
        val parentId: String,
        val callback: (Result<List<OtoRadioItem>>) -> Unit
    )

    private var pendingRequest: BrowseRequest? = null

    private var subscribedParent: String? = null

    private var activeSubscription:
            MediaBrowser.SubscriptionCallback? = null

    // CONNECTION

    private val connectionCallback =
        object : MediaBrowser.ConnectionCallback() {

            override fun onConnected() {

                val connection = browser ?: return

                Log.d("OTO_RADIO", "Radio connected")

                try {

                    controller = MediaController(
                        context,
                        connection.sessionToken
                    )

                } catch (e: Exception) {

                    Log.w(
                        "OTO_RADIO",
                        "Controller unavailable",
                        e
                    )
                }

                try {
                    controller?.registerCallback(mediaCallback, Handler(Looper.getMainLooper()))
                    refreshListeningTracking()
                } catch (e: Exception) {
                    Log.w("OTO_HEARTS", "Radio listener unavailable: ${e.javaClass.simpleName}")
                }

                loadPendingRequest()
            }

            override fun onConnectionSuspended() {

                failConnection(
                    IllegalStateException(
                        "Morphe connection suspended"
                    )
                )
            }

            override fun onConnectionFailed() {

                failConnection(
                    IllegalStateException(
                        "Cannot connect to Morphe"
                    )
                )
            }
        }

    private fun connect() {

        if (browser != null) return

        try {

            browser = MediaBrowser(
                context,
                component,
                connectionCallback,
                null
            )

            browser?.connect()

        } catch (e: Exception) {

            failConnection(e)
        }
    }

    // LIBRARY BROWSING

    fun browse(
        parentId: String,
        callback: (Result<List<OtoRadioItem>>) -> Unit
    ) {

        cancelSubscription()

        pendingRequest = BrowseRequest(
            parentId,
            callback
        )

        if (isConnected) {

            loadPendingRequest()

        } else {

            connect()
        }
    }

    private fun loadPendingRequest() {

        val connection = browser ?: return
        val request = pendingRequest ?: return

        if (!connection.isConnected) return

        val subscription =
            object : MediaBrowser.SubscriptionCallback() {

                override fun onChildrenLoaded(
                    parentId: String,
                    children: MutableList<MediaBrowser.MediaItem>
                ) {

                    val items = children.mapNotNull { item ->

                        OtoRadioItem(

                            id = item.mediaId ?: return@mapNotNull null,

                            title = item.description.title
                                ?.toString()
                                ?: "Unknown",

                            subtitle = item.description.subtitle
                                ?.toString()
                                ?: "",

                            browsable = item.isBrowsable,

                            playable = item.isPlayable
                        )
                    }

                    completeRequest(
                        request,
                        Result.success(items)
                    )
                }

                override fun onError(parentId: String) {

                    completeRequest(
                        request,
                        Result.failure(
                            IllegalStateException(
                                "Unable to load radio library"
                            )
                        )
                    )
                }
            }

        subscribedParent = request.parentId
        activeSubscription = subscription

        try {

            connection.subscribe(
                request.parentId,
                subscription
            )

        } catch (e: Exception) {

            completeRequest(
                request,
                Result.failure(e)
            )
        }
    }

    private fun completeRequest(
        request: BrowseRequest,
        result: Result<List<OtoRadioItem>>
    ) {

        if (pendingRequest !== request) return

        pendingRequest = null

        cancelSubscription()

        request.callback(result)
    }

    private fun cancelSubscription() {

        val parent = subscribedParent
        val subscription = activeSubscription

        subscribedParent = null
        activeSubscription = null

        if (
            parent != null &&
            subscription != null &&
            isConnected
        ) {

            browser?.unsubscribe(
                parent,
                subscription
            )
        }
    }

    // REMOTE PLAYBACK

    fun play(item: OtoRadioItem): Boolean {

        if (!item.playable) return false

        val controls =
            controller?.transportControls ?: return false

        return try {

            controls.playFromMediaId(
                item.id,
                null
            )

            true

        } catch (e: Exception) {

            Log.w(
                "OTO_RADIO",
                "Playback request failed",
                e
            )

            false
        }
    }

    fun pause() {

        controller?.transportControls?.pause()
    }

    fun resume() {

        controller?.transportControls?.play()
    }

    fun next() {

        controller?.transportControls?.skipToNext()
    }

    fun previous() {

        controller?.transportControls?.skipToPrevious()
    }

    // CONNECTED HEARTS: RADIO DRY-RUN

    fun setListeningActive(active: Boolean) {
        listeningActive = active
        if (active) refreshListeningTracking() else resetListening()
    }

    fun refreshListeningTracking() {
        if (!listeningActive) return

        if (OtoLiveScrobbling.trackingMode(context) == null) {
            resetListening()
            return
        }

        try {
            val session = controller
            val metadata = session?.metadata
            val state = session?.playbackState

            val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)

            if (metadata == null || title.isNullOrBlank()) {
                resetListening()
                return
            }

            val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: "Unknown artist"
            val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
            val mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty()
            val key = listOf(mediaId, title, artist, album).joinToString("\u0000")
            val queueId = state?.activeQueueItemId?.takeIf { it >= 0L }

            val differentQueueItem = observedQueueId != null &&
                queueId != null && observedQueueId != queueId

            if (observedTrack != key || differentQueueItem) {
                radioInstance++
                observedTrack = key
                observedQueueId = queueId
            } else if (queueId != null) {
                observedQueueId = queueId
            }

            listeningTracker.update(
                OtoListeningTrack(
                    instanceId = "radio:$radioInstance",
                    source = "Radio",
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)
                ),
                state?.state == PlaybackState.STATE_PLAYING &&
                    (state?.playbackSpeed ?: 0f) > 0f
            )
        } catch (e: Exception) {
            Log.w("OTO_HEARTS", "Radio tracking unavailable: ${e.javaClass.simpleName}")
            resetListening()
        }
    }

    private fun resetListening() {
        listeningTracker.close()
        observedTrack = null
        observedQueueId = null
    }

    // CONNECTION CLEANUP

    private fun failConnection(error: Throwable) {

        val request = pendingRequest

        close()

        request?.callback(
            Result.failure(error)
        )
    }

    fun close() {

        pendingRequest = null

        cancelSubscription()

        listeningActive = false
        resetListening()

        runCatching { controller?.unregisterCallback(mediaCallback) }
        controller = null

        browser?.disconnect()

        browser = null
    }
}