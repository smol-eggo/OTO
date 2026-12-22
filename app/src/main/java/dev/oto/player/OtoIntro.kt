package dev.oto.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

class OtoIntro(
    context: Context,
    enabled: Boolean = true
) {

    companion object {

        private var shownThisProcess = false

        private const val DURATION = 1600L
    }

    private val theme = OtoTheme

    private val jingle = OtoJingle(context)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var startedAt = 0L

    private var active =
        enabled && !shownThisProcess

    init {

        shownThisProcess = true
    }

    val isRunning: Boolean
        get() {

            if (!active) return false

            if (startedAt == 0L) return true

            return SystemClock.elapsedRealtime() -
                    startedAt < DURATION
        }

    fun skip() {

        active = false

        jingle.stop()
    }

    fun draw(canvas: Canvas) {

        if (!isRunning) return

        if (startedAt == 0L) {

            startedAt = SystemClock.elapsedRealtime()

            jingle.play()
        }

        val elapsed =
            SystemClock.elapsedRealtime() - startedAt

        val progress = (
                elapsed.toFloat() / DURATION
                ).coerceIn(0f, 1f)

        canvas.drawColor(theme.background)

        val appearance = (
                progress / 0.30f
                ).coerceIn(0f, 1f)

        val bob = if (progress < 0.55f) {

            -sin(
                progress / 0.55f * PI
            ).toFloat() * 22f

        } else 0f

        val scale = 1.6f + appearance * 0.6f

        val blinking =
            progress in 0.48f..0.57f

        canvas.save()

        canvas.translate(
            240f,
            250f + bob
        )

        canvas.scale(scale, scale)

        canvas.translate(-40f, -50f)

        drawSkull(
            canvas,
            blinking,
            (appearance * 255).toInt()
        )

        canvas.restore()

        val logoAlpha = (
                (progress - 0.35f) / 0.25f
                ).coerceIn(0f, 1f)

        paint.color = theme.ink
        paint.alpha = (logoAlpha * 255).toInt()

        paint.typeface = Typeface.create(
            "sans-serif-condensed",
            Typeface.BOLD
        )

        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 100f

        canvas.drawText(
            "OTO",
            240f,
            445f,
            paint
        )

        val subtitleAlpha = (
                (progress - 0.55f) / 0.25f
                ).coerceIn(0f, 1f)

        paint.color = theme.muted
        paint.alpha = (subtitleAlpha * 255).toInt()
        paint.textSize = 23f

        canvas.drawText(
            theme.name.uppercase(Locale.ROOT),
            240f,
            493f,
            paint
        )

        paint.alpha = 255
    }

    private fun rect(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        color: Int,
        alpha: Int
    ) {

        paint.style = Paint.Style.FILL
        paint.color = color
        paint.alpha = alpha

        canvas.drawRect(
            left,
            top,
            right,
            bottom,
            paint
        )
    }

    private fun drawSkull(
        canvas: Canvas,
        blinking: Boolean,
        alpha: Int
    ) {

        rect(canvas, 0f, 16f, 80f, 80f, theme.ink, alpha)
        rect(canvas, 16f, 0f, 64f, 16f, theme.ink, alpha)
        rect(canvas, 16f, 80f, 64f, 100f, theme.ink, alpha)

        rect(canvas, 4f, 20f, 76f, 76f, theme.cream, alpha)
        rect(canvas, 20f, 4f, 60f, 20f, theme.cream, alpha)
        rect(canvas, 20f, 76f, 60f, 96f, theme.cream, alpha)

        if (blinking) {

            rect(canvas, 13f, 44f, 29f, 48f, theme.ink, alpha)
            rect(canvas, 51f, 44f, 67f, 48f, theme.ink, alpha)

        } else {

            rect(canvas, 13f, 35f, 29f, 55f, theme.ink, alpha)
            rect(canvas, 51f, 35f, 67f, 55f, theme.ink, alpha)
        }

        rect(canvas, 36f, 62f, 44f, 70f, theme.ink, alpha)

        rect(canvas, 52f, -4f, 69f, 14f, theme.accent, alpha)
        rect(canvas, 78f, -4f, 95f, 14f, theme.accent, alpha)
        rect(canvas, 69f, 2f, 78f, 9f, theme.accent, alpha)

        paint.alpha = 255
    }
}