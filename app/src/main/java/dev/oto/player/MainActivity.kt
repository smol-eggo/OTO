package dev.oto.player

import android.Manifest
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var screen: OtoScreen
    private lateinit var sounds: OtoSounds
    private val displaySettings by lazy { OtoDisplaySettings(this) }

    private val navigation = OtoNavigation()
    private val lastFmAccount by lazy {
        OtoLastFmAccountDialog(this) { refreshListeningMode() }
    }
    private var enablingLiveCapture = false

    private val radio by lazy {
        OtoRadio(this)
    }

    private var radioSelected = false
        set(value) {
            field = value
            radio.setListeningActive(value)
        }

    private var playbackService: OtoPlaybackService? = null
    private var serviceBound = false

    private val deferredTransportKeys = mutableSetOf<Int>()
    private val seekingTransportKeys = mutableSetOf<Int>()

    private val standbyKeyguard by lazy {
        getSystemService(Context.KEYGUARD_SERVICE)
                as KeyguardManager
    }

    private val audioManager by lazy {
        getSystemService(Context.AUDIO_SERVICE)
                as AudioManager
    }

    // SERVICE CONNECTION

    private val serviceConnection =
        object : ServiceConnection {

            override fun onServiceConnected(
                name: ComponentName?,
                binder: IBinder?
            ) {

                val localBinder =
                    binder as OtoPlaybackService.LocalBinder

                val service = localBinder.getService()

                playbackService = service

                screen = OtoScreen(
                    this@MainActivity,
                    navigation,
                    OtoPlaybackView(
                        service.player,
                        radio
                    ) {
                        radioSelected
                    }
                )

                service.onPlayerChanged = {

                    if (::screen.isInitialized) {
                        screen.onPlaybackChanged()
                    }
                }

                setContentView(screen)

                setShowWhenLocked(true)

                hideAndroid()

                Log.d("OTO", "Playback service connected")
            }

            override fun onServiceDisconnected(
                name: ComponentName?
            ) {

                playbackService = null

                Log.w("OTO", "Playback service disconnected")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {

        super.onCreate(savedInstanceState)
        OtoScrobbleSync.kickIfPending(applicationContext)

        OtoTheme.initialize(this)

        sounds = OtoSounds(this)

        supportActionBar?.hide()

        lifecycle.addObserver(
            OtoWakeController(this) {
                if (::screen.isInitialized) screen else null
            }
        )

        window.setDecorFitsSystemWindows(false)

        applyOtoTheme()

        hideAndroid()

        val intent = Intent(
            this,
            OtoPlaybackService::class.java
        )

        serviceBound = bindService(
            intent,
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )

        requestMusicAccess()
    }

    private fun startPlaybackService() {

        val intent = Intent(
            this,
            OtoPlaybackService::class.java
        )

        startForegroundService(intent)
    }

    // MUSIC ACCESS

    private fun requestMusicAccess() {

        val permission = if (Build.VERSION.SDK_INT >= 33) {

            "android.permission.READ_MEDIA_AUDIO"

        } else {

            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (checkSelfPermission(permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {

            loadLibrary()

        } else {

            requestPermissions(
                arrayOf(permission), 100
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {

        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == 100 &&
            grantResults.firstOrNull() ==
            PackageManager.PERMISSION_GRANTED
        ) {

            loadLibrary()

        } else if (requestCode == 100) {

            Log.w("OTO", "Music access denied")
        }

        if (
            requestCode == 101 &&
            ::screen.isInitialized
        ) {

            screen.invalidate()
        }
    }

    private fun loadLibrary() {

        Thread {

            try {

                val tracks = OtoLibrary.scan(
                    applicationContext
                )

                runOnUiThread {

                    if (!isDestroyed) {

                        navigation.setLibrary(tracks)

                        if (::screen.isInitialized) {

                            screen.invalidate()
                        }

                        Log.d(
                            "OTO",
                            "Library loaded: ${tracks.size} tracks"
                        )
                    }
                }

            } catch (e: Exception) {

                Log.e("OTO", "Library scan failed", e)
            }

        }.start()
    }

    // VISUALIZER PERMISSION

    private fun requestSpectrumAccess() {

        if (radioSelected || displaySettings.mode != OtoDisplayMode.SPECTRUM) return

        val permission =
            Manifest.permission.RECORD_AUDIO

        if (checkSelfPermission(permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {

            return
        }

        val preferences =
            getPreferences(Context.MODE_PRIVATE)

        if (preferences.getBoolean(
                "spectrum_permission_requested",
                false
            )
        ) {

            return
        }

        preferences.edit()
            .putBoolean(
                "spectrum_permission_requested",
                true
            )
            .apply()

        requestPermissions(
            arrayOf(permission), 101
        )
    }

    // IMMERSIVE MODE

    override fun onWindowFocusChanged(
        hasFocus: Boolean
    ) {

        super.onWindowFocusChanged(hasFocus)

        if (hasFocus) {

            hideAndroid()

            if (::screen.isInitialized) {
                screen.invalidate()
            }

        } else {

            deferredTransportKeys.clear()
            seekingTransportKeys.clear()
        }
    }

    private fun applyOtoTheme() {
        window.decorView.setBackgroundColor(OtoTheme.background)
        window.statusBarColor = OtoTheme.background
        window.navigationBarColor = OtoTheme.background

        val lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS

        window.insetsController?.setSystemBarsAppearance(
            if (OtoTheme.darkBackground) 0 else lightBars,
            lightBars
        )

        if (::screen.isInitialized) screen.invalidate()
    }

    private fun hideAndroid() {

        window.insetsController?.apply {

            systemBarsBehavior =
                WindowInsetsController
                    .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

            hide(WindowInsets.Type.systemBars())
        }
    }

    // MUSIC SOURCE SWITCHING

    private fun selectLocalSource() {

        if (radioSelected) {

            radio.pause()

            radioSelected = false

            Log.d("OTO", "Source: Local music")
        }
    }

    private fun playRadioItem(item: OtoRadioItem) {

        val service = playbackService ?: return

        if (radio.controller == null) {

            Log.w("OTO_RADIO", "Controller unavailable")
            return
        }

        deferredTransportKeys.clear()
        seekingTransportKeys.clear()

        service.yieldToRadio()

        if (radio.play(item)) {

            radioSelected = true

            navigation.open("Now Playing")

            screen.invalidate()

            Log.d(
                "OTO_RADIO",
                "Playback requested: ${item.title}"
            )

        } else {

            Log.w(
                "OTO_RADIO",
                "Unable to start radio playback"
            )
        }
    }

    // RIOT RADIO TRANSPORT

    private fun handleRadioTransport(
        action: OtoAction
    ): Boolean {

        if (!radioSelected) return false

        when (action) {

            OtoAction.PLAY_PAUSE -> {

                val state =
                    radio.controller?.playbackState?.state

                if (
                    state == PlaybackState.STATE_PLAYING ||
                    state == PlaybackState.STATE_BUFFERING
                ) {

                    radio.pause()

                } else {

                    radio.resume()
                }
            }

            OtoAction.NEXT -> {

                radio.next()
            }

            OtoAction.PREVIOUS -> {

                radio.previous()
            }

            else -> return false
        }

        if (::screen.isInitialized) {

            screen.invalidate()
        }

        return true
    }

    // SUNDIAL INPUT

    override fun dispatchKeyEvent(
        event: KeyEvent
    ): Boolean {

        if (
            standbyKeyguard.isKeyguardLocked ||
            (::screen.isInitialized && screen.isStandby)
        ) {

            deferredTransportKeys.clear()
            seekingTransportKeys.clear()

            return handleStandbyKey(event)
        }

        val action = OtoInput.map(event.keyCode)
            ?: return super.dispatchKeyEvent(event)

        if (
            !::screen.isInitialized ||
            playbackService == null
        ) {

            return super.dispatchKeyEvent(event)
        }

        val transportKey =
            action == OtoAction.NEXT ||
                    action == OtoAction.PREVIOUS

        if (transportKey) {

            if (handleTransportKey(event, action)) {

                return true
            }
        }

        if (event.action == KeyEvent.ACTION_DOWN) {

            val repeatable =
                action == OtoAction.UP ||
                        action == OtoAction.DOWN

            if (event.repeatCount == 0 || repeatable) {

                handleAction(action)
            }
        }

        return true
    }

    // SLEEPING BEAUTY: STANDBY INPUT

    private fun handleStandbyKey(
        event: KeyEvent
    ): Boolean {

        if (
            event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        ) {

            return super.dispatchKeyEvent(event)
        }

        val action = OtoInput.map(event.keyCode)

        if (
            action == OtoAction.SELECT ||
            event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER
        ) {

            if (
                event.action == KeyEvent.ACTION_UP &&
                !event.isCanceled
            ) {

                unlockStandby()
            }

            return true
        }

        if (
            event.action != KeyEvent.ACTION_DOWN ||
            event.repeatCount != 0
        ) {

            return true
        }

        if (
            action != null &&
            handleRadioTransport(action)
        ) {

            return true
        }

        val player = playbackService?.player

        when (action) {

            OtoAction.PLAY_PAUSE -> {

                player?.let {

                    if (it.currentTrack != null) {

                        if (!it.isPlaying) {
                            startPlaybackService()
                        }

                        it.toggle()
                    }
                }
            }

            OtoAction.NEXT -> {

                player?.let {

                    if (it.currentTrack != null) {

                        startPlaybackService()
                        it.next()
                    }
                }
            }

            OtoAction.PREVIOUS -> {

                player?.let {

                    if (it.currentTrack != null) {

                        startPlaybackService()
                        it.previous()
                    }
                }
            }

            OtoAction.UP -> {

                changeVolume(
                    AudioManager.ADJUST_RAISE
                )
            }

            OtoAction.DOWN -> {

                changeVolume(
                    AudioManager.ADJUST_LOWER
                )
            }

            else -> Unit
        }

        if (::screen.isInitialized) {

            screen.invalidate()
        }

        return true
    }

    // SLEEPING BEAUTY: UNLOCK

    private fun unlockStandby() {

        if (standbyKeyguard.isKeyguardLocked) {

            standbyKeyguard.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {

                    override fun onDismissSucceeded() {

                        if (::screen.isInitialized) {

                            screen.standbyRequested = false
                            screen.invalidate()
                        }

                        Log.d("OTO", "Standby unlocked")
                    }

                    override fun onDismissCancelled() {

                        Log.d("OTO", "Unlock cancelled")
                    }

                    override fun onDismissError() {

                        Log.w("OTO", "Unlock request failed")
                    }
                }
            )

        } else if (::screen.isInitialized) {

            screen.standbyRequested = false
            screen.invalidate()
        }
    }

    // SHORT PRESS AND LONG PRESS SEEKING

    private fun handleTransportKey(
        event: KeyEvent,
        action: OtoAction
    ): Boolean {

        val key = event.keyCode

        val isPlayingPage =
            navigation.current.title == "Now Playing"

        if (event.action == KeyEvent.ACTION_DOWN) {

            if (event.repeatCount == 0 && isPlayingPage) {

                deferredTransportKeys.add(key)

                seekingTransportKeys.remove(key)

                return true
            }

            if (key in deferredTransportKeys) {

                if (
                    isPlayingPage &&
                    event.repeatCount > 0
                ) {

                    val repeat = event.repeatCount

                    if (repeat == 1 || repeat % 4 == 0) {

                        val delta = if (
                            action == OtoAction.NEXT
                        ) {

                            5000L

                        } else {

                            -5000L
                        }

                        seekingTransportKeys.add(key)

                        if (radioSelected) {

                            radio.seekBy(delta)

                        } else {

                            playbackService?.player
                                ?.seekBy(delta)
                        }

                        screen.invalidate()
                    }
                }

                return true
            }
        }

        if (
            event.action == KeyEvent.ACTION_UP &&
            deferredTransportKeys.remove(key)
        ) {

            val wasSeeking =
                seekingTransportKeys.remove(key)

            if (
                !wasSeeking &&
                !event.isCanceled &&
                isPlayingPage
            ) {

                handleAction(action)
            }

            return true
        }

        return false
    }

    // CONTEXTUAL SELECTION

    private fun selectItem() {

        val player =
            playbackService?.player ?: return

        val page = navigation.current

        if (
            page.type == OtoPageType.NORMAL &&
            page.title == "Settings" &&
            page.items.getOrNull(page.selected) == "Audio"
        ) {
            navigation.openSoundSettings(sounds)
            return
        }

        if (
            page.type == OtoPageType.NORMAL &&
            page.title == "Settings" &&
            page.items.getOrNull(page.selected) == "Display"
        ) {
            navigation.openDisplaySettings(displaySettings)
            return
        }

        if (
            page.type == OtoPageType.NORMAL &&
            page.title == "Settings" &&
            page.items.getOrNull(page.selected) == "Themes"
        ) {
            navigation.openThemeSettings()
            return
        }

        if (
            page.type == OtoPageType.NORMAL &&
            page.title == "Main Menu" &&
            page.items.getOrNull(page.selected) == "Last.fm"
        ) {
            navigation.openLastFmMenu(
                OtoLiveScrobbling.isEnabled(this),
                OtoLiveScrobbling.automaticEnabled(this)
            )
            return
        }

        if (page.lastFmMenu) {
            when (page.selected) {
                0 -> lastFmAccount.open()
                1 -> toggleScrobbling()
                2 -> openLastFmResults(6)
                3 -> openLastFmResults(3)
                4 -> confirmSync()
                5 -> navigation.openLastFmAdvanced()
            }
            return
        }

        if (page.lastFmAdvanced) {
            when (page.selected) {
                0 -> lastFmAccount.open(custom = true)
                1 -> openLastFmResults(7)
                2 -> confirmRetryHeld()
                3 -> if (BuildConfig.DEBUG) {
                    navigation.openLastFmDiagnostics(OtoDryRunHistory.isEnabled(this))
                }
            }
            return
        }

        if (page.lastFmDiagnostics) {
            if (!BuildConfig.DEBUG) return
            when (page.selected) {
                0 -> {
                    val enabled = !OtoDryRunHistory.isEnabled(this)
                    if (enabled) OtoLiveScrobbling.disable(this)
                    OtoDryRunHistory.setEnabled(this, enabled)
                    refreshListeningMode()
                }
                1 -> navigation.openDryRunHistory(OtoDryRunHistory.lines(this))
                2 -> openLastFmResults(0)
                3 -> openLastFmResults(1)
                4 -> openLastFmResults(2)
                5 -> openLastFmResults(5)
            }
            return
        }

        if (page.dryRunHistory || page.queueDiagnostics) return

        if (page.systemMenu) {
            when (page.selected) {
                0 -> openAndroidSettings(Settings.ACTION_HOME_SETTINGS)
                1 -> openAndroidSettings(Settings.ACTION_SETTINGS)
            }
            return
        }

        if (page.themeMenu) {
            OtoTheme.palettes.getOrNull(page.selected)?.let { palette ->
                OtoTheme.select(this, palette.id)
                navigation.refreshThemeSettings()
                applyOtoTheme()
            }
            return
        }

        if (page.displayMenu) {
            val modes = OtoDisplayMode.values()
            if (page.selected == modes.size) {
                displaySettings.standbyArtwork = !displaySettings.standbyArtwork
            } else {
                modes.getOrNull(page.selected)?.let { mode ->
                    displaySettings.mode = mode
                }
            }
            navigation.refreshDisplaySettings(displaySettings)
            return
        }

        when (page.soundMenu) {
            OtoNavigation.SoundMenu.SETTINGS -> {
                when (page.selected) {
                    0 -> {
                        sounds.enabled = !sounds.enabled
                        navigation.refreshSoundSettings(sounds)
                    }
                    1 -> {
                        sounds.startupEnabled = !sounds.startupEnabled
                        navigation.refreshSoundSettings(sounds)
                    }
                    2 -> navigation.openSoundPreview()
                }
                return
            }
            OtoNavigation.SoundMenu.PREVIEW -> {
                when (page.selected) {
                    0 -> sounds.preview(OtoAction.UP)
                    1 -> sounds.preview(OtoAction.SELECT)
                    2 -> sounds.preview(OtoAction.BACK)
                }
                return
            }
            null -> Unit
        }

        if (page.type == OtoPageType.RADIO_OPTIONS) {

            val actionId = page.radioOptionIds
                .getOrNull(page.selected)
                ?: return

            if (actionId == "oto_queue") {

                navigation.openRadioQueue(radio)

            } else {

                radio.sendRadioAction(actionId)

                screen.postDelayed({

                    if (!isDestroyed) {

                        navigation.refreshRadioOptions(radio)

                        screen.invalidate()
                    }

                }, 400L)

                screen.postDelayed({

                    if (!isDestroyed) {

                        navigation.refreshRadioOptions(radio)

                        screen.invalidate()
                    }

                }, 1000L)
            }

            return
        }

        if (page.type == OtoPageType.RADIO_QUEUE) {

            return
        }

        // Streaming library

        if (page.type == OtoPageType.RADIO_LIBRARY) {

            val item = page.radioItems
                .getOrNull(page.selected)
                ?: return

            if (item.browsable) {

                val loadingPage =
                    navigation.openRadioPage(item)

                screen.invalidate()

                radio.browse(item.id) { result ->

                    if (!isDestroyed) {

                        navigation.completeRadioBrowse(
                            loadingPage,
                            result
                        )

                        screen.invalidate()
                    }
                }

            } else if (item.playable) {

                playRadioItem(item)
            }

            return
        }

        // Local playback options

        if (page.title == "Now Playing") {

            if (radioSelected) {

                navigation.openRadioOptions(radio)

            } else {

                navigation.openPlaybackOptions(player)
            }

            return
        }

        if (page.type == OtoPageType.PLAYBACK_OPTIONS) {

            when (page.selected) {

                0 -> {

                    player.toggleShuffle()

                    navigation.refreshPlaybackOptions(
                        player
                    )
                }

                1 -> {

                    player.cycleRepeat()

                    navigation.refreshPlaybackOptions(
                        player
                    )
                }

                2 -> {

                    navigation.openQueue(player)
                }
            }

            return
        }

        if (page.type == OtoPageType.PLAY_QUEUE) {

            if (page.selected in player.playQueue.indices) {

                selectLocalSource()

                startPlaybackService()

                player.playQueueItem(
                    page.selected
                )

                navigation.open("Now Playing")
            }

            return
        }

        // Local library

        val selection = navigation.select()

        if (selection != null) {

            selectLocalSource()

            startPlaybackService()

            player.playQueue(
                selection.tracks,
                selection.index
            )

            navigation.open("Now Playing")
        }
    }

    private fun refreshListeningMode() {
        playbackService?.refreshListeningTracking()
        if (radioSelected) radio.refreshListeningTracking()
        navigation.refreshLastFmMenu(
            OtoDryRunHistory.isEnabled(this), OtoLiveScrobbling.isEnabled(this),
            OtoLiveScrobbling.automaticEnabled(this)
        )
        if (::screen.isInitialized) screen.invalidate()
    }

    private fun openLastFmResults(kind: Int) {
        if (kind in listOf(0, 1, 2, 5) && !BuildConfig.DEBUG) return
        val resultPage = navigation.openQueueDiagnostics(kind)
        val app = applicationContext
        Thread {
            val lines = runCatching {
                when (kind) {
                    1 -> OtoLastFmClient.diagnostics()
                    2 -> OtoLastFmClient.authDiagnostics() +
                        OtoLastFmAccountStore.diagnostics(app)
                    3 -> OtoLiveScrobbling.status(app)
                    5 -> OtoScrobbleSync.diagnostics(app)
                    6 -> OtoLastFmHistory.lines(app)
                    7 -> OtoLastFmHistory.heldLines(app)
                    else -> OtoScrobbleQueue.diagnostics(app)
                }
            }.getOrElse { listOf("Unavailable") }
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    navigation.completeQueueDiagnostics(resultPage, lines)
                    if (::screen.isInitialized) screen.invalidate()
                }
            }
        }.start()
    }

    private fun confirmSync() {
        if (!OtoLiveScrobbling.isEnabled(this)) {
            Toast.makeText(this, "Enable Scrobbling first", Toast.LENGTH_SHORT).show()
            return
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Sync with Last.fm?")
            .setMessage("Submit qualified pending listens to your connected account.")
            .setPositiveButton("Sync") { _, _ ->
                val syncPage = navigation.openQueueDiagnostics(4)
                if (::screen.isInitialized) screen.invalidate()
                OtoScrobbleSync.sync(applicationContext) { lines ->
                    runOnUiThread {
                        if (!isDestroyed && !isFinishing) {
                            navigation.completeQueueDiagnostics(syncPage, lines)
                            if (::screen.isInitialized) screen.invalidate()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmRetryHeld() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Retry held listens?")
            .setMessage("Check the Held Listens page and your Last.fm history first. A held request may already have reached Last.fm. Retrying could create duplicates. Only held entries for the connected account will be queued again.")
            .setPositiveButton("Retry") { _, _ ->
                val app = applicationContext
                Thread {
                    val result = runCatching {
                        val account = OtoLastFmAccountStore(app).load()
                        if (account == null) "Connect Last.fm first"
                        else {
                            val count = OtoScrobbleQueue(app).retryHeld(OtoLiveScrobbling.ownerId(account))
                            OtoScrobbleSync.kickIfPending(app)
                            "Requeued: $count"
                        }
                    }.getOrElse { "Could not retry held listens" }
                    runOnUiThread {
                        if (!isDestroyed && !isFinishing)
                            Toast.makeText(this, result, Toast.LENGTH_SHORT).show()
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toggleScrobbling() {
        if (OtoLiveScrobbling.automaticEnabled(this)) {
            OtoLiveScrobbling.disable(this)
            refreshListeningMode()
            return
        }
        if (OtoLiveScrobbling.isEnabled(this)) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Scrobbling paused")
                .setMessage("Automatic uploading stopped. Resume or turn scrobbling off.")
                .setPositiveButton("Resume") { _, _ -> enableScrobbling() }
                .setNeutralButton("Turn Off") { _, _ ->
                    OtoLiveScrobbling.disable(this)
                    refreshListeningMode()
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        enableScrobbling()
    }

    private fun enableScrobbling() {
        if (enablingLiveCapture) return
        enablingLiveCapture = true
        val app = applicationContext
        Thread {
            val owner = runCatching {
                OtoLastFmAccountStore(app).load()?.let { OtoLiveScrobbling.ownerId(it) }
            }.getOrNull()
            runOnUiThread {
                enablingLiveCapture = false
                if (isDestroyed || isFinishing || !navigation.current.lastFmMenu) return@runOnUiThread
                if (owner == null) {
                    Toast.makeText(this, "Connect Last.fm first", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("Enable Scrobbling?")
                    .setMessage("OTO will send qualified listens and Now Playing to your connected Last.fm account. Offline listens stay queued. Test tracking will turn off.")
                    .setPositiveButton("Enable") { _, _ ->
                        OtoLiveScrobbling.enable(this, owner)
                        OtoLiveScrobbling.enableAutomatic(this)
                        refreshListeningMode()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }.start()
    }

    private fun openAndroidSettings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: Exception) {
            // Some Android builds don't expose a dedicated Home settings page.
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Android settings unavailable", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ACTION DISPATCH

    private fun handleAction(action: OtoAction) {

        val player =
            playbackService?.player ?: return

        val isPlayingPage =
            navigation.current.title == "Now Playing"

        if (
            isPlayingPage ||
            action != OtoAction.PLAY_PAUSE
        ) {

            if (handleRadioTransport(action)) {

                return
            }
        }

        val pageBeforeAction = navigation.current
        val selectingPreview =
            pageBeforeAction.soundMenu == OtoNavigation.SoundMenu.PREVIEW &&
                (action == OtoAction.SELECT || action == OtoAction.PLAY_PAUSE)

        val feedbackAction = when (action) {
            OtoAction.UP, OtoAction.DOWN ->
                if (!isPlayingPage && pageBeforeAction.items.isNotEmpty()) action else null
            OtoAction.SELECT ->
                if (!selectingPreview &&
                    (isPlayingPage || pageBeforeAction.items.isNotEmpty())
                ) action else null
            OtoAction.PLAY_PAUSE ->
                if (!isPlayingPage && !selectingPreview &&
                    pageBeforeAction.items.isNotEmpty()
                ) OtoAction.SELECT else null
            OtoAction.BACK, OtoAction.HOME, OtoAction.NOW_PLAYING -> action
            else -> null
        }

        when (action) {

            OtoAction.UP -> {

                if (isPlayingPage) {

                    changeVolume(
                        AudioManager.ADJUST_RAISE
                    )

                } else {

                    navigation.move(-1)
                }
            }

            OtoAction.DOWN -> {

                if (isPlayingPage) {

                    changeVolume(
                        AudioManager.ADJUST_LOWER
                    )

                } else {

                    navigation.move(1)
                }
            }

            OtoAction.BACK -> {

                navigation.back()

                navigation.refreshPlaybackOptions(player)
                navigation.refreshLastFmMenu(
                    OtoDryRunHistory.isEnabled(this), OtoLiveScrobbling.isEnabled(this),
                    OtoLiveScrobbling.automaticEnabled(this)
                )
            }

            OtoAction.HOME ->
                navigation.home()

            OtoAction.SELECT ->
                selectItem()

            OtoAction.NOW_PLAYING ->
                navigation.open("Now Playing")

            OtoAction.PLAY_PAUSE -> {

                if (isPlayingPage) {

                    if (
                        player.currentTrack != null &&
                        !player.isPlaying
                    ) {

                        startPlaybackService()
                    }

                    player.toggle()

                } else {

                    selectItem()
                }
            }

            OtoAction.PREVIOUS -> {

                if (player.currentTrack != null) {

                    startPlaybackService()

                    player.previous()
                }
            }

            OtoAction.NEXT -> {

                if (player.currentTrack != null) {

                    startPlaybackService()

                    player.next()
                }
            }
        }

        feedbackAction?.let { sounds.play(it) }

        Log.d(
            "OTO",
            "ACTION=$action PAGE=${navigation.current.title}"
        )

        if (
            navigation.current.title == "Now Playing" &&
            !radioSelected
        ) {

            requestSpectrumAccess()
        }

        screen.invalidate()
    }

    private fun changeVolume(direction: Int) {

        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            0
        )
    }

    // CLEANUP

    override fun onDestroy() {

        if (::sounds.isInitialized) sounds.release()

        radio.close()

        playbackService?.onPlayerChanged = null

        if (serviceBound) {

            unbindService(serviceConnection)

            serviceBound = false
        }

        playbackService = null

        super.onDestroy()
    }
}