package dev.oto.player

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

class OtoSounds(context: Context) {

    companion object {
        const val PREFERENCES = "oto_sound_settings"
        const val STARTUP_KEY = "startup_jingle"
        private const val BUTTON_KEY = "button_sounds"
    }

    private val preferences =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = preferences.getBoolean(BUTTON_KEY, false)
        set(value) {
            preferences.edit().putBoolean(BUTTON_KEY, value).apply()
        }

    var startupEnabled: Boolean
        get() = preferences.getBoolean(STARTUP_KEY, true)
        set(value) {
            preferences.edit().putBoolean(STARTUP_KEY, value).apply()
        }

    private val loaded = mutableSetOf<Int>()

    private val pool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val navigate: Int
    private val select: Int
    private val back: Int
    private var released = false

    init {
        pool.setOnLoadCompleteListener { _, id, status ->
            if (!released && status == 0) loaded.add(id)
        }

        navigate = pool.load(context, R.raw.oto_nav, 1)
        select = pool.load(context, R.raw.oto_select, 1)
        back = pool.load(context, R.raw.oto_back, 1)
    }

    fun play(action: OtoAction) {
        if (enabled) preview(action)
    }

    // Explicit previews work even if navigation sounds are disabled.
    fun preview(action: OtoAction) {
        if (released) return

        val sound = when (action) {
            OtoAction.UP, OtoAction.DOWN -> navigate
            OtoAction.SELECT, OtoAction.NOW_PLAYING -> select
            OtoAction.BACK, OtoAction.HOME -> back
            else -> return
        }

        if (sound !in loaded) return
        pool.play(sound, 0.35f, 0.35f, 1, 0, 1f)
    }

    fun release() {
        if (released) return
        released = true
        pool.setOnLoadCompleteListener(null)
        pool.release()
        loaded.clear()
    }
}
