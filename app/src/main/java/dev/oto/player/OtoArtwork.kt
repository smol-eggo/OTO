package dev.oto.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * UI-thread-owned, bounded cache. File reads and bitmap decoding run on a worker.
 */
class OtoArtwork(context: Context, private val onChanged: () -> Unit) {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var executor: ExecutorService? = null
    private var pending: Future<*>? = null
    private var generation = 0L
    private var currentKey: String? = null
    private var currentBitmap: Bitmap? = null

    private data class Entry(val bitmap: Bitmap?)

    // Keep at most 24 results, including tracks with no embedded artwork.
    private val cache = LruCache<String, Entry>(24)

    fun get(uri: Uri?): Bitmap? {
        if (uri == null) {
            clearRequest()
            return null
        }
        return request("local:$uri") { loadEmbedded(uri) }
    }

    fun getRadio(art: OtoRadioArtwork?): Bitmap? {
        if (art == null) {
            clearRequest()
            return null
        }
        return request("radio:${art.key}") { loadRadio(art) }
    }

    private fun request(key: String, load: () -> Bitmap?): Bitmap? {
        if (key == currentKey) return currentBitmap

        clearRequest()
        currentKey = key

        cache.get(key)?.let {
            currentBitmap = it.bitmap
            return currentBitmap
        }

        val token = generation
        val worker = executor?.takeUnless { it.isShutdown }
            ?: Executors.newSingleThreadExecutor().also { executor = it }

        pending = worker.submit {
            val result = try {
                load()
            } catch (e: Exception) {
                Log.d("OTO_ART", "Artwork unavailable: ${e.javaClass.simpleName}")
                null
            }
            main.post {
                if (token == generation && currentKey == key) {
                    cache.put(key, Entry(result))
                    currentBitmap = result
                    pending = null
                    onChanged()
                }
            }
        }
        return null
    }

    private fun loadEmbedded(uri: Uri): Bitmap? {
        return try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(appContext, uri)
                val bytes = retriever.embeddedPicture ?: return null

                decodeCover(bytes)
            } finally {
                retriever.release()
            }
        } catch (e: Exception) {
            Log.d("OTO_ART", "Embedded cover unavailable", e)
            null
        }
    }

    private fun decodeCover(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        while (largest / sample > 320) sample *= 2

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun loadRadio(art: OtoRadioArtwork): Bitmap? {
        art.bitmap?.let { bitmap ->
            try {
                val largest = maxOf(bitmap.width, bitmap.height)
                val result = if (largest > 320) {
                    val ratio = 320f / largest
                    Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width * ratio).toInt().coerceAtLeast(1),
                        (bitmap.height * ratio).toInt().coerceAtLeast(1),
                        true
                    )
                } else bitmap
                Log.d("OTO_ART", "Radio cover: media session bitmap")
                return result
            } catch (e: Exception) {
                Log.d("OTO_ART", "Radio bitmap unavailable")
            }
        }

        for (uri in art.uris) {
            try {
                val bytes = when (uri.scheme?.lowercase()) {
                    "content" -> appContext.contentResolver
                        .openInputStream(uri)?.use { readBounded(it) }
                    "https" -> readHttps(uri)
                    else -> null
                } ?: continue

                val bitmap = decodeCover(bytes) ?: continue
                Log.d("OTO_ART", "Radio cover: ${uri.scheme} URI")
                return bitmap
            } catch (e: Exception) {
                // Intentionally do not log the URI or its query parameters.
                Log.d("OTO_ART", "Radio URI unavailable: ${e.javaClass.simpleName}")
            }
        }

        Log.d("OTO_ART", "Radio artwork not exposed or unreadable")
        return null
    }

    private fun readBounded(input: InputStream): ByteArray? {
        val limit = 4 * 1024 * 1024
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            if (Thread.currentThread().isInterrupted) return null
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > limit) return null
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun readHttps(uri: Uri): ByteArray? {
        var url = URL(uri.toString())
        repeat(3) {
            if (url.protocol != "https" || url.userInfo != null) return null
            val connection = url.openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 3000
                connection.readTimeout = 3000
                connection.instanceFollowRedirects = false
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location") ?: return null
                    url = URL(url, location)
                } else {
                    if (code != 200) return null
                    if (connection.contentLength > 4 * 1024 * 1024) return null
                    return connection.inputStream.use { readBounded(it) }
                }
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    fun clearRequest() {
        if (currentKey == null && pending == null) return
        generation++
        pending?.cancel(false)
        pending = null
        currentKey = null
        currentBitmap = null
    }

    fun close() {
        clearRequest()
        executor?.shutdownNow()
        executor = null
        cache.evictAll()
    }
}
