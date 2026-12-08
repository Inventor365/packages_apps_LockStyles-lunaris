package org.lunaris.lockstyles

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

object WebShuffle {

    private const val TAG = "WebShuffle"
    private const val QUEUE_SIZE = 3
    private const val TIMEOUT_MS = 15_000
    private const val MAX_SIDE = 4000
    private const val MAX_BYTES = 16L * 1024 * 1024
    private const val RETRY_DELAY_MS = 60_000L
    private const val PHOTO = ".jpg"
    private const val PARTIAL = ".part"

    private val worker = Executors.newSingleThreadExecutor()
    private val fetching = AtomicBoolean(false)
    @Volatile private var failedAt = -RETRY_DELAY_MS

    private fun directory(context: Context) =
        File(context.filesDir, "web_shuffle").apply { mkdirs() }

    fun current(context: Context): String? =
        GalleryStore.get(context).webPhoto?.takeIf { File(it).isFile }

    private fun queue(context: Context, current: String?): List<File> =
        directory(context).listFiles { file -> file.name.endsWith(PHOTO) }
            ?.filter { it.absolutePath != current }
            ?.sortedBy { it.lastModified() }
            .orEmpty()

    @Synchronized
    fun advance(context: Context): Boolean {
        val current = current(context)
        val next = queue(context, current).firstOrNull()
        if (next != null) {
            GalleryStore.get(context).webPhoto = next.absolutePath
            current?.let { File(it).delete() }
        }
        prefetch(context)
        return next != null
    }

    @Synchronized
    fun clear(context: Context) {
        directory(context).listFiles()?.forEach { it.delete() }
        if (GalleryStore.get(context).webPhoto != null) GalleryStore.get(context).webPhoto = null
    }

    fun prefetch(context: Context) {
        val app = context.applicationContext
        if (SystemClock.elapsedRealtime() - failedAt < RETRY_DELAY_MS) return
        if (!fetching.compareAndSet(false, true)) return
        worker.execute {
            try {
                directory(app).listFiles { file -> file.name.endsWith(PARTIAL) }
                    ?.forEach { it.delete() }
                while (queue(app, current(app)).size < QUEUE_SIZE) {
                    val photo = download(app)
                    if (photo == null) {
                        failedAt = SystemClock.elapsedRealtime()
                        break
                    }
                    synchronized(this) {
                        if (current(app) == null) {
                            GalleryStore.get(app).webPhoto = photo.absolutePath
                        }
                    }
                }
            } finally {
                fetching.set(false)
            }
        }
    }

    private fun download(context: Context): File? {
        val metrics = context.resources.displayMetrics
        val width = min(metrics.widthPixels, metrics.heightPixels).coerceIn(1, MAX_SIDE)
        val height = max(metrics.widthPixels, metrics.heightPixels).coerceIn(1, MAX_SIDE)
        val name = UUID.randomUUID().toString()
        val partial = File(directory(context), name + PARTIAL)
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL("https://picsum.photos/$width/$height").openConnection()
                as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = true
                useCaches = false
            }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_BYTES) throw IOException("Photo too large")
                        output.write(buffer, 0, read)
                    }
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(partial.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Not an image")
            File(directory(context), name + PHOTO).takeIf { partial.renameTo(it) }
        } catch (e: Exception) {
            Log.w(TAG, "Could not download a web wallpaper", e)
            null
        } finally {
            connection?.disconnect()
            if (partial.exists()) partial.delete()
        }
    }
}
