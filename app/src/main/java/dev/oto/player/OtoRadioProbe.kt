package dev.oto.player

import android.content.Context
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class OtoRadioProbe(
    context: Context
) : DefaultLifecycleObserver {

    private val radio = OtoRadio(context)

    override fun onStart(owner: LifecycleOwner) {

        Log.d(
            "OTO_RADIO",
            "Testing Riot Radio engine"
        )

        radio.browse(OtoRadio.PLAYLISTS) { result ->

            result.onSuccess { items ->

                Log.d(
                    "OTO_RADIO",
                    "PLAYLISTS=${items.size}"
                )

                items.take(30).forEach { item ->

                    Log.d(
                        "OTO_RADIO",
                        "PLAYLIST=${item.title} " +
                                "BROWSABLE=${item.browsable} " +
                                "PLAYABLE=${item.playable}"
                    )
                }

                testArtists()
            }

            result.onFailure { error ->

                Log.e(
                    "OTO_RADIO",
                    "Playlist test failed",
                    error
                )
            }
        }
    }

    private fun testArtists() {

        radio.browse(OtoRadio.ARTISTS) { result ->

            result.onSuccess { items ->

                Log.d(
                    "OTO_RADIO",
                    "ARTISTS=${items.size}"
                )

                items.take(30).forEach { item ->

                    Log.d(
                        "OTO_RADIO",
                        "ARTIST=${item.title} " +
                                "BROWSABLE=${item.browsable} " +
                                "PLAYABLE=${item.playable}"
                    )
                }
            }

            result.onFailure { error ->

                Log.e(
                    "OTO_RADIO",
                    "Artist test failed",
                    error
                )
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {

        radio.close()
    }
}