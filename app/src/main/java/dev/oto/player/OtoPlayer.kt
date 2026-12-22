package dev.oto.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.PowerManager
import android.util.Log

enum class OtoRepeatMode {
    OFF,
    ALL,
    ONE
}

class OtoPlayer(
    private val context: Context,
    private val onChanged: () -> Unit
) {

    private var engine: MediaPlayer? = null

    private var ready = false
    private var wantsPlay = false
    private var hasFocus = false

    private var originalQueue = emptyList<OtoTrack>()
    private var queue = emptyList<OtoTrack>()
    private var index = -1

    var playbackInstance: Long = 0L
        private set

    var shuffleEnabled = false
        private set

    var repeatMode = OtoRepeatMode.OFF
        private set

    var status = "Nothing playing"
        private set

    val currentTrack: OtoTrack?
        get() = queue.getOrNull(index)

    val playQueue: List<OtoTrack>
        get() = queue.toList()

    val queuePosition: Int
        get() = index

    val queueSize: Int
        get() = queue.size

    val isPlaying: Boolean
        get() = ready && engine?.isPlaying == true

    val audioSessionId: Int
        get() = if (ready) {
            engine?.audioSessionId ?: 0
        } else 0

    val position: Long
        get() = if (ready) {
            engine?.currentPosition?.toLong() ?: 0L
        } else 0L

    private val audioManager =
        context.getSystemService(
            Context.AUDIO_SERVICE
        ) as AudioManager

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val focusRequest =
        AudioFocusRequest.Builder(
            AudioManager.AUDIOFOCUS_GAIN
        )
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                if (change < 0) pause()
            }
            .build()

    // AUDIO FOCUS

    private fun acquireFocus(): Boolean {

        if (!hasFocus) {

            hasFocus = audioManager.requestAudioFocus(
                focusRequest
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        return hasFocus
    }

    private fun abandonFocus() {

        if (hasFocus) {

            audioManager.abandonAudioFocusRequest(
                focusRequest
            )

            hasFocus = false
        }
    }

    // QUEUE MANAGEMENT

    fun playQueue(
        tracks: List<OtoTrack>,
        startIndex: Int
    ) {

        if (startIndex !in tracks.indices) return

        originalQueue = tracks.toList()

        val selected = tracks[startIndex]

        if (shuffleEnabled) {

            queue = listOf(selected) +
                    tracks.filterIndexed { i, _ ->
                        i != startIndex
                    }.shuffled()

            play(0)

        } else {

            queue = originalQueue

            play(startIndex)
        }
    }

    fun playQueueItem(newIndex: Int) {

        if (newIndex in queue.indices) {

            play(newIndex)
        }
    }

    // SHUFFLE AND REPEAT

    fun toggleShuffle() {

        shuffleEnabled = !shuffleEnabled

        val current = currentTrack

        if (current != null) {

            if (shuffleEnabled) {

                queue = listOf(current) +
                        originalQueue.filter {
                            it.id != current.id
                        }.shuffled()

                index = 0

            } else {

                queue = originalQueue

                index = queue.indexOfFirst {
                    it.id == current.id
                }
            }
        }

        onChanged()
    }

    fun cycleRepeat() {

        repeatMode = when (repeatMode) {

            OtoRepeatMode.OFF -> OtoRepeatMode.ALL

            OtoRepeatMode.ALL -> OtoRepeatMode.ONE

            OtoRepeatMode.ONE -> OtoRepeatMode.OFF
        }

        onChanged()
    }

    // AUDIO PLAYBACK

    private fun play(newIndex: Int) {

        if (newIndex !in queue.indices) return

        engine?.release()
        engine = null

        ready = false
        wantsPlay = true
        index = newIndex
        playbackInstance++

        status = "Loading..."
        onChanged()

        val track = queue[index]
        val media = MediaPlayer()

        engine = media

        try {

            media.setAudioAttributes(attributes)

            media.setWakeMode(
                context,
                PowerManager.PARTIAL_WAKE_LOCK
            )

            media.setOnPreparedListener {

                if (engine === media) {

                    ready = true

                    if (wantsPlay && acquireFocus()) {

                        media.start()
                        status = "Playing"

                    } else {

                        status = "Paused"
                    }

                    onChanged()
                }
            }

            media.setOnSeekCompleteListener {

                if (engine === media) {
                    onChanged()
                }
            }

            media.setOnCompletionListener {

                if (engine === media) {

                    handleCompletion()
                }
            }

            media.setOnErrorListener { _, what, extra ->

                if (engine === media) {

                    Log.e(
                        "OTO_PLAYER",
                        "Playback error: $what / $extra"
                    )

                    fail()
                }

                true
            }

            media.setDataSource(context, track.uri)
            media.prepareAsync()

        } catch (e: Exception) {

            Log.e("OTO_PLAYER", "Cannot play track", e)

            fail()
        }
    }

    private fun handleCompletion() {

        when {

            repeatMode == OtoRepeatMode.ONE -> {

                play(index)
            }

            index + 1 in queue.indices -> {

                play(index + 1)
            }

            repeatMode == OtoRepeatMode.ALL &&
                    queue.isNotEmpty() -> {

                play(0)
            }

            else -> {

                wantsPlay = false
                status = "Finished"

                abandonFocus()
                onChanged()
            }
        }
    }

    private fun fail() {

        engine?.release()
        engine = null

        ready = false
        wantsPlay = false

        abandonFocus()

        status = "Playback error"

        onChanged()
    }

    // PLAYBACK CONTROLS

    fun toggle() {

        if (currentTrack == null) return

        if (isPlaying) {

            pause()
            return
        }

        if (engine == null || status == "Finished") {

            play(index)
            return
        }

        if (!ready) return

        if (acquireFocus()) {

            wantsPlay = true

            engine?.start()

            status = "Playing"

            onChanged()
        }
    }

    fun pause() {

        wantsPlay = false

        if (isPlaying) {

            engine?.pause()
        }

        if (currentTrack != null) {

            status = "Paused"
        }

        abandonFocus()

        onChanged()
    }

    fun next() {

        if (index + 1 in queue.indices) {

            play(index + 1)

        } else if (
            repeatMode == OtoRepeatMode.ALL &&
            queue.isNotEmpty()
        ) {

            play(0)
        }
    }

    fun previous() {

        if (position > 3000L) {

            seekTo(0L)

        } else if (index > 0) {

            play(index - 1)

        } else if (
            repeatMode == OtoRepeatMode.ALL &&
            queue.isNotEmpty()
        ) {

            play(queue.lastIndex)

        } else if (ready) {

            seekTo(0L)
        }
    }

    // SEEKING

    fun seekTo(positionMs: Long) {

        if (!ready) return

        val media = engine ?: return

        val duration = media.duration.toLong()

        if (duration <= 0) return

        val target = positionMs.coerceIn(
            0L,
            duration
        )

        media.seekTo(
            target,
            MediaPlayer.SEEK_CLOSEST
        )

        if (status == "Finished") {

            status = "Paused"
        }

        onChanged()
    }

    fun seekBy(deltaMs: Long) {

        seekTo(position + deltaMs)
    }

    // CLEANUP

    fun release() {

        engine?.release()
        engine = null

        ready = false
        wantsPlay = false

        abandonFocus()
    }
}
