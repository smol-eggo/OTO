package dev.oto.player

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log

class OtoJingle(
    private val context: Context
) {

    private var player: MediaPlayer? = null

    fun play() {

        val preferences = context.getSharedPreferences(
            OtoSounds.PREFERENCES,
            Context.MODE_PRIVATE
        )

        if (!preferences.getBoolean(OtoSounds.STARTUP_KEY, true)) return

        val audioManager = context.getSystemService(
            Context.AUDIO_SERVICE
        ) as AudioManager

        if (audioManager.isMusicActive) return

        if (
            audioManager.ringerMode !=
            AudioManager.RINGER_MODE_NORMAL
        ) return

        if (
            audioManager.getStreamVolume(
                AudioManager.STREAM_MUSIC
            ) == 0
        ) return

        try {

            player = MediaPlayer.create(
                context,
                R.raw.oto_startup
            )

            player?.apply {

                setVolume(0.35f, 0.35f)

                setOnCompletionListener { media ->

                    if (player === media) {

                        player = null
                    }

                    media.release()
                }

                start()
            }

        } catch (e: Exception) {

            Log.w(
                "OTO",
                "Startup jingle unavailable",
                e
            )

            stop()
        }
    }

    fun stop() {

        player?.release()

        player = null
    }
}