package dev.oto.player

enum class OtoPageType {
    NORMAL,
    PLAYBACK_OPTIONS,
    PLAY_QUEUE,
    RADIO_LIBRARY,
    RADIO_OPTIONS,
    RADIO_QUEUE
}

class OtoNavigation {

    enum class SoundMenu {
        SETTINGS,
        PREVIEW
    }

    data class Page(
        val title: String,
        val items: List<String> = emptyList(),
        var selected: Int = 0,
        val groups: List<Pair<String, List<OtoTrack>>> =
            emptyList(),
        val tracks: List<OtoTrack> = emptyList(),
        val type: OtoPageType = OtoPageType.NORMAL,
        val radioItems: List<OtoRadioItem> = emptyList(),
        val message: String? = null,
        val radioOptionIds: List<String> = emptyList(),
        val soundMenu: SoundMenu? = null,
        val displayMenu: Boolean = false,
        val themeMenu: Boolean = false,
        val systemMenu: Boolean = false,
        val lastFmMenu: Boolean = false,
        val lastFmAdvanced: Boolean = false,
        val lastFmDiagnostics: Boolean = false,
        val dryRunHistory: Boolean = false,
        val queueDiagnostics: Boolean = false
    )

    data class TrackSelection(
        val tracks: List<OtoTrack>,
        val index: Int
    )

    private val history = mutableListOf<Page>()

    private var library = emptyList<OtoTrack>()

    var current = createPage("Main Menu")
        private set

    fun setLibrary(tracks: List<OtoTrack>) {

        library = tracks
    }

    private fun createPage(title: String): Page {

        return when (title) {

            "Main Menu" -> Page(
                title,
                listOf(
                    "Now Playing",
                    "Music Library",
                    "YouTube Music",
                    "Last.fm",
                    "Settings"
                )
            )

            "Music Library" -> Page(
                title,
                listOf(
                    "Artists",
                    "Albums",
                    "Songs"
                )
            )

            "Artists" -> groupedPage(
                title,
                library.groupBy { it.artist }
            )

            "Albums" -> groupedPage(
                title,
                library.groupBy { it.album }
            )

            "Songs" -> trackPage(
                title,
                library.sortedBy {
                    it.title.lowercase()
                }
            )

            "YouTube Music" -> createRadioMenu()

            "Last.fm" -> lastFmPage(false, false)

            "Settings" -> Page(
                title,
                listOf(
                    "Themes",
                    "Audio",
                    "Display",
                    "System",
                    "About OTO"
                )
            )

            "System" -> Page(
                title = title,
                items = listOf("Choose Home App", "Android Settings"),
                systemMenu = true
            )

            else -> Page(title)
        }
    }

    // LOCAL LIBRARY

    private fun groupedPage(
        title: String,
        groups: Map<String, List<OtoTrack>>
    ): Page {

        val sorted = groups.entries
            .sortedBy { it.key.lowercase() }
            .map { it.key to it.value }

        return Page(
            title = title,
            items = sorted.map { it.first },
            groups = sorted
        )
    }

    private fun trackPage(
        title: String,
        tracks: List<OtoTrack>
    ): Page {

        return Page(
            title = title,
            items = tracks.map { it.title },
            tracks = tracks
        )
    }

    // RIOT RADIO

    private fun radioCategory(
        title: String,
        id: String
    ): OtoRadioItem {

        return OtoRadioItem(
            id = id,
            title = title,
            subtitle = "",
            browsable = true,
            playable = false
        )
    }

    private fun createRadioMenu(): Page {

        val categories = listOf(

            radioCategory(
                "Playlists",
                OtoRadio.PLAYLISTS
            ),

            radioCategory(
                "Artists",
                OtoRadio.ARTISTS
            ),

            radioCategory(
                "Albums",
                OtoRadio.ALBUMS
            ),

            radioCategory(
                "Songs",
                OtoRadio.SONGS
            ),

            radioCategory(
                "Recently Played",
                OtoRadio.RECENT
            ),

            radioCategory(
                "For You",
                OtoRadio.HOME
            )
        )

        return Page(

            title = "YouTube Music",

            items = categories.map { it.title },

            type = OtoPageType.RADIO_LIBRARY,

            radioItems = categories
        )
    }

    fun openRadioPage(
        item: OtoRadioItem
    ): Page {

        history.add(current)

        current = Page(

            title = item.title,

            type = OtoPageType.RADIO_LIBRARY,

            message = "Loading..."
        )

        return current
    }

    fun completeRadioBrowse(
        page: Page,
        result: Result<List<OtoRadioItem>>
    ) {

        if (current !== page) return

        current = result.fold(

            onSuccess = { items ->

                Page(

                    title = page.title,

                    items = items.map { it.title },

                    type = OtoPageType.RADIO_LIBRARY,

                    radioItems = items,

                    message = if (items.isEmpty()) {
                        "No music found"
                    } else {
                        null
                    }
                )
            },

            onFailure = {

                Page(

                    title = page.title,

                    type = OtoPageType.RADIO_LIBRARY,

                    message = "Connection unavailable"
                )
            }
        )
    }
// RIOT RADIO PLAYBACK OPTIONS

    private fun radioOptionsPage(
        radio: OtoRadio
    ): Page {

        val options = mutableListOf<Pair<String, String>>()

        listOf(
            "shuffle_action",
            "loop_mode_action"
        ).forEach { id ->

            radio.customActionLabel(id)?.let {

                options.add(id to it)
            }
        }

        options.add("oto_queue" to "Play Queue")

        listOf(
            "thumbs_up_action",
            "thumbs_down_action"
        ).forEach { id ->

            radio.customActionLabel(id)?.let {

                options.add(id to it)
            }
        }

        return Page(

            title = "Playback Options",

            items = options.map { it.second },

            type = OtoPageType.RADIO_OPTIONS,

            radioOptionIds = options.map { it.first }
        )
    }

    fun openRadioOptions(radio: OtoRadio) {

        if (
            current.type == OtoPageType.RADIO_OPTIONS
        ) return

        history.add(current)

        current = radioOptionsPage(radio)
    }

    fun refreshRadioOptions(radio: OtoRadio) {

        if (
            current.type != OtoPageType.RADIO_OPTIONS
        ) return

        val selection = current.selected

        val selectedId =
            current.radioOptionIds.getOrNull(selection)

        current = radioOptionsPage(radio)

        val updatedSelection =
            current.radioOptionIds.indexOf(selectedId)

        current.selected = if (updatedSelection >= 0) {

            updatedSelection

        } else {

            selection.coerceIn(
                0,
                current.items.lastIndex.coerceAtLeast(0)
            )
        }
    }

    fun openRadioQueue(radio: OtoRadio) {

        val queue = radio.controller?.queue.orEmpty()

        val activeId =
            radio.controller?.playbackState?.activeQueueItemId

        val activeIndex = queue.indexOfFirst {

            it.queueId == activeId
        }

        history.add(current)

        current = Page(

            title = "Radio Queue",

            items = queue.mapIndexed { index, item ->

                val title =
                    item.description.title?.toString()
                        ?: "Unknown"

                if (item.queueId == activeId) {

                    "▶ $title"

                } else {

                    "${index + 1}. $title"
                }
            },

            selected = activeIndex.coerceAtLeast(0),

            type = OtoPageType.RADIO_QUEUE,

            message = if (queue.isEmpty()) {

                "Queue unavailable"

            } else {

                null
            }
        )
    }
    // PLAYBACK OPTIONS

    private fun playbackOptionsPage(
        player: OtoPlayer
    ): Page {

        val shuffle =
            if (player.shuffleEnabled) "On" else "Off"

        val repeat = when (player.repeatMode) {

            OtoRepeatMode.OFF -> "Off"

            OtoRepeatMode.ALL -> "All"

            OtoRepeatMode.ONE -> "One"
        }

        return Page(

            title = "Playback Options",

            items = listOf(
                "Shuffle: $shuffle",
                "Repeat: $repeat",
                "Play Queue"
            ),

            type = OtoPageType.PLAYBACK_OPTIONS
        )
    }

    fun openPlaybackOptions(player: OtoPlayer) {

        if (current.type ==
            OtoPageType.PLAYBACK_OPTIONS
        ) return

        history.add(current)

        current = playbackOptionsPage(player)
    }

    fun refreshPlaybackOptions(player: OtoPlayer) {

        if (current.type !=
            OtoPageType.PLAYBACK_OPTIONS
        ) return

        val selection = current.selected

        current = playbackOptionsPage(player)

        current.selected = selection
    }

    // PLAY QUEUE

    fun openQueue(player: OtoPlayer) {

        if (current.type ==
            OtoPageType.PLAY_QUEUE
        ) return

        val tracks = player.playQueue

        history.add(current)

        current = Page(

            title = "Play Queue",

            items = tracks.mapIndexed { i, track ->

                "${i + 1}. ${track.title}"
            },

            selected = player.queuePosition
                .coerceIn(
                    0,
                    tracks.lastIndex.coerceAtLeast(0)
                ),

            type = OtoPageType.PLAY_QUEUE
        )
    }

    // SOUND SETTINGS

    private fun soundSettingsPage(sounds: OtoSounds): Page {
        val buttons = if (sounds.enabled) "On" else "Off"
        val startup = if (sounds.startupEnabled) "On" else "Off"

        return Page(
            title = "Sound Settings",
            items = listOf(
                "Button Sounds: $buttons",
                "Startup Jingle: $startup",
                "Preview Sounds"
            ),
            soundMenu = SoundMenu.SETTINGS
        )
    }

    fun openSoundSettings(sounds: OtoSounds) {
        history.add(current)
        current = soundSettingsPage(sounds)
    }

    fun refreshSoundSettings(sounds: OtoSounds) {
        if (current.soundMenu != SoundMenu.SETTINGS) return
        val selection = current.selected
        current = soundSettingsPage(sounds)
        current.selected = selection
    }

    fun openSoundPreview() {
        history.add(current)
        current = Page(
            title = "Preview Sounds",
            items = listOf("Navigate", "Select", "Back"),
            soundMenu = SoundMenu.PREVIEW
        )
    }

    // DISPLAY SETTINGS

    private fun displaySettingsPage(settings: OtoDisplaySettings): Page {
        val modes = OtoDisplayMode.values()
        val active = settings.mode

        return Page(
            title = "Display",
            items = modes.map { mode ->
                if (mode == active) "${mode.label}  ✓" else mode.label
            } + "Standby Artwork: ${if (settings.standbyArtwork) "On" else "Off"}",
            selected = active.ordinal,
            displayMenu = true
        )
    }

    fun openDisplaySettings(settings: OtoDisplaySettings) {
        history.add(current)
        current = displaySettingsPage(settings)
    }

    fun refreshDisplaySettings(settings: OtoDisplaySettings) {
        if (!current.displayMenu) return
        val selection = current.selected
        current = displaySettingsPage(settings)
        current.selected = selection.coerceIn(0, current.items.lastIndex)
    }

    // CHAMELEON: THEMES

    private fun themeSettingsPage(): Page {
        val active = OtoTheme.activeId
        val palettes = OtoTheme.palettes

        return Page(
            title = "Themes",
            items = palettes.map { palette ->
                if (palette.id == active) "${palette.name}  ✓" else palette.name
            },
            selected = palettes.indexOfFirst { it.id == active }.coerceAtLeast(0),
            themeMenu = true
        )
    }

    fun openThemeSettings() {
        history.add(current)
        current = themeSettingsPage()
    }

    fun refreshThemeSettings() {
        if (current.themeMenu) current = themeSettingsPage()
    }

    // CONNECTED HEARTS: LOCAL DRY-RUN

    private fun lastFmPage(live: Boolean, automatic: Boolean): Page = Page(
        title = "Last.fm",
        items = listOf(
            "Account", "Scrobbling: ${if (automatic) "On" else if (live) "Paused" else "Off"}",
            "Listening History", "Sync Status", "Sync Now", "Advanced"
        ),
        lastFmMenu = true
    )

    fun openLastFmMenu(live: Boolean, automatic: Boolean) {
        history.add(current)
        current = lastFmPage(live, automatic)
    }

    private fun diagnosticMenu(enabled: Boolean): Page = Page(
        title = "Diagnostics",
        items = listOf(
            "Test Tracking: ${if (enabled) "On" else "Off"}",
            "Dry-run History", "Queue Diagnostics", "API Diagnostics",
            "Auth Diagnostics", "Sync Diagnostics"
        ),
        lastFmDiagnostics = true
    )

    fun openLastFmAdvanced() {
        history.add(current)
        current = Page(
            title = "Last.fm Advanced",
            items = listOf("Use Own API Account", "Held Listens", "Retry Held") +
                (if (BuildConfig.DEBUG) listOf("Diagnostics") else emptyList()),
            lastFmAdvanced = true
        )
    }

    fun openLastFmDiagnostics(enabled: Boolean) {
        if (!BuildConfig.DEBUG) return
        history.add(current)
        current = diagnosticMenu(enabled)
    }

    fun refreshLastFmMenu(enabled: Boolean, live: Boolean, automatic: Boolean) {
        val selected = current.selected
        current = when {
            current.lastFmMenu -> lastFmPage(live, automatic)
            current.lastFmDiagnostics && BuildConfig.DEBUG -> diagnosticMenu(enabled)
            else -> return
        }
        current.selected = selected.coerceIn(0, current.items.lastIndex)
    }

    fun openDryRunHistory(lines: List<String>) {
        history.add(current)
        current = Page(
            title = "Dry-run History",
            items = lines,
            message = if (lines.isEmpty()) "No test listens yet" else null,
            dryRunHistory = true
        )
    }

    fun openQueueDiagnostics(kind: Int = 0): Page {
        history.add(current)
        current = Page(
            title = when (kind) {
                1 -> "API Diagnostics"
                2 -> "Auth Diagnostics"
                3 -> "Sync Status"
                4 -> "Sync Results"
                5 -> "Sync Diagnostics"
                6 -> "Listening History"
                7 -> "Held Listens"
                else -> "Queue Diagnostics"
            },
            message = if (kind == 4) "Uploading..." else "Loading...",
            queueDiagnostics = true
        )
        return current
    }

    fun completeQueueDiagnostics(page: Page, lines: List<String>) {
        if (current !== page) return
        current = page.copy(items = lines, message = null)
    }

    // NAVIGATION

    fun move(direction: Int) {

        val count = current.items.size

        if (count == 0) return

        current.selected =
            (current.selected + direction + count) % count
    }

    fun select(): TrackSelection? {

        if (current.items.isEmpty()) return null

        if (current.type != OtoPageType.NORMAL) {

            return null
        }

        if (current.tracks.isNotEmpty()) {

            return TrackSelection(
                current.tracks,
                current.selected
            )
        }

        if (current.groups.isNotEmpty()) {

            val group =
                current.groups[current.selected]

            val tracks = group.second.sortedWith(
                compareBy<OtoTrack> {
                    it.album.lowercase()
                }
                    .thenBy { it.trackNumber }
                    .thenBy { it.title.lowercase() }
            )

            history.add(current)

            current = trackPage(group.first, tracks)

            return null
        }

        open(current.items[current.selected])

        return null
    }

    fun open(title: String) {

        if (current.title == title) return

        history.add(current)

        current = createPage(title)
    }

    fun back() {

        if (history.isNotEmpty()) {

            current = history.removeAt(
                history.lastIndex
            )
        }
    }

    fun home() {

        history.clear()

        current = createPage("Main Menu")
    }
}