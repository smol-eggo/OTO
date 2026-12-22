package dev.oto.player

import android.view.KeyEvent

enum class OtoAction {
    UP,
    DOWN,
    BACK,
    HOME,
    SELECT,
    NOW_PLAYING,
    PREVIOUS,
    NEXT,
    PLAY_PAUSE
}

object OtoInput {

    fun map(keyCode: Int): OtoAction? {

        return when (keyCode) {

            KeyEvent.KEYCODE_DPAD_UP ->
                OtoAction.UP

            KeyEvent.KEYCODE_DPAD_DOWN ->
                OtoAction.DOWN

            KeyEvent.KEYCODE_DPAD_LEFT ->
                OtoAction.BACK

            KeyEvent.KEYCODE_DPAD_RIGHT ->
                OtoAction.HOME

            KeyEvent.KEYCODE_TAB ->
                OtoAction.NOW_PLAYING

            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_DPAD_CENTER ->
                OtoAction.SELECT

            KeyEvent.KEYCODE_MEDIA_PREVIOUS ->
                OtoAction.PREVIOUS

            KeyEvent.KEYCODE_MEDIA_NEXT ->
                OtoAction.NEXT

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                OtoAction.PLAY_PAUSE

            else -> null
        }
    }
}