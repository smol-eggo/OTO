package dev.oto.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Binder
import android.os.IBinder
import android.util.Log
import android.view.KeyEvent

class OtoPlaybackService : Service() {

    companion object {

        const val CHANNEL_ID = "oto_playback"
        const val NOTIFICATION_ID = 101

        const val ACTION_STOP = "dev.oto.player.STOP"
        const val ACTION_TOGGLE = "dev.oto.player.TOGGLE"
        const val ACTION_NEXT = "dev.oto.player.NEXT"
        const val ACTION_PREVIOUS = "dev.oto.player.PREVIOUS"
    }

    private val binder = LocalBinder()

    lateinit var player: OtoPlayer
        private set

    private lateinit var mediaSession: MediaSession

    var onPlayerChanged: (() -> Unit)? = null

    private var foreground = false
    private val listeningTracker by lazy { OtoListeningTracker(applicationContext) }

    inner class LocalBinder : Binder() {

        fun getService(): OtoPlaybackService {
            return this@OtoPlaybackService
        }
    }

    override fun onCreate() {

        super.onCreate()

        createNotificationChannel()

        player = OtoPlayer(applicationContext) {

            refreshListeningTracking()
            refreshPlaybackState()

            onPlayerChanged?.invoke()
        }

        setupMediaSession()
    }

    override fun onBind(intent: Intent?): IBinder {

        return binder
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {

            ACTION_STOP -> {

                stopPlayback()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE -> {

                player.toggle()
                return START_NOT_STICKY
            }

            ACTION_NEXT -> {

                player.next()
                return START_NOT_STICKY
            }

            ACTION_PREVIOUS -> {

                player.previous()
                return START_NOT_STICKY
            }
        }

        startForeground(
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )

        foreground = true

        refreshPlaybackState()

        return START_NOT_STICKY
    }

    fun refreshListeningTracking() {
        if (!::player.isInitialized) return

        val track = player.currentTrack?.let {
            OtoListeningTrack(
                instanceId = "local:${player.playbackInstance}",
                source = "Local",
                title = it.title,
                artist = it.artist,
                album = it.album,
                durationMs = it.duration
            )
        }

        listeningTracker.update(track, player.isPlaying)
    }

    // MEDIA SESSION

    private fun setupMediaSession() {

        mediaSession = MediaSession(this, "OTO")

        mediaSession.setCallback(
            object : MediaSession.Callback() {

                override fun onPlay() {

                    if (!player.isPlaying) {
                        player.toggle()
                    }
                }

                override fun onPause() {

                    player.pause()
                }

                override fun onSkipToNext() {

                    player.next()
                }

                override fun onSkipToPrevious() {

                    player.previous()
                }

                override fun onStop() {

                    stopPlayback()
                }

                override fun onMediaButtonEvent(
                    mediaButtonIntent: Intent
                ): Boolean {

                    @Suppress("DEPRECATION")
                    val event = mediaButtonIntent
                        .getParcelableExtra<KeyEvent>(
                            Intent.EXTRA_KEY_EVENT
                        )

                    if (event == null) {
                        return super.onMediaButtonEvent(
                            mediaButtonIntent
                        )
                    }

                    val supported = event.keyCode in setOf(
                        KeyEvent.KEYCODE_HEADSETHOOK,
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        KeyEvent.KEYCODE_MEDIA_PLAY,
                        KeyEvent.KEYCODE_MEDIA_PAUSE,
                        KeyEvent.KEYCODE_MEDIA_NEXT,
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                        KeyEvent.KEYCODE_MEDIA_STOP
                    )

                    if (!supported) {
                        return super.onMediaButtonEvent(
                            mediaButtonIntent
                        )
                    }

                    if (event.action == KeyEvent.ACTION_DOWN &&
                        event.repeatCount == 0
                    ) {

                        Log.d(
                            "OTO",
                            "MEDIA SESSION: " +
                                    KeyEvent.keyCodeToString(
                                        event.keyCode
                                    )
                        )

                        when (event.keyCode) {

                            KeyEvent.KEYCODE_HEADSETHOOK,
                            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                                player.toggle()

                            KeyEvent.KEYCODE_MEDIA_PLAY ->
                                onPlay()

                            KeyEvent.KEYCODE_MEDIA_PAUSE ->
                                onPause()

                            KeyEvent.KEYCODE_MEDIA_NEXT ->
                                player.next()

                            KeyEvent.KEYCODE_MEDIA_PREVIOUS ->
                                player.previous()

                            KeyEvent.KEYCODE_MEDIA_STOP ->
                                stopPlayback()
                        }
                    }

                    return true
                }
            }
        )

        mediaSession.setSessionActivity(
            openAppPendingIntent()
        )
    }

    private fun refreshPlaybackState() {

        if (!::mediaSession.isInitialized) return

        val track = player.currentTrack

        val state = when {

            player.status == "Loading..." ->
                PlaybackState.STATE_BUFFERING

            player.status == "Playback error" ->
                PlaybackState.STATE_ERROR

            player.status == "Finished" ->
                PlaybackState.STATE_STOPPED

            player.isPlaying ->
                PlaybackState.STATE_PLAYING

            track != null ->
                PlaybackState.STATE_PAUSED

            else ->
                PlaybackState.STATE_NONE
        }

        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or
                            PlaybackState.ACTION_PAUSE or
                            PlaybackState.ACTION_PLAY_PAUSE or
                            PlaybackState.ACTION_SKIP_TO_NEXT or
                            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                            PlaybackState.ACTION_STOP
                )
                .setState(
                    state,
                    player.position,
                    if (player.isPlaying) 1f else 0f
                )
                .build()
        )

        if (track != null) {

            mediaSession.setMetadata(
                MediaMetadata.Builder()
                    .putString(
                        MediaMetadata.METADATA_KEY_TITLE,
                        track.title
                    )
                    .putString(
                        MediaMetadata.METADATA_KEY_ARTIST,
                        track.artist
                    )
                    .putString(
                        MediaMetadata.METADATA_KEY_ALBUM,
                        track.album
                    )
                    .putLong(
                        MediaMetadata.METADATA_KEY_DURATION,
                        track.duration
                    )
                    .build()
            )
        }

        if (foreground &&
            (player.status == "Finished" ||
                    player.status == "Playback error")
        ) {

            endForeground()
            return
        }

        mediaSession.isActive =
            foreground && track != null

        if (foreground) {
            updateNotification()
        }
    }

    // NOTIFICATION

    private fun createNotificationChannel() {

        val channel = NotificationChannel(
            CHANNEL_ID,
            "OTO Playback",
            NotificationManager.IMPORTANCE_LOW
        )

        channel.description = "OTO music playback controls"
        channel.setShowBadge(false)

        val manager =
            getSystemService(NotificationManager::class.java)

        manager.createNotificationChannel(channel)
    }

    private fun openAppPendingIntent(): PendingIntent {

        val intent = Intent(
            this,
            MainActivity::class.java
        ).apply {

            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun mediaAction(
        icon: Int,
        title: String,
        action: String,
        requestCode: Int
    ): Notification.Action {

        val intent = Intent(
            this,
            OtoPlaybackService::class.java
        ).apply {

            this.action = action
        }

        val pendingIntent = PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
        )

        return Notification.Action.Builder(
            Icon.createWithResource(this, icon),
            title,
            pendingIntent
        ).build()
    }

    private fun buildNotification(): Notification {

        val track = player.currentTrack

        val playIcon = if (player.isPlaying) {

            android.R.drawable.ic_media_pause

        } else {

            android.R.drawable.ic_media_play
        }

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(
                android.R.drawable.ic_media_play
            )
            .setContentTitle(
                track?.title ?: "OTO"
            )
            .setContentText(
                track?.artist ?: "OTO"
            )
            .setContentIntent(openAppPendingIntent())
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                mediaAction(
                    android.R.drawable.ic_media_previous,
                    "Previous",
                    ACTION_PREVIOUS,
                    1
                )
            )
            .addAction(
                mediaAction(
                    playIcon,
                    if (player.isPlaying) "Pause" else "Play",
                    ACTION_TOGGLE,
                    2
                )
            )
            .addAction(
                mediaAction(
                    android.R.drawable.ic_media_next,
                    "Next",
                    ACTION_NEXT,
                    3
                )
            )
            .addAction(
                mediaAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Stop",
                    ACTION_STOP,
                    4
                )
            )
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(
                        mediaSession.sessionToken
                    )
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun updateNotification() {

        val manager =
            getSystemService(NotificationManager::class.java)

        manager.notify(
            NOTIFICATION_ID,
            buildNotification()
        )
    }

    // SERVICE CLEANUP
    fun yieldToRadio() {
        stopPlayback()
    }
    private fun stopPlayback() {

        foreground = false

        mediaSession.isActive = false

        player.pause()

        endForeground()
    }

    private fun endForeground() {

        foreground = false

        mediaSession.isActive = false

        stopForeground(STOP_FOREGROUND_REMOVE)

        stopSelf()
    }

    override fun onDestroy() {

        listeningTracker.close()
        onPlayerChanged = null

        if (::mediaSession.isInitialized) {

            mediaSession.isActive = false
            mediaSession.release()
        }

        if (::player.isInitialized) {

            player.release()
        }

        super.onDestroy()
    }
}
