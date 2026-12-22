package dev.oto.player

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Paint
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.PowerManager
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

class OtoScreen(
    context: Context,
    private val navigation: OtoNavigation,
    private val player: OtoPlaybackView
) : View(context) {

    private val theme = OtoTheme
    private val displaySettings = OtoDisplaySettings(context)
    private val standby = OtoStandby()

    private val intro = OtoIntro(
        context = context,
        enabled = !player.isPlaying
    )


    private val keyguard =
        context.getSystemService(Context.KEYGUARD_SERVICE)
                as android.app.KeyguardManager

    private var screenInteractive =
        context.getSystemService(PowerManager::class.java)?.isInteractive ?: true

    private val refreshTick = Runnable {
        if (canRender()) invalidate()
    }

    var standbyRequested = false
        set(value) {
            field = value
            if (canRender()) invalidate()
        }

    private fun canRender(): Boolean =
        screenInteractive && isAttachedToWindow && isShown &&
            windowVisibility == VISIBLE

    private fun stopRefresh() {
        removeCallbacks(refreshTick)
    }

    private fun scheduleRefresh(delayMs: Long) {
        stopRefresh()
        if (canRender()) postDelayed(refreshTick, delayMs)
    }

    fun onScreenPowerChanged(interactive: Boolean) {
        screenInteractive = interactive
        if (!interactive) {
            standbyRequested = true
            stopRefresh()
            stopSpectrum()
            artwork.clearRequest()
        } else {
            invalidate()
        }
    }

    fun onPlaybackChanged() {
        if (canRender()) invalidate()
    }

    val isStandby: Boolean
        get() = standbyRequested || keyguard.isKeyguardLocked
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val artwork = OtoArtwork(context) { invalidate() }
    private var titleLayoutKey: Pair<String, Int>? = null
    private var titleLayout: StaticLayout? = null

    private val spectrum = OtoSpectrum()
    private var spectrumRequested = false

    private val clockFormat = SimpleDateFormat(
        "HH:mm",
        Locale.getDefault()
    )

    private val batteryManager =
        context.getSystemService(
            Context.BATTERY_SERVICE
        ) as BatteryManager

    // TEXT AND SHAPES

    private fun text(
        canvas: Canvas,
        value: String,
        x: Float,
        y: Float,
        size: Float,
        color: Int,
        bold: Boolean = false,
        align: Paint.Align = Paint.Align.LEFT,
        maxWidth: Float = 430f
    ) {

        paint.style = Paint.Style.FILL
        paint.color = color
        paint.textSize = size
        paint.textAlign = align

        paint.typeface = Typeface.create(
            "sans-serif-condensed",
            if (bold) Typeface.BOLD else Typeface.NORMAL
        )

        val fitted = TextUtils.ellipsize(
            value,
            TextPaint(paint),
            maxWidth,
            TextUtils.TruncateAt.END
        ).toString()

        canvas.drawText(fitted, x, y, paint)
    }

    private fun rectangle(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        color: Int
    ) {

        paint.style = Paint.Style.FILL
        paint.color = color

        canvas.drawRect(
            left, top, right, bottom, paint
        )
    }

    // SPECTRUM LIFECYCLE

    private fun syncSpectrum() {

        val allowed = context.checkSelfPermission(
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val shouldRun =
            navigation.current.title == "Now Playing" &&
                    displaySettings.mode == OtoDisplayMode.SPECTRUM &&
                    screenInteractive &&
                    player.isPlaying &&
                    player.audioSessionId > 0 &&
                    windowVisibility == VISIBLE &&
                    isShown &&
                    hasWindowFocus() &&
                    allowed

        if (shouldRun) {

            spectrumRequested = true

            spectrum.attach(player.audioSessionId)

        } else {

            stopSpectrum()
        }
    }

    private fun stopSpectrum() {

        if (spectrumRequested) {

            spectrum.detach()
            spectrumRequested = false
        }
    }

    override fun onWindowFocusChanged(
        hasWindowFocus: Boolean
    ) {

        super.onWindowFocusChanged(hasWindowFocus)

        if (!hasWindowFocus) {

            stopSpectrum()

        } else {

            screenInteractive = context.getSystemService(PowerManager::class.java)
                ?.isInteractive ?: screenInteractive
            invalidate()
        }
    }

    override fun onWindowVisibilityChanged(
        visibility: Int
    ) {

        super.onWindowVisibilityChanged(visibility)

        if (visibility != VISIBLE) {

            stopSpectrum()
            stopRefresh()
            artwork.clearRequest()
        } else if (screenInteractive) {

            invalidate()
        }
    }

    override fun onDetachedFromWindow() {

        stopSpectrum()
        stopRefresh()
        artwork.close()

        super.onDetachedFromWindow()

        intro.skip()
    }

    // MAIN RENDERER

    override fun onDraw(canvas: Canvas) {

        super.onDraw(canvas)

        if (!screenInteractive) {
            stopRefresh()
            stopSpectrum()
            return
        }

        val standbyMode = isStandby

        if (standbyMode) {
            intro.skip()
        }

        val introRunning = intro.isRunning

        if (standbyMode || introRunning) {
            stopSpectrum()
        } else {
            syncSpectrum()
        }

        val showStandbyArtwork = standbyMode &&
            displaySettings.standbyArtwork &&
            player.currentTrack != null

        if (introRunning || (!showStandbyArtwork &&
                (standbyMode || navigation.current.title != "Now Playing"))
        ) {
            artwork.clearRequest()
        }

        canvas.drawColor(theme.background)

        val scale = minOf(
            width / 480f,
            height / 640f
        )

        if (scale <= 0f) return

        canvas.save()

        canvas.translate(
            (width - 480f * scale) / 2f,
            (height - 640f * scale) / 2f
        )

        canvas.scale(scale, scale)

        when {

            standbyMode -> {

                drawStatusBar(canvas)

                standby.draw(
                    canvas,
                    player,
                    keyguard.isKeyguardLocked,
                    cover = if (showStandbyArtwork) currentArtwork() else null
                )
            }

            introRunning -> {

                intro.draw(canvas)
            }

            else -> {

                drawStatusBar(canvas)
                drawPage(canvas)
                drawFooter(canvas)
            }
        }

        canvas.restore()

        scheduleRefresh(nextRefreshDelay(standbyMode, introRunning))
    }

    private fun nextRefreshDelay(standbyMode: Boolean, introRunning: Boolean): Long {
        if (introRunning) return 33L
        if (spectrum.isActive) return 67L

        val showsProgress = standbyMode || navigation.current.title == "Now Playing"

        // External radio state is still polled when visible, since its callbacks
        // are not wired into the view. Local player changes invalidate directly.
        if (player.isRadio) {
            return if (showsProgress && player.isPlaying) 1000L else 2000L
        }

        if (showsProgress && player.isPlaying) return 1000L

        // Idle/local menus: update at the next clock minute or within 15 seconds
        // for the battery indicator.
        return minOf(15000L, 60000L - System.currentTimeMillis() % 60000L)
    }

    // STATUS BAR

    private fun drawStatusBar(canvas: Canvas) {

        text(canvas, "OTO",
            20f, 35f, 25f, theme.ink, true)

        text(canvas, "♡",
            70f, 35f, 21f, theme.accent, true)

        text(
            canvas, clockFormat.format(Date()),
            397f, 34f, 21f, theme.ink,
            align = Paint.Align.RIGHT
        )

        val battery = batteryManager.getIntProperty(
            BatteryManager.BATTERY_PROPERTY_CAPACITY
        )

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = theme.ink

        canvas.drawRoundRect(
            413f, 15f, 452f, 35f,
            3f, 3f, paint
        )

        rectangle(canvas,
            454f, 21f, 459f, 29f, theme.ink)

        if (battery in 0..100) {

            val fill = 31f * battery / 100f

            rectangle(canvas,
                417f, 19f,
                417f + fill, 31f,
                theme.accent)
        }

        rectangle(canvas,
            20f, 49f, 460f, 52f, theme.ink)
    }

    // MENU RENDERING

    private fun drawPage(canvas: Canvas) {

        val page = navigation.current

        text(canvas, page.title,
            24f, 105f, 37f, theme.ink, true)

        if (page.title == "Now Playing") {

            drawNowPlaying(canvas)
            return
        }

        if (page.items.isEmpty()) {

            drawEmptyPage(canvas, page.title)
            return
        }

        val start =
            (page.selected - 5).coerceAtLeast(0)

        page.items.drop(start).take(6)
            .forEachIndexed { index, item ->

                val top = 130f + index * 64f

                val selected =
                    start + index == page.selected

                if (selected) {

                    paint.color = theme.accent
                    paint.style = Paint.Style.FILL

                    canvas.drawRoundRect(
                        20f, top,
                        460f, top + 58f,
                        5f, 5f, paint
                    )
                }

                val color = if (selected) {
                    theme.selectedText
                } else {
                    theme.ink
                }

                text(
                    canvas, item,
                    34f, top + 39f,
                    28f, color, selected,
                    maxWidth = if (page.themeMenu) 340f else 375f
                )

                if (page.themeMenu) {
                    OtoTheme.palettes.getOrNull(start + index)?.let { palette ->
                        rectangle(canvas, 389f, top + 18f, 428f, top + 41f, color)
                        rectangle(canvas, 390f, top + 19f, 408f, top + 40f, palette.background)
                        rectangle(canvas, 409f, top + 19f, 427f, top + 40f, palette.accent)
                    }
                }

                if (!page.queueDiagnostics && !page.dryRunHistory) {
                    text(
                        canvas, "›",
                        440f, top + 40f,
                        32f, color, true,
                        Paint.Align.RIGHT
                    )
                }
            }
    }

    // EMPTY PAGES

    private fun drawEmptyPage(
        canvas: Canvas,
        title: String
    ) {

        if (title == "About OTO") {
            drawAbout(canvas)
            return
        }

        val message = navigation.current.message ?: when (title) {

            "Artists", "Albums", "Songs" ->
                "No music found"

            else -> "Coming soon"
        }

        text(
            canvas, message,
            240f, 300f, 27f, theme.muted,
            align = Paint.Align.CENTER
        )
    }

    // ABOUT OTO

    private fun drawAbout(canvas: Canvas) {

        canvas.save()
        canvas.translate(184f, 142f)
        canvas.scale(1.4f, 1.4f)
        drawSkull(canvas, 0f, 0f)
        canvas.restore()

        text(canvas, "OTO",
            240f, 348f, 72f, theme.ink,
            true, Paint.Align.CENTER)

        text(canvas, theme.name.uppercase(Locale.ROOT),
            240f, 384f, 23f, theme.muted,
            true, Paint.Align.CENTER)

        text(canvas, "v${OtoRelease.version} · ${OtoRelease.codename}",
            240f, 422f, 22f, theme.ink,
            align = Paint.Align.CENTER)

        rectangle(canvas,
            24f, 450f, 456f, 452f, theme.bubblegum)

        text(canvas, "Created by ${OtoRelease.creator}",
            240f, 490f, 26f, theme.ink,
            true, Paint.Align.CENTER)

        text(canvas, OtoRelease.creditDate,
            240f, 521f, 20f, theme.muted,
            align = Paint.Align.CENTER)

        text(canvas, "Made with love, caffeine & punk rock.",
            240f, 567f, 21f, theme.ink,
            align = Paint.Align.CENTER)

        text(canvas, "♡",
            240f, 609f, 35f, theme.accent,
            true, Paint.Align.CENTER)
    }

    // SUGAR SPECTRUM

    private fun drawSpectrum(canvas: Canvas) {

        if (player.isPlaying && !spectrum.isActive) {

            text(
                canvas, "Spectrum unavailable",
                240f, 367f, 19f, theme.muted,
                align = Paint.Align.CENTER
            )

            return
        }

        val levels = spectrum.levels

        val bandWidth = 432f / OtoSpectrum.BAND_COUNT

        for (band in 0 until OtoSpectrum.BAND_COUNT) {

            val activeSegments = ceil(
                levels[band] * OtoSpectrum.SEGMENT_COUNT
            ).toInt().coerceIn(
                0, OtoSpectrum.SEGMENT_COUNT
            )

            val x = 24f + band * bandWidth

            for (
            segment in 0 until OtoSpectrum.SEGMENT_COUNT
            ) {

                val bottom = 410f - segment * 12f
                val top = bottom - 9f

                val active = segment < activeSegments

                val color = when {

                    !active -> theme.bubblegum

                    segment >= 6 -> theme.ink

                    else -> theme.accent
                }

                paint.style = Paint.Style.FILL
                paint.color = color
                paint.alpha = if (active) 255 else 65

                canvas.drawRoundRect(
                    x + 1f,
                    top,
                    x + bandWidth - 3f,
                    bottom,
                    1f, 1f,
                    paint
                )

                paint.alpha = 255
            }
        }
    }

    // NOW PLAYING

    private fun formatTime(ms: Long): String {

        val seconds = ms.coerceAtLeast(0L) / 1000

        return String.format(
            Locale.getDefault(),
            "%d:%02d",
            seconds / 60,
            seconds % 60
        )
    }

    private fun drawNowPlaying(canvas: Canvas) {

        val track = player.currentTrack

        if (track == null) {

            artwork.clearRequest()

            text(canvas, "Nothing playing",
                240f, 300f, 27f, theme.muted,
                align = Paint.Align.CENTER)

            return
        }

        text(canvas, player.sourceLabel,
            24f, 155f, 18f, theme.muted, true)

        val indicators = mutableListOf<String>()

        if (player.queueSize > 0) {

            indicators.add(
                "${player.queuePosition + 1}/${player.queueSize}"
            )
        }

        if (player.shuffleEnabled) {
            indicators.add("SHF")
        }

        when (player.repeatMode) {

            OtoRepeatMode.ALL ->
                indicators.add("RPT")

            OtoRepeatMode.ONE ->
                indicators.add("RPT 1")

            OtoRepeatMode.OFF -> Unit
        }

        text(
            canvas,
            indicators.joinToString(" · "),
            456f, 155f, 16f,
            theme.muted, true,
            Paint.Align.RIGHT,
            maxWidth = 275f
        )

        when (displaySettings.mode) {
            OtoDisplayMode.CLASSIC -> {
                drawTrackArtwork(canvas, track)
                drawPlaybackControls(canvas, track, 365f, 405f, 480f, 555f)
            }
            OtoDisplayMode.SPECTRUM -> {
                drawTrackArtwork(canvas, track)
                if (player.isRadio) {
                    text(canvas, "RIOT RADIO ♡",
                        240f, 367f, 23f, theme.muted,
                        true, Paint.Align.CENTER)
                } else {
                    drawSpectrum(canvas)
                }
                drawPlaybackControls(canvas, track, 443f, 483f, 550f, 602f)
            }
            OtoDisplayMode.ARTWORK -> {
                drawLargeArtwork(canvas, track)
                drawPlaybackControls(canvas, track, 501f, 537f, 574f, 615f)
            }
        }
    }

    private fun drawPlaybackControls(
        canvas: Canvas,
        track: OtoPlayingTrack,
        progressY: Float,
        timeY: Float,
        controlsY: Float,
        statusY: Float
    ) {

        val position = player.position

        val progress = if (track.duration > 0) {

            (position.toFloat() /
                    track.duration.toFloat())
                .coerceIn(0f, 1f)

        } else 0f

        rectangle(canvas,
            24f, progressY, 456f, progressY + 12f,
            theme.bubblegum)

        rectangle(canvas,
            24f, progressY,
            24f + 432f * progress,
            progressY + 12f, theme.accent)

        text(canvas, formatTime(position),
            24f, timeY, 21f, theme.ink)

        text(canvas, formatTime(track.duration),
            456f, timeY, 21f, theme.ink,
            align = Paint.Align.RIGHT)

        val playbackLabel =
            if (player.isPlaying) "Ⅱ" else "▶"

        text(canvas, "◀◀",
            92f, controlsY, 30f, theme.ink,
            true, Paint.Align.CENTER)

        text(canvas, playbackLabel,
            240f, controlsY, 38f, theme.accent,
            true, Paint.Align.CENTER)

        text(canvas, "▶▶",
            388f, controlsY, 30f, theme.ink,
            true, Paint.Align.CENTER)

        text(canvas, player.status,
            240f, statusY, 22f, theme.muted,
            align = Paint.Align.CENTER)
    }

    // PRETTY IN PUNK: ARTWORK

    private fun drawTrackArtwork(canvas: Canvas, track: OtoPlayingTrack) {

        drawCoverOrSkull(canvas, 24f, 172f, 128f)

        val key = track.title to theme.ink
        if (titleLayoutKey != key) {
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.ink
                textSize = 30f
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            }
            titleLayout = StaticLayout.Builder.obtain(
                track.title, 0, track.title.length, titlePaint, 290
            )
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
            titleLayoutKey = key
        }

        canvas.save()
        canvas.translate(166f, 176f)
        titleLayout?.draw(canvas)
        canvas.restore()

        text(canvas, track.artist,
            166f, 260f, 25f, theme.ink,
            maxWidth = 290f)

        text(canvas, track.album,
            166f, 290f, 21f, theme.muted,
            maxWidth = 290f)
    }

    private fun drawLargeArtwork(canvas: Canvas, track: OtoPlayingTrack) {

        drawCoverOrSkull(canvas, 124f, 166f, 232f)

        text(canvas, track.title,
            240f, 430f, 30f, theme.ink, true,
            Paint.Align.CENTER, maxWidth = 432f)

        text(canvas, track.artist,
            240f, 459f, 23f, theme.ink,
            align = Paint.Align.CENTER, maxWidth = 432f)

        text(canvas, track.album,
            240f, 484f, 19f, theme.muted,
            align = Paint.Align.CENTER, maxWidth = 432f)
    }

    private fun currentArtwork(): Bitmap? = if (player.isRadio) {
        artwork.getRadio(player.radioArtwork)
    } else {
        artwork.get(player.localArtworkUri)
    }

    private fun drawCoverOrSkull(
        canvas: Canvas,
        left: Float,
        top: Float,
        size: Float
    ) {
        val bitmap = currentArtwork()

        if (bitmap == null) {
            rectangle(canvas, left, top, left + size, top + size, theme.bubblegum)
            val scale = size / 150f

            canvas.save()
            canvas.translate(
                left + (size - 80f * scale) / 2f,
                top + (size - 100f * scale) / 2f
            )
            canvas.scale(scale, scale)
            drawSkull(canvas, 0f, 0f)
            canvas.restore()
        } else {
            drawCroppedCover(canvas, bitmap, left, top, left + size, top + size)
        }
    }

    private fun drawCroppedCover(
        canvas: Canvas,
        bitmap: Bitmap,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ) {
        val side = minOf(bitmap.width, bitmap.height)
        val x = (bitmap.width - side) / 2
        val y = (bitmap.height - side) / 2
        val source = Rect(x, y, x + side, y + side)
        val destination = RectF(left, top, right, bottom)

        paint.style = Paint.Style.FILL
        paint.alpha = 255
        paint.isFilterBitmap = true
        canvas.drawBitmap(bitmap, source, destination, paint)
    }

    // OUR LITTLE SCENEQUEEN

    private fun drawSkull(
        canvas: Canvas,
        x: Float,
        y: Float
    ) {

        canvas.save()
        canvas.translate(x, y)

        rectangle(canvas, 0f, 16f,
            80f, 80f, theme.ink)

        rectangle(canvas, 16f, 0f,
            64f, 16f, theme.ink)

        rectangle(canvas, 16f, 80f,
            64f, 100f, theme.ink)

        rectangle(canvas, 4f, 20f,
            76f, 76f, theme.cream)

        rectangle(canvas, 20f, 4f,
            60f, 20f, theme.cream)

        rectangle(canvas, 20f, 76f,
            60f, 96f, theme.cream)

        rectangle(canvas, 13f, 35f,
            29f, 55f, theme.ink)

        rectangle(canvas, 51f, 35f,
            67f, 55f, theme.ink)

        rectangle(canvas, 36f, 62f,
            44f, 70f, theme.ink)

        rectangle(canvas, 52f, -4f,
            69f, 14f, theme.accent)

        rectangle(canvas, 78f, -4f,
            95f, 14f, theme.accent)

        rectangle(canvas, 69f, 2f,
            78f, 9f, theme.accent)

        canvas.restore()
    }

    // MINI PLAYER

    private fun drawFooter(canvas: Canvas) {

        if (navigation.current.title == "Now Playing" ||
            navigation.current.title == "About OTO"
        ) {
            return
        }

        val track = player.currentTrack

        paint.color = theme.ink
        paint.style = Paint.Style.FILL

        canvas.drawRoundRect(
            20f, 535f, 460f, 620f,
            6f, 6f, paint
        )

        text(canvas, "♫",
            38f, 583f, 32f,
            theme.bubblegum, true)

        text(
            canvas,
            track?.title ?: "Nothing playing",
            85f, 569f, 21f,
            theme.cream, true,
            maxWidth = 355f
        )

        text(
            canvas,
            track?.artist ?: theme.name.uppercase(Locale.ROOT),
            85f, 595f, 17f,
            theme.bubblegum,
            maxWidth = 355f
        )
    }
}
