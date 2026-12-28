/*
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

class SharedGallery private constructor(private val context: Context) {
    private val store = GalleryStore.get(context)
    private val archive by lazy { LockScreenArchive(context) }
    private val prefs = context.getSharedPreferences("shared_gallery", Context.MODE_PRIVATE)
    private val directory = File(context.cacheDir, "shared_gallery")
    private val previewDirectory = File(directory, "previews")
    private val index = File(directory, "index.json")
    private val stats = File(directory, "stats.json")
    private val refreshing = Mutex()
    private val adding = Mutex()
    private val counting = Mutex()
    private val previewSlots = Semaphore(MAX_PREVIEW_DOWNLOADS)
    private val previews = object : LruCache<String, Bitmap>(MAX_PREVIEW_MEMORY) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    suspend fun cached(): SharedCatalogue? = withContext(Dispatchers.IO) {
        runCatching { SharedCatalogue.parse(index.readText()) }.getOrNull()
    }

    suspend fun refresh(): SharedCatalogue = withContext(Dispatchers.IO) {
        val worker = coroutineContext
        refreshing.withLock {
            val known = runCatching { SharedCatalogue.parse(index.readText()) }.getOrNull()
            val tag = prefs.getString(KEY_TAG, null)?.takeIf { known != null }
            val body = ByteArrayOutputStream()
            val response = download(BASE_URL + INDEX, body, MAX_INDEX_BYTES, tag) { worker.ensureActive() }
            if (response.unchanged && known != null) return@withLock known
            val text = body.toString(Charsets.UTF_8)
            val catalogue = SharedCatalogue.parse(text)
            replace(index, text.toByteArray(Charsets.UTF_8))
            prefs.edit().putString(KEY_TAG, response.tag).apply()
            val current = catalogue.designs.mapTo(mutableSetOf()) { previewFile(it).name }
            previewDirectory.listFiles()?.forEach { if (it.extension == "webp" && it.name !in current) it.delete() }
            catalogue
        }
    }

    suspend fun cachedStats(): SharedStats? = withContext(Dispatchers.IO) {
        runCatching { SharedStats.parse(stats.readText(), includedStars()) }.getOrNull()
    }

    suspend fun refreshStats(): SharedStats = withContext(Dispatchers.IO) {
        val worker = coroutineContext
        counting.withLock {
            val body = ByteArrayOutputStream()
            download(STATS_URL, body, MAX_INDEX_BYTES) { worker.ensureActive() }
            val text = body.toString(Charsets.UTF_8)
            if (runCatching { stats.readText() }.getOrNull() != text) {
                val sent = flagged(KEY_STAR_SENT)
                SharedStats.parse(text, sent)
                replace(stats, text.toByteArray(Charsets.UTF_8))
                prefs.edit().putStringSet(KEY_STARS_INCLUDED, sent).apply()
            }
            SharedStats.parse(text, includedStars())
        }
    }

    fun starred(): Set<String> = flagged(KEY_STARRED)

    fun setStarred(id: String, starred: Boolean) {
        prefs.edit().putBoolean(KEY_STARRED + id, starred).apply()
    }

    /** Sends the stars and downloads that are not counted yet. [ids] are the designs that have counters. */
    suspend fun sendCounts(ids: Set<String>) = withContext(Dispatchers.IO) {
        val worker = coroutineContext
        counting.withLock {
            for (id in ids) {
                val starred = prefs.getBoolean(KEY_STARRED + id, false)
                if (starred != prefs.getBoolean(KEY_STAR_SENT + id, false) &&
                    hit(if (starred) "counter-stars" else "counter-unstars", id) { worker.ensureActive() }) {
                    prefs.edit().putBoolean(KEY_STAR_SENT + id, starred).apply()
                }
                if (prefs.getBoolean(KEY_DOWNLOAD_PENDING + id, false) &&
                    hit("counter-downloads", id) { worker.ensureActive() }) {
                    prefs.edit().putBoolean(KEY_DOWNLOAD_PENDING + id, false).apply()
                }
            }
        }
    }

    private fun hit(counter: String, id: String, checkActive: () -> Unit): Boolean = try {
        download("$COUNTER_URL$counter/$id", ByteArrayOutputStream(), MAX_COUNTER_BYTES, checkActive = checkActive)
        true
    } catch (e: IOException) {
        Log.w(TAG, "Could not count $counter of $id", e)
        false
    }

    private fun includedStars(): Set<String> = prefs.getStringSet(KEY_STARS_INCLUDED, null).orEmpty()

    private fun flagged(prefix: String): Set<String> = prefs.all.mapNotNullTo(mutableSetOf()) { (key, value) ->
        if (key.startsWith(prefix) && value == true) key.removePrefix(prefix) else null
    }

    fun releasePreviews() = previews.evictAll()

    fun loadedPreview(design: SharedDesign): Bitmap? = previews.get(design.previewSha256)

    suspend fun preview(design: SharedDesign): Bitmap? {
        loadedPreview(design)?.let { return it }
        return withContext(Dispatchers.IO) {
            val worker = coroutineContext
            try {
                previewSlots.withPermit {
                    val file = previewFile(design)
                    val bitmap = decode(file) ?: run {
                        val body = ByteArrayOutputStream()
                        download(BASE_URL + design.preview, body, MAX_PREVIEW_BYTES) { worker.ensureActive() }
                        val bytes = body.toByteArray()
                        if (sha256(bytes) != design.previewSha256) throw IOException("Preview does not match")
                        replace(file, bytes)
                        decode(file)
                    }
                    bitmap?.also { previews.put(design.previewSha256, it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not load the preview of ${design.id}", e)
                null
            }
        }
    }

    suspend fun add(design: SharedDesign, onProgress: (Float) -> Unit): LockScreen = withContext(Dispatchers.IO) {
        val worker = coroutineContext
        adding.withLock {
            check(directory.isDirectory || directory.mkdirs())
            directory.listFiles()?.filter { it.name.startsWith(DOWNLOAD) }?.forEach { it.delete() }
            val pending = File(directory, "$DOWNLOAD${UUID.randomUUID()}.zip")
            try {
                val hash = MessageDigest.getInstance("SHA-256")
                pending.outputStream().use { file ->
                    val output = object : OutputStream() {
                        private var total = 0L

                        override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)

                        override fun write(bytes: ByteArray, offset: Int, length: Int) {
                            file.write(bytes, offset, length)
                            hash.update(bytes, offset, length)
                            total += length
                            onProgress((total.toFloat() / design.size).coerceIn(0f, 1f))
                        }
                    }
                    download(BASE_URL + design.file, output, design.size) { worker.ensureActive() }
                }
                if (pending.length() != design.size || hex(hash.digest()) != design.sha256) {
                    throw IOException("Design does not match")
                }
                val imported = archive.import(Uri.fromFile(pending)) { worker.ensureActive() }
                val lockScreen = if (imported.name != null) imported else
                    imported.copy(name = LockScreen.cleanName(design.name)).also { store.save(it) }
                val edit = prefs.edit().putString(KEY_ADDED + design.id, lockScreen.id)
                if (!prefs.contains(KEY_ADDED + design.id)) edit.putBoolean(KEY_DOWNLOAD_PENDING + design.id, true)
                edit.apply()
                lockScreen
            } finally {
                pending.delete()
            }
        }
    }

    fun addedLockScreens(): Map<String, String> {
        val saved = store.lockScreens.mapTo(mutableSetOf()) { it.id }
        return prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith(KEY_ADDED) && value in saved) key.removePrefix(KEY_ADDED) to value as String else null
        }.toMap()
    }

    private class Response(val unchanged: Boolean, val tag: String?)

    private fun download(url: String, output: OutputStream, limit: Long, tag: String? = null,
        checkActive: () -> Unit): Response {
        checkActive()
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.useCaches = false
            if (tag != null) connection.setRequestProperty("If-None-Match", tag)
            val code = connection.responseCode
            if (tag != null && code == HttpURLConnection.HTTP_NOT_MODIFIED) return Response(true, tag)
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > limit) throw IOException("Download too large")
                    output.write(buffer, 0, count)
                }
            }
            return Response(false, connection.getHeaderField("ETag"))
        } finally {
            connection.disconnect()
        }
    }

    private fun previewFile(design: SharedDesign) = File(previewDirectory, "${design.previewSha256}.webp")

    private fun decode(file: File): Bitmap? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth !in 1..MAX_PREVIEW_SIDE || bounds.outHeight !in 1..MAX_PREVIEW_SIDE) return null
        return BitmapFactory.decodeFile(file.path)
    }

    private fun replace(file: File, bytes: ByteArray) {
        val parent = requireNotNull(file.parentFile)
        check(parent.isDirectory || parent.mkdirs())
        val partial = File(parent, "${file.name}.${UUID.randomUUID()}.part")
        try {
            partial.writeBytes(bytes)
            if (!partial.renameTo(file)) throw IOException("Could not store ${file.name}")
        } finally {
            partial.delete()
        }
    }

    private fun sha256(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    companion object {
        const val CONTRIBUTE_URL = "https://github.com/Lunaris-AOSP/Shared_Lock/blob/main/CONTRIBUTING.md"
        private const val BASE_URL = "https://raw.githubusercontent.com/Lunaris-AOSP/Shared_Lock/main/"
        private const val INDEX = "index.json"
        private const val STATS_URL = "https://raw.githubusercontent.com/Lunaris-AOSP/Shared_Lock/stats/stats.json"
        private const val COUNTER_URL = "https://github.com/Lunaris-AOSP/Shared_Lock/releases/download/"
        private const val TAG = "SharedGallery"
        private const val KEY_TAG = "index_tag"
        private const val KEY_ADDED = "added:"
        private const val KEY_STARRED = "starred:"
        private const val KEY_STAR_SENT = "star_sent:"
        private const val KEY_STARS_INCLUDED = "stars_included"
        private const val KEY_DOWNLOAD_PENDING = "download_pending:"
        private const val DOWNLOAD = "download_"
        private const val TIMEOUT_MS = 15_000
        private const val MAX_INDEX_BYTES = 4L * 1024 * 1024
        private const val MAX_COUNTER_BYTES = 64L
        private const val MAX_PREVIEW_BYTES = 1024L * 1024
        private const val MAX_PREVIEW_SIDE = 2048
        private const val MAX_PREVIEW_MEMORY = 32 * 1024 * 1024
        private const val MAX_PREVIEW_DOWNLOADS = 4

        @Volatile private var instance: SharedGallery? = null

        fun get(context: Context): SharedGallery =
            instance ?: synchronized(this) {
                instance ?: SharedGallery(context.applicationContext).also { instance = it }
            }
    }
}
