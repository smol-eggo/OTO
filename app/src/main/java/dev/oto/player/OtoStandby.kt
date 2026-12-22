package dev.oto.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class OtoStandby {

    private val theme = OtoTheme
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val clockFormat = SimpleDateFormat(
        "HH:mm",
        Locale.getDefault()
    )

    private val dateFormat = SimpleDateFormat(
        "EEEE, MMMM d",
        Locale.getDefault()
    )

    private fun text(
        canvas: Canvas,
        value: String,
        x: Float,
        y: Float,
        size: Float,
        color: Int,
        bold: Boolean = false,
        centered: Boolean = false,
        maxWidth: Float = 430f
    ) {

        paint.style = Paint.Style.FILL
        paint.color = color
        paint.textSize = size

        paint.typeface = Typeface.create(
            "sans-serif-condensed",
            if (bold) Typeface.BOLD else Typeface.NORMAL
        )

        paint.textAlign = if (centered) {

            Paint.Align.CENTER

        } else {

            Paint.Align.LEFT
        }

        val fitted = TextUtils.ellipsize(
            value,
            TextPaint(paint),
            maxWidth,
            TextUtils.TruncateAt.END
        ).toString()

        canvas.drawText(fitted, x, y, paint)
    }

    private fun rect(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        color: Int
    ) {

        paint.color = color
        paint.style = Paint.Style.FILL

        canvas.drawRect(
            left, top, right, bottom, paint
        )
    }

    fun draw(
        canvas: Canvas,
        player: OtoPlaybackView,
        locked: Boolean,
        cover: Bitmap? = null
    ) {

        val now = Date()

        // OVERSIZED CLOCK

        text(
            canvas,
            clockFormat.format(now),
            240f, 190f, 128f,
            theme.ink,
            bold = true,
            centered = true
        )

        text(
            canvas,
            dateFormat.format(now),
            240f, 234f, 24f,
            theme.muted,
            centered = true
        )

        // MASCOT OR OPTIONAL ALBUM ARTWORK

        if (cover == null) {
            drawSkull(canvas, 192f, 270f)
        } else {
            val side = minOf(cover.width, cover.height)
            val x = (cover.width - side) / 2
            val y = (cover.height - side) / 2
            paint.alpha = 255
            paint.isFilterBitmap = true
            canvas.drawBitmap(
                cover,
                Rect(x, y, x + side, y + side),
                RectF(180f, 259f, 300f, 379f),
                paint
            )
        }

        // PLAYBACK CARD

        paint.color = theme.ink
        paint.style = Paint.Style.FILL

        canvas.drawRoundRect(
            20f, 405f,
            460f, 565f,
            8f, 8f,
            paint
        )

        val track = player.currentTrack

        text(
            canvas,
            track?.title ?: "Nothing playing",
            40f, 445f, 27f,
            theme.cream,
            bold = true,
            maxWidth = 400f
        )

        text(
            canvas,
            track?.artist ?: theme.name.uppercase(Locale.ROOT),
            40f, 474f, 21f,
            theme.bubblegum,
            maxWidth = 400f
        )

        val duration = track?.duration ?: 0L

        val progress = if (duration > 0) {

            (player.position.toFloat() /
                    duration.toFloat())
                .coerceIn(0f, 1f)

        } else {

            0f
        }

        rect(
            canvas,
            40f, 495f,
            440f, 501f,
            theme.muted
        )

        rect(
            canvas,
            40f, 495f,
            40f + 400f * progress,
            501f,
            theme.bubblegum
        )

        text(
            canvas, "◀◀",
            100f, 542f, 26f,
            theme.bubblegum,
            true, true
        )

        val playbackLabel =
            if (player.isPlaying) "Ⅱ" else "▶"

        text(
            canvas, playbackLabel,
            240f, 542f, 30f,
            theme.bubblegum,
            true, true
        )

        text(
            canvas, "▶▶",
            380f, 542f, 26f,
            theme.bubblegum,
            true, true
        )

        // UNLOCK HINT

        val message = if (locked) {

            "PRESS SELECT TO UNLOCK"

        } else {

            "PRESS SELECT TO RETURN"
        }

        text(
            canvas, message,
            240f, 615f, 19f,
            theme.muted,
            true, true
        )
    }

    private fun drawSkull(
        canvas: Canvas,
        x: Float,
        y: Float
    ) {

        canvas.save()

        canvas.translate(x, y)

        rect(canvas, 0f, 16f,
            80f, 80f, theme.ink)

        rect(canvas, 16f, 0f,
            64f, 16f, theme.ink)

        rect(canvas, 16f, 80f,
            64f, 100f, theme.ink)

        rect(canvas, 4f, 20f,
            76f, 76f, theme.cream)

        rect(canvas, 20f, 4f,
            60f, 20f, theme.cream)

        rect(canvas, 20f, 76f,
            60f, 96f, theme.cream)

        rect(canvas, 13f, 35f,
            29f, 55f, theme.ink)

        rect(canvas, 51f, 35f,
            67f, 55f, theme.ink)

        rect(canvas, 36f, 62f,
            44f, 70f, theme.ink)

        rect(canvas, 52f, -4f,
            69f, 14f, theme.accent)

        rect(canvas, 78f, -4f,
            95f, 14f, theme.accent)

        rect(canvas, 69f, 2f,
            78f, 9f, theme.accent)

        canvas.restore()
    }
}
