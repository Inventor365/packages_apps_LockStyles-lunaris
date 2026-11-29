package org.lunaris.lockstyles

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import org.json.JSONArray
import org.json.JSONObject
import org.lunaris.lockstyles.settings.ExtraInfoSettings
import org.lunaris.lockstyles.settings.Keys
import org.lunaris.lockstyles.settings.PresetSettings

/** Saved lock screens, added wallpaper packs and what the live wallpaper should draw. */
class GalleryStore private constructor(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("wallpaper_gallery", Context.MODE_PRIVATE)
    private val listeners = mutableListOf<() -> Unit>()
    private val pendingPhotos = mutableMapOf<String, Int>()
    private var cachedLockScreensRaw: String? = null
    private var cachedLockScreens: List<LockScreen> = emptyList()
    // Held strongly: SharedPreferences only keeps a weak reference.
    private val prefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> listeners.forEach { it() } }

    init {
        migrateExtraInfoSettings()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    private fun migrateExtraInfoSettings() {
        val array = JSONArray(prefs.getString(KEY_LOCK_SCREENS, "[]"))
        var changed = false
        val list = List(array.length()) { index ->
            val json = array.getJSONObject(index)
            val screen = LockScreen.fromJson(json)
            if (json.optJSONObject("extra_info") == null) {
                changed = true
                if (screen.id == currentId) screen.copy(extraInfo = ExtraInfoSettings.load(context))
                else screen
            } else screen
        }
        if (changed) write(list, currentId)
    }

    @Synchronized
    fun saveCurrentExtraInfo() {
        val current = lockScreens.firstOrNull { it.id == currentId } ?: return
        save(current.copy(extraInfo = ExtraInfoSettings.load(context)))
    }

    @Synchronized
    fun syncCurrentSettings() {
        val current = lockScreens.firstOrNull { it.id == currentId } ?: return
        val applied = withDeviceDepth(withDeviceSettings(current))
        if (applied != current) save(applied)
        releaseDepthSubjects(current.depthSubject, applied.depthSubject)
    }

    @Synchronized
    fun syncCurrentDepth() {
        val current = lockScreens.firstOrNull { it.id == currentId } ?: return
        val updated = withDeviceDepth(current)
        if (updated != current) save(updated)
        releaseDepthSubjects(current.depthSubject, updated.depthSubject)
    }

    @Synchronized
    fun captureDepthSubject() {
        val current = lockScreens.firstOrNull { it.id == currentId } ?: return
        if (!current.wallpaper.wantsDepth) return
        val subject = captureSubjectFor(current.wallpaper, current.depthSubject)
        if (subject != current.depthSubject) save(current.copy(depthSubject = subject))
        releaseDepthSubjects(current.depthSubject, subject)
    }

    private fun withDeviceDepth(current: LockScreen): LockScreen {
        if (!current.wallpaper.supportsDepth) return current
        val depthEnabled = Keys.DEPTH.read(context)
        val wallpaper = if (current.wallpaper.depth == depthEnabled) current.wallpaper
            else current.wallpaper.copy(depth = depthEnabled)
        val subject = captureSubjectFor(wallpaper, current.depthSubject, depthEnabled)
        return current.copy(wallpaper = wallpaper, depthSubject = subject)
    }

    @Synchronized
    fun captureSubjectFor(
        wallpaper: GalleryWallpaper,
        stored: DepthSubject?,
        depthEnabled: Boolean = Keys.DEPTH.read(context),
        subjectPath: String? = Keys.DEPTH_SUBJECT.read(context),
    ): DepthSubject? {
        if (!wallpaper.supportsDepth) return null
        val validStored = stored?.takeIf { it.matchesWallpaper(context, wallpaper) }
        if (subjectPath.isNullOrEmpty()) return if (depthEnabled) null else validStored
        if (!depthEnabled && !wallpaper.depth) return validStored
        val file = File(subjectPath)
        if (validStored != null && (DepthSubjects.isPublishedFor(subjectPath, validStored) ||
                validStored.matchesSource(file))) {
            return validStored
        }
        return importSubject(file)?.let { imported ->
            DepthSubject(
                path = imported,
                source = subjectPath,
                wallpaper = DepthSubject.key(wallpaper),
                sourceModified = file.lastModified(),
                sourceLength = file.length(),
            )
        } ?: validStored
    }

    fun importSubjectUri(uri: Uri): String? {
        var bitmap: Bitmap? = null
        var file: File? = null
        return try {
            val type = context.contentResolver.getType(uri).orEmpty()
            val keepBytes = type == "image/gif" || type == "image/webp"
            val extension = when {
                type == "image/gif" -> "gif"
                type == "image/webp" -> "webp"
                else -> "png"
            }
            val dir = File(context.filesDir, "gallery").apply { mkdirs() }
            val destination = File(dir, "subject_${UUID.randomUUID()}.$extension")
            file = destination
            retainImportedPhotos(listOf(destination.absolutePath))
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                FileOutputStream(destination).use { out ->
                    if (keepBytes) {
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            require(total <= DepthSubjects.MAX_BYTES)
                            out.write(buffer, 0, read)
                        }
                        require(total > 0)
                    } else {
                        val decoded = requireNotNull(BitmapFactory.decodeStream(input))
                        bitmap = decoded
                        check(decoded.compress(Bitmap.CompressFormat.PNG, 100, out))
                    }
                }
            }
            require(destination.length() in 1..DepthSubjects.MAX_BYTES)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(destination.absolutePath, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0 &&
                DepthSubjects.extension(bounds.outMimeType) == extension)
            destination.absolutePath
        } catch (e: Exception) {
            file?.let { destination ->
                synchronized(this) {
                    destination.delete()
                    pendingPhotos -= destination.absolutePath
                }
            }
            Log.w("GalleryStore", "Could not import a depth subject uri", e)
            null
        } finally {
            bitmap?.recycle()
        }
    }

    private fun releaseDepthSubjects(old: DepthSubject?, new: DepthSubject?) {
        if (old != new) discardImportedPhotos(listOfNotNull(old?.path, new?.path))
    }

    fun importSubject(source: File): String? {
        var file: File? = null
        return try {
            require(source.isFile && source.length() in 1..DepthSubjects.MAX_BYTES)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(source.absolutePath, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0)
            val extension = requireNotNull(DepthSubjects.extension(bounds.outMimeType))
            val dir = File(context.filesDir, "gallery").apply { mkdirs() }
            val destination = File(dir, "subject_${UUID.randomUUID()}.$extension")
            file = destination
            retainImportedPhotos(listOf(destination.absolutePath))
            source.inputStream().use { input -> destination.outputStream().use { input.copyTo(it) } }
            check(destination.length() == source.length())
            destination.absolutePath
        } catch (e: Exception) {
            file?.let { destination ->
                synchronized(this) {
                    destination.delete()
                    pendingPhotos -= destination.absolutePath
                }
            }
            Log.w("GalleryStore", "Could not copy a depth subject", e)
            null
        }
    }

    fun withDeviceSettings(lockScreen: LockScreen): LockScreen = lockScreen.copy(
        clock = CustomClocks.appliedStyle(context, lockScreen.clock),
        extraInfo = ExtraInfoSettings.load(context),
        dynamicClock = DynamicClocks.load(context),
        settings = PresetSettings.load(context),
    )

    @Synchronized
    fun updateCurrentDynamicClock(transform: (DynamicClockConfiguration) -> DynamicClockConfiguration) {
        val current = lockScreens.firstOrNull { it.id == currentId }
        synchronized(DynamicClocks) {
            val previous = DynamicClocks.load(context)
            val next = transform(previous)
            val main = if (next.selectsLargeMakerClock(previous)) {
                next.largeAsMainClock(CustomClocks.appliedStyle(context, current?.clock ?: ClockStyle()))
            } else null
            DynamicClocks.apply(context, next) {
                if (main != null) CustomClocks.apply(context, main.face, main.color, main.tuning, main.design)
            }
            if (current != null) {
                if (main != null) ClockMakerStore(context).clearDraft(current.id)
                save(current.copy(clock = main ?: current.clock, dynamicClock = next))
            }
        }
    }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    val lockScreens: List<LockScreen>
        @Synchronized
        get() {
            val raw = prefs.getString(KEY_LOCK_SCREENS, "[]") ?: "[]"
            if (raw == cachedLockScreensRaw) return cachedLockScreens
            val array = JSONArray(raw)
            return List(array.length()) { LockScreen.fromJson(array.getJSONObject(it)) }.also {
                cachedLockScreensRaw = raw
                cachedLockScreens = it
            }
        }

    val currentId: String?
        get() = prefs.getString(KEY_CURRENT, null)

    @Synchronized
    fun save(lockScreen: LockScreen, makeCurrent: Boolean = false) {
        val list = lockScreens.toMutableList()
        val index = list.indexOfFirst { it.id == lockScreen.id }
        if (index >= 0) list[index] = lockScreen else list += lockScreen
        write(list, if (makeCurrent) lockScreen.id else currentId)
    }

    @Synchronized
    fun saveInitial(lockScreen: LockScreen): Boolean {
        if (lockScreens.isNotEmpty()) return false
        save(lockScreen, makeCurrent = true)
        return true
    }

    @Synchronized
    fun delete(id: String) {
        val remaining = lockScreens.filter { it.id != id }
        val current = currentId?.takeUnless { it == id }
        var hidden = hiddenIds - id
        if (remaining.none { it.id !in hidden || it.id == current }) hidden = emptySet()
        write(remaining, current, hidden = hidden)
    }

    val hiddenIds: Set<String>
        get() = prefs.getStringSet(KEY_HIDDEN, emptySet())!!.toSet()

    @Synchronized
    fun arrange(order: List<String>, hidden: Set<String>, names: Map<String, String?> = emptyMap()) {
        val list = lockScreens.map { lockScreen ->
            if (lockScreen.id in names) lockScreen.copy(name = LockScreen.cleanName(names[lockScreen.id]))
            else lockScreen
        }
        val byId = list.associateBy { it.id }
        val arranged = order.distinct().mapNotNull(byId::get)
        val rest = list.filter { it.id !in order }
        val current = currentId
        write(arranged + rest, current,
            hidden = hidden.filterTo(mutableSetOf()) { it in byId && it != current })
    }

    private fun write(list: List<LockScreen>, current: String?, hidden: Set<String>? = null) {
        val editor = prefs.edit().putString(KEY_LOCK_SCREENS,
            JSONArray().also { a -> list.forEach { a.put(it.toJson()) } }.toString())
            .putString(KEY_CURRENT, current)
        if (hidden != null) editor.putStringSet(KEY_HIDDEN, hidden)
        editor.apply()
    }

    fun newId(): String = UUID.randomUUID().toString()

    fun liveWallpaper(lock: Boolean): GalleryWallpaper? =
        prefs.getString(if (lock) KEY_LIVE_LOCK else KEY_LIVE_HOME, null)?.let {
            GalleryWallpaper.fromJson(JSONObject(it))
        }

    fun setLiveWallpaper(lock: Boolean, wallpaper: GalleryWallpaper?) {
        val key = if (lock) KEY_LIVE_LOCK else KEY_LIVE_HOME
        prefs.edit().apply {
            if (wallpaper == null) remove(key) else putString(key, wallpaper.toJson().toString())
        }.commit()
    }

    var shuffleIndex: Int
        get() = prefs.getInt(KEY_SHUFFLE_INDEX, 0)
        set(value) = prefs.edit().putInt(KEY_SHUFFLE_INDEX, value).apply()

    var shuffleChangedAt: Long
        get() = prefs.getLong(KEY_SHUFFLE_AT, 0)
        set(value) = prefs.edit().putLong(KEY_SHUFFLE_AT, value).apply()

    var webPhoto: String?
        get() = prefs.getString(KEY_WEB_PHOTO, null)
        set(value) = prefs.edit().putString(KEY_WEB_PHOTO, value).apply()
    /** Whether the ROM's default lock screens were added (see [RomDefaults]). */
    var romDefaultsSeeded: Boolean
        get() = prefs.getBoolean(KEY_ROM_DEFAULTS, false)
        set(value) { prefs.edit().putBoolean(KEY_ROM_DEFAULTS, value).commit() }

    /** Copies a picked photo into the app, scaled to the screen, and returns its path. */
    fun importPhoto(uri: Uri): String? =
        importPhoto(ImageDecoder.createSource(context.contentResolver, uri))

    /** Same as [importPhoto] for an encoded image already in memory (e.g. the ROM's wallpaper). */
    fun importPhoto(encoded: ByteArray): String? =
        importPhoto(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(encoded)))

    private fun importPhoto(source: ImageDecoder.Source): String? {
        var bitmap: Bitmap? = null
        return try {
            val maxSide = max(context.resources.displayMetrics.widthPixels,
                context.resources.displayMetrics.heightPixels).coerceAtLeast(1).toLong() * 3 / 2
            val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val side = max(info.size.width, info.size.height)
                if (side > maxSide) {
                    decoder.setTargetSize((info.size.width * maxSide / side).toInt().coerceAtLeast(1),
                        (info.size.height * maxSide / side).toInt().coerceAtLeast(1))
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            bitmap = decoded
            importBitmap(decoded)
        } catch (e: Exception) {
            Log.w("GalleryStore", "Could not import a wallpaper photo", e)
            null
        } finally {
            bitmap?.recycle()
        }
    }

    fun importBitmap(bitmap: Bitmap): String? {
        var file: File? = null
        return try {
            val dir = File(context.filesDir, "gallery").apply { mkdirs() }
            val destination = File(dir, "${UUID.randomUUID()}.jpg")
            file = destination
            retainImportedPhotos(listOf(destination.absolutePath))
            FileOutputStream(destination).use {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it))
            }
            destination.absolutePath
        } catch (e: Exception) {
            file?.let { destination ->
                synchronized(this) {
                    destination.delete()
                    pendingPhotos -= destination.absolutePath
                }
            }
            Log.w("GalleryStore", "Could not import a wallpaper photo", e)
            null
        }
    }

    @Synchronized
    fun retainImportedPhotos(paths: Collection<String>) {
        paths.toSet().forEach { pendingPhotos[it] = (pendingPhotos[it] ?: 0) + 1 }
    }

    @Synchronized
    fun discardImportedPhotos(paths: Collection<String>) {
        paths.toSet().forEach { path ->
            val count = pendingPhotos[path] ?: 0
            if (count <= 1) pendingPhotos.remove(path) else pendingPhotos[path] = count - 1
        }
        val used = usedPhotos()
        val dir = File(context.filesDir, "gallery")
        paths.forEach { path ->
            val file = File(path)
            if (file.parentFile == dir && path !in used) file.delete()
        }
    }

    private fun usedPhotos(): Set<String> =
        lockScreens.flatMap { it.wallpaper.photos + listOfNotNull(it.depthSubject?.path) }.toSet() +
            pendingPhotos.keys +
            listOfNotNull(liveWallpaper(true), liveWallpaper(false)).flatMap { it.photos }

    /** Removes imported photos no saved lock screen uses any more. */
    @Synchronized
    fun pruneImportedPhotos() {
        val used = usedPhotos()
        File(context.filesDir, "gallery").listFiles()?.forEach {
            if (it.absolutePath !in used) it.delete()
        }
        val wallpapers = lockScreens.map { it.wallpaper } +
            listOfNotNull(liveWallpaper(true), liveWallpaper(false))
        if (wallpapers.none { it.kind == GalleryWallpaper.Kind.WEB }) WebShuffle.clear(context)
    }

    companion object {
        private const val KEY_LOCK_SCREENS = "lock_screens"
        private const val KEY_CURRENT = "current"
        private const val KEY_HIDDEN = "hidden_lock_screens"
        private const val KEY_LIVE_LOCK = "live_lock"
        private const val KEY_LIVE_HOME = "live_home"
        private const val KEY_SHUFFLE_INDEX = "shuffle_index"
        private const val KEY_SHUFFLE_AT = "shuffle_at"
        private const val KEY_WEB_PHOTO = "web_photo"
        private const val KEY_ROM_DEFAULTS = "rom_defaults_v1"

        const val PACK_EMOJI = "emoji"
        const val PACK_KALEIDOSCOPE = "kaleidoscope"

        @Volatile private var instance: GalleryStore? = null

        fun get(context: Context): GalleryStore =
            instance ?: synchronized(this) {
                instance ?: GalleryStore(context.applicationContext).also { instance = it }
            }
    }
}
