package dev.oto.player

import android.content.Context
import android.graphics.Color

data class OtoPalette(
    val id: String,
    val name: String,
    val background: Int,
    val bubblegum: Int,
    val accent: Int,
    val ink: Int,
    val cream: Int,
    val muted: Int,
    val selectedText: Int,
    val darkBackground: Boolean
)

object OtoTheme {

    private const val PREFERENCES = "oto_theme_settings"
    private const val THEME_KEY = "active_theme"

    private fun palette(
        id: String,
        name: String,
        background: String,
        bubblegum: String,
        accent: String,
        ink: String,
        cream: String,
        muted: String,
        selectedText: String = cream,
        darkBackground: Boolean = false
    ) = OtoPalette(
        id, name,
        Color.parseColor(background),
        Color.parseColor(bubblegum),
        Color.parseColor(accent),
        Color.parseColor(ink),
        Color.parseColor(cream),
        Color.parseColor(muted),
        Color.parseColor(selectedText),
        darkBackground
    )

    val palettes = listOf(
        palette(
            "bubblegum_riot", "Bubblegum Riot",
            "#FBD5E5", "#F47EAE", "#DF2980", "#171019",
            "#FFF5F9", "#8C3D64"
        ),
        palette(
            "midnight_mourning", "Midnight Mourning",
            "#1B1428", "#70509F", "#A968F0", "#E9D9FF",
            "#1B1428", "#B4A0CE", "#171019", true
        ),
        palette(
            "acid_angel", "Acid Angel",
            "#CADC99", "#A6CA73", "#557B35", "#233C29",
            "#F3FFD8", "#365428", "#FFFFFF"
        ),
        palette(
            "black_heart", "Black Heart",
            "#171719", "#A84A5B", "#D92C48", "#FFF0EF",
            "#171719", "#AE939A", "#FFFFFF", true
        ),
        palette(
            "orange_creamsicle", "Orange Creamsicle",
            "#FFF0D7", "#F9B970", "#EF781F", "#472B18",
            "#FFF9ED", "#895027", "#2C1506"
        ),
        palette(
            "sugar_static", "Sugar Static",
            "#F8F9FF", "#A6B0FF", "#5368DE", "#24243B",
            "#FFFFFF", "#515991", "#FFFFFF"
        )
    )

    @Volatile
    private var active = palettes.first()

    val activeId: String get() = active.id
    val name: String get() = active.name
    val background: Int get() = active.background
    val bubblegum: Int get() = active.bubblegum
    val accent: Int get() = active.accent
    val ink: Int get() = active.ink
    val cream: Int get() = active.cream
    val muted: Int get() = active.muted
    val selectedText: Int get() = active.selectedText
    val darkBackground: Boolean get() = active.darkBackground

    val version: String get() = OtoRelease.version

    fun initialize(context: Context) {
        val saved = context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(THEME_KEY, null)
        active = palettes.firstOrNull { it.id == saved } ?: palettes.first()
    }

    fun select(context: Context, id: String) {
        val chosen = palettes.firstOrNull { it.id == id } ?: return
        active = chosen
        context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString(THEME_KEY, chosen.id)
            .apply()
    }
}

object OtoRelease {
    val version: String
        get() = BuildConfig.VERSION_NAME

    const val codename = "Bubblegum Rebellion"
    const val creator = "smol-eggo"
    const val creditDate = "December 2026"
}
