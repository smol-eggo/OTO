package dev.oto.player

import android.graphics.Bitmap
import android.media.MediaMetadata
import android.net.Uri
import android.media.session.PlaybackState
import android.os.SystemClock

data class OtoPlayingTrack(
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long
)

data class OtoRadioArtwork(
    val key: String,
    val bitmap: Bitmap?,
    val uris: List<Uri>
)

class OtoPlaybackView(
    private val local: OtoPlayer,
    private val radio: OtoRadio,
    private val radioSelected: () -> Boolean
) {

    val isRadio: Boolean
        get() = radioSelected()

    val localArtworkUri: Uri?
        get() = if (isRadio) null else local.currentTrack?.uri

    val radioArtwork: OtoRadioArtwork?
        get() {
            if (!isRadio) return null
            val metadata = radio.controller?.metadata ?: return null

            val bitmap = listOf(
                MediaMetadata.METADATA_KEY_ALBUM_ART,
                MediaMetadata.METADATA_KEY_ART,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON
            ).firstNotNullOfOrNull { key -> metadata.getBitmap(key) }

            val uris = listOf(
                MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                MediaMetadata.METADATA_KEY_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI
            ).mapNotNull { key ->
                metadata.getString(key)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { Uri.parse(it) }
            }.distinct()

            val identity = listOf(
                metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty(),
                metadata.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
                metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty(),
                metadata.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
                metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
                if (bitmap == null) "no-bitmap" else "bitmap",
                uris.joinToString("|")
            ).joinToString("\u0000")

            return OtoRadioArtwork(identity, bitmap, uris)
        }

    val sourceLabel: String
        get() = if (isRadio) {
            "YOUTUBE MUSIC"
        } else {
            "LOCAL MUSIC"
        }

    val currentTrack: OtoPlayingTrack?
        get() {

            if (!isRadio) {

                return local.currentTrack?.let {

                    OtoPlayingTrack(
                        title = it.title,
                        artist = it.artist,
                        album = it.album,
                        duration = it.duration
                    )
                }
            }

            val metadata =
                radio.controller?.metadata ?: return null

            val title = metadata.getString(
                MediaMetadata.METADATA_KEY_TITLE
            ) ?: metadata.getString(
                MediaMetadata.METADATA_KEY_DISPLAY_TITLE
            ) ?: return null

            return OtoPlayingTrack(

                title = title,

                artist = metadata.getString(
                    MediaMetadata.METADATA_KEY_ARTIST
                ) ?: "Unknown artist",

                album = metadata.getString(
                    MediaMetadata.METADATA_KEY_ALBUM
                ) ?: "",

                duration = metadata.getLong(
                    MediaMetadata.METADATA_KEY_DURATION
                )
            )
        }

    val isPlaying: Boolean
        get() = if (isRadio) {

            radio.controller?.playbackState?.state ==
                    PlaybackState.STATE_PLAYING

        } else {

            local.isPlaying
        }

    val position: Long
        get() {

            if (!isRadio) return local.position

            val state =
                radio.controller?.playbackState ?: return 0L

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

            val duration = currentTrack?.duration ?: 0L

            return if (duration > 0L) {

                position.coerceIn(0L, duration)

            } else {

                position.coerceAtLeast(0L)
            }
        }

    val audioSessionId: Int
        get() = if (isRadio) 0 else local.audioSessionId

    val queueSize: Int
        get() = if (isRadio) 0 else local.queueSize

    val queuePosition: Int
        get() = if (isRadio) -1 else local.queuePosition

    val shuffleEnabled: Boolean
        get() = !isRadio && local.shuffleEnabled

    val repeatMode: OtoRepeatMode
        get() = if (isRadio) {
            OtoRepeatMode.OFF
        } else {
            local.repeatMode
        }

    val status: String
        get() {

            if (!isRadio) return local.status

            return when (
                radio.controller?.playbackState?.state
            ) {

                PlaybackState.STATE_PLAYING ->
                    "Playing"

                PlaybackState.STATE_PAUSED ->
                    "Paused"

                PlaybackState.STATE_BUFFERING,
                PlaybackState.STATE_CONNECTING ->
                    "Loading..."

                PlaybackState.STATE_ERROR ->
                    "Playback error"

                PlaybackState.STATE_STOPPED ->
                    "Stopped"

                else ->
                    "Waiting for playback"
            }
        }
}