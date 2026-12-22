package dev.oto.player

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

data class OtoTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val trackNumber: Int,
    val uri: Uri
)

object OtoLibrary {

    fun scan(context: Context): List<OtoTrack> {

        val tracks = mutableListOf<OtoTrack>()
        val media = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val columns = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK
        )

        context.contentResolver.query(
            media,
            columns,
            "${MediaStore.Audio.Media.IS_MUSIC} != 0",
            null,
            "${MediaStore.Audio.Media.TITLE} ASC"
        )?.use { cursor ->

            while (cursor.moveToNext()) {

                val id = cursor.getLong(0)

                tracks.add(
                    OtoTrack(
                        id = id,
                        title = cursor.getString(1)
                            ?: "Unknown track",
                        artist = cursor.getString(2)
                            ?: "Unknown artist",
                        album = cursor.getString(3)
                            ?: "Unknown album",
                        duration = cursor.getLong(4),
                        trackNumber = cursor.getInt(5),
                        uri = ContentUris.withAppendedId(
                            media, id
                        )
                    )
                )
            }
        }

        return tracks
    }
}