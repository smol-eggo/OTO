package dev.oto.player

import android.content.Context

enum class OtoDisplayMode(val label: String) {
    CLASSIC("Classic"),
    SPECTRUM("Spectrum"),
    ARTWORK("Artwork")
}

class OtoDisplaySettings(context: Context) {
    private val preferences = context.getSharedPreferences(
        "oto_display_settings",
        Context.MODE_PRIVATE
    )

    var standbyArtwork: Boolean
        get() = preferences.getBoolean("standby_artwork", false)
        set(value) {
            preferences.edit().putBoolean("standby_artwork", value).apply()
        }

    var mode: OtoDisplayMode
        get() {
            val saved = preferences.getString("playback_layout", null)
            return OtoDisplayMode.values().firstOrNull {
                it.name == saved
            } ?: OtoDisplayMode.SPECTRUM
        }
        set(value) {
            preferences.edit().putString("playback_layout", value.name).apply()
        }
}
