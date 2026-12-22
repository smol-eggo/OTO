package dev.oto.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class OtoWakeController(
    private val context: Context,
    private val getScreen: () -> OtoScreen?
) : DefaultLifecycleObserver {

    private var registered = false

    private val receiver = object : BroadcastReceiver() {

        override fun onReceive(
            context: Context?,
            intent: Intent?
        ) {

            when (intent?.action) {

                Intent.ACTION_SCREEN_OFF -> {

                    getScreen()?.onScreenPowerChanged(false)
                }

                Intent.ACTION_SCREEN_ON -> {

                    getScreen()?.onScreenPowerChanged(true)
                }

                Intent.ACTION_USER_PRESENT -> {

                    getScreen()?.invalidate()
                }
            }
        }
    }

    override fun onCreate(owner: LifecycleOwner) {

        val filter = IntentFilter().apply {

            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }

        if (Build.VERSION.SDK_INT >= 33) {

            context.registerReceiver(
                receiver,
                filter,
                Context.RECEIVER_NOT_EXPORTED
            )

        } else {

            context.registerReceiver(
                receiver,
                filter
            )
        }

        registered = true
    }

    override fun onDestroy(owner: LifecycleOwner) {

        if (registered) {

            context.unregisterReceiver(receiver)

            registered = false
        }
    }
}