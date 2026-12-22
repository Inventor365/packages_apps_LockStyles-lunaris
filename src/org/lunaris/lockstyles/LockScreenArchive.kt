/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.lunaris.clockmaker.ClockArchive
import org.lunaris.clockmaker.ClockDesign
import org.lunaris.clockmaker.ClockImages
import org.lunaris.lockstyles.ui.wallpaperLabel
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class LockScreenArchive(private val context: Context) {
    private val store = GalleryStore.get(context)
    private val clocks = ClockMakerStore(context)
    private val clockArchive = ClockStyleArchive(context, clocks)
    private val photoDirectory = File(context.filesDir, "gallery")

    enum class Kind { FONT, IMAGE, PHOTO, SUBJECT }

    data class Asset(val kind: Kind, val reference: String, val name: String, val path: String) {
        val maxBytes: Long get() = when (kind) {
            Kind.FONT -> ClockArchive.MAX_FONT_BYTES.toLong()
            Kind.IMAGE -> ClockImages.MAX_FILE_BYTES.toLong()
            Kind.PHOTO -> MAX_PHOTO_BYTES
            Kind.SUBJECT -> DepthSubjects.MAX_BYTES
        }

        fun toJson() = JSONObject().put("kind", kind.name).put("reference", reference)
            .put("name", name).put("path", path)

        fun toClockAsset() = ClockArchive.Asset(
            if (kind == Kind.FONT) ClockArchive.Kind.FONT else ClockArchive.Kind.IMAGE, reference, name, path)
    }

    fun fileName(lockScreen: LockScreen): String =
        (lockScreen.name ?: context.getString(R.string.gallery_preset_file_name,
            context.getString(wallpaperLabel(lockScreen.wallpaper))))
            .replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(60)
            .ifEmpty { "Lock screen" } + EXTENSION

    fun exportTo(uri: Uri, lockScreen: LockScreen, checkActive: () -> Unit = {}) {
        checkActive()
        val source = if (lockScreen.id == store.currentId) {
            store.syncCurrentSettings()
            store.lockScreens.firstOrNull { it.id == lockScreen.id } ?: store.withDeviceSettings(lockScreen)
        } else lockScreen
        val screen = source.copy(clock = source.clock.copy(tuning = source.clock.tuning ?: CustomClocks.Tuning.load(context)))
        val styles = screen.clockStyles()
        val clockAssets = clockArchive.assets(
            styles.flatMap { style -> listOfNotNull(style.font) + style.design?.elements?.map { it.font }.orEmpty() },
            styles.flatMap { style -> style.design?.elements?.map { it.image }.orEmpty() },
            checkActive, skipMissing = true,
        ).map { asset ->
            Asset(if (asset.kind == ClockArchive.Kind.FONT) Kind.FONT else Kind.IMAGE,
                asset.reference, asset.name, asset.path)
        }
        val photos = screen.wallpaper.photos.distinct().map(::File).filter { it.parentFile == photoDirectory && it.isFile }
        val photoAssets = photos.mapIndexed { index, file ->
            Asset(Kind.PHOTO, file.name, "Photo", "assets/${clockAssets.size + index}.jpg")
        }
        check(photos.isNotEmpty() || !screen.wallpaper.kind.needsPhotos())
        val subjectFile = screen.depthSubject?.takeIf { it.matches(context, screen.wallpaper) }?.file(context)
        val subjectAsset = subjectFile?.let { file ->
            val extension = file.extension.lowercase()
            Asset(Kind.SUBJECT, "subject.$extension", "Depth subject",
                "assets/${clockAssets.size + photoAssets.size}.$extension")
        }
        val json = screen.toJson()
        json.remove("id")
        json.remove("depth_subject")
        json.getJSONObject("wallpaper").put("photos", JSONArray(photoAssets.map { it.reference }))
        subjectAsset?.let { json.put("depth_subject", JSONObject().put("reference", it.reference)) }
        val assets = clockAssets + photoAssets + listOfNotNull(subjectAsset)
        require(assets.size <= MAX_ASSETS && photoAssets.size <= MAX_PHOTOS)
        val manifest = JSONObject().put("format", FORMAT).put("version", VERSION).put("lock_screen", json)
            .put("assets", JSONArray().also { array -> assets.forEach { array.put(it.toJson()) } })
            .toString().toByteArray(Charsets.UTF_8)
        require(manifest.size <= MAX_MANIFEST_BYTES)
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { output ->
            ZipOutputStream(output.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(MANIFEST))
                zip.write(manifest)
                zip.closeEntry()
                var total = 0L
                assets.forEach { asset ->
                    checkActive()
                    zip.putNextEntry(ZipEntry(asset.path))
                    val input = when (asset.kind) {
                        Kind.PHOTO -> File(photoDirectory, asset.reference).inputStream()
                        Kind.SUBJECT -> requireNotNull(subjectFile).inputStream()
                        else -> clockArchive.open(asset.toClockAsset())
                    }
                    total += input.use { copy(it, zip, minOf(asset.maxBytes, MAX_TOTAL_BYTES - total), checkActive) }
                    zip.closeEntry()
                }
            }
        }
    }

    fun import(uri: Uri, checkActive: () -> Unit = {}): LockScreen {
        checkActive()
        val first = requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            ZipInputStream(input.buffered()).use { it.nextEntry?.name }
        }
        return when (first) {
            MANIFEST -> importPreset(uri, checkActive)
            CLOCK_MANIFEST -> importClock(uri, checkActive)
            else -> throw IllegalArgumentException("Unsupported archive")
        }
    }

    private fun importClock(uri: Uri, checkActive: () -> Unit): LockScreen {
        val clock = clockArchive.importClock(uri, checkActive)
        val current = store.currentId
        val base = store.lockScreens.let { list -> list.firstOrNull { it.id == current } ?: list.firstOrNull() }
            ?.let { if (it.id == current) store.withDeviceSettings(it) else it }
        val lockScreen = base?.copy(id = store.newId(), clock = clock, dynamicClock = null, name = null)
            ?: LockScreen(store.newId(), GalleryWallpaper(GalleryWallpaper.Kind.PAPER), clock = clock)
        checkActive()
        store.save(lockScreen)
        return lockScreen
    }

    private fun importPreset(uri: Uri, checkActive: () -> Unit): LockScreen {
        val directory = File(context.cacheDir, "lock_screen_import_${UUID.randomUUID()}")
        check(directory.mkdirs())
        val imported = mutableListOf<String>()
        try {
            val (json, assets) = requireNotNull(context.contentResolver.openInputStream(uri)).use {
                read(it, directory, checkActive)
            }
            val screenJson = json.put("id", store.newId())
            val parsed = LockScreen.fromJson(screenJson)
            val photoAssets = assets.filter { it.kind == Kind.PHOTO }.associateBy { it.reference }
            val photos = parsed.wallpaper.photos.distinct().take(MAX_PHOTOS).mapNotNull { reference ->
                checkActive()
                photoAssets[reference]?.let { asset ->
                    store.importPhoto(Uri.fromFile(File(directory, asset.path.substringAfter('/'))))
                        ?.also { imported += it }
                }
            }
            require(photos.isNotEmpty() || !parsed.wallpaper.kind.needsPhotos())
            val wallpaper = parsed.wallpaper.copy(photos = photos, emojis = parsed.wallpaper.emojis.take(512),
                colors = parsed.wallpaper.colors.take(16))
            val subjectReference = json.optJSONObject("depth_subject")?.optString("reference")
            val depthSubject = assets.firstOrNull { it.kind == Kind.SUBJECT && it.reference == subjectReference }
                ?.takeIf { wallpaper.wantsDepth }
                ?.let { asset ->
                    checkActive()
                    store.importSubject(File(directory, asset.path.substringAfter('/')))?.let { path ->
                        imported += path
                        DepthSubject(path, null, DepthSubject.key(wallpaper))
                    }
                }
            val clockAssets = assets.filter { it.kind == Kind.FONT || it.kind == Kind.IMAGE }.map { it.toClockAsset() }
            checkActive()
            return clocks.installAssets(clockAssets, directory, checkActive) { fonts, images ->
                val ids = mutableMapOf<String, String>()
                fun fresh(id: String) = ids.getOrPut(id) { UUID.randomUUID().toString() }
                fun ClockStyle.remapped() = copy(
                    tuning = tuning?.clampedForImport(),
                    font = font?.let { fonts[it] ?: it },
                    design = design?.let { design ->
                        design.copy(id = fresh(design.id), elements = design.elements.map { element ->
                            element.copy(id = fresh(element.id), font = fonts[element.font] ?: element.font,
                                image = images[element.image] ?: element.image)
                        })
                    },
                )
                val lockScreen = parsed.copy(
                    wallpaper = wallpaper,
                    depthSubject = depthSubject,
                    clock = parsed.clock.remapped(),
                    dynamicClock = parsed.dynamicClock?.let { it.copy(small = it.small.remapped(), large = it.large.remapped()) },
                )
                checkActive()
                store.save(lockScreen)
                lockScreen
            }
        } finally {
            store.discardImportedPhotos(imported)
            directory.deleteRecursively()
        }
    }

    private fun read(input: InputStream, directory: File, checkActive: () -> Unit): Pair<JSONObject, List<Asset>> {
        ZipInputStream(input.buffered()).use { zip ->
            val first = requireNotNull(zip.nextEntry)
            require(first.name == MANIFEST && !first.isDirectory)
            val bytes = zip.readNBytes(MAX_MANIFEST_BYTES + 1)
            require(bytes.isNotEmpty() && bytes.size <= MAX_MANIFEST_BYTES)
            val manifest = JSONObject(bytes.toString(Charsets.UTF_8))
            require(manifest.getString("format") == FORMAT && manifest.getInt("version") in 1..VERSION)
            val array = manifest.getJSONArray("assets")
            require(array.length() <= MAX_ASSETS)
            val assets = List(array.length()) { index ->
                val value = array.getJSONObject(index)
                Asset(Kind.valueOf(value.getString("kind")), value.getString("reference"),
                    value.getString("name"), value.getString("path"))
            }
            val screen = manifest.getJSONObject("lock_screen")
            validate(screen, assets)
            val remaining = assets.associateBy { it.path }.toMutableMap()
            var total = 0L
            while (true) {
                checkActive()
                val entry = zip.nextEntry ?: break
                val asset = requireNotNull(remaining.remove(entry.name))
                require(!entry.isDirectory && entry.size <= asset.maxBytes)
                File(directory, asset.path.substringAfter('/')).outputStream().use { output ->
                    total += copy(zip, output, minOf(asset.maxBytes, MAX_TOTAL_BYTES - total), checkActive)
                }
                zip.closeEntry()
            }
            require(remaining.isEmpty())
            return screen to assets
        }
    }

    private fun validate(screen: JSONObject, assets: List<Asset>) {
        require(assets.map { it.path }.distinct().size == assets.size)
        require(assets.map { it.kind to it.reference }.distinct().size == assets.size)
        val styles = LockScreen.fromJson(JSONObject(screen.toString()).put("id", "validation")).clockStyles()
        val fonts = styles.flatMap { style -> listOfNotNull(style.font) + style.design?.elements?.map { it.font }.orEmpty() }.toSet()
        val images = styles.flatMap { style -> style.design?.elements?.map { it.image }.orEmpty() }.toSet()
        val photos = screen.getJSONObject("wallpaper").optJSONArray("photos")
            ?.let { array -> List(array.length()) { array.optString(it) } }.orEmpty().toSet()
        require(photos.size <= MAX_PHOTOS)
        val subject = screen.optJSONObject("depth_subject")?.optString("reference")
        require(assets.count { it.kind == Kind.SUBJECT } <= 1)
        assets.forEach { asset ->
            require(ASSET_PATH.matches(asset.path) && asset.name.length in 1..60)
            val extension = asset.path.substringAfterLast('.')
            when (asset.kind) {
                Kind.FONT -> require(FONT_REFERENCE.matches(asset.reference) && asset.reference in fonts &&
                    extension in listOf("ttf", "otf"))
                Kind.IMAGE -> require(ClockImages.validId(asset.reference) && asset.reference in images &&
                    extension == asset.reference.substringAfterLast('.'))
                Kind.PHOTO -> require(PHOTO_REFERENCE.matches(asset.reference) && asset.reference in photos &&
                    extension == "jpg")
                Kind.SUBJECT -> require(SUBJECT_REFERENCE.matches(asset.reference) && asset.reference == subject &&
                    extension == asset.reference.substringAfterLast('.'))
            }
        }
        styles.mapNotNull { it.design }.forEach { design ->
            require(design.elements.size <= ClockDesign.MAX_ELEMENTS)
            require(design.toJson().toString().length <= ClockDesign.MAX_JSON_LENGTH)
        }
    }

    private fun copy(input: InputStream, output: OutputStream, limit: Long, checkActive: () -> Unit): Long {
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit)
            output.write(buffer, 0, count)
        }
        require(total > 0)
        return total
    }

    private fun LockScreen.clockStyles() = listOfNotNull(clock, dynamicClock?.small, dynamicClock?.large)

    private fun GalleryWallpaper.Kind.needsPhotos() = this == GalleryWallpaper.Kind.PHOTO ||
        this == GalleryWallpaper.Kind.KALEIDOSCOPE || this == GalleryWallpaper.Kind.SHUFFLE

    companion object {
        const val MIME_TYPE = "application/zip"
        const val EXTENSION = ".lockscreen.zip"
        private const val FORMAT = "org.lunaris.lockstyles.lockscreen"
        internal const val VERSION = 2
        private const val MANIFEST = "lockscreen.json"
        private const val CLOCK_MANIFEST = "clock.json"
        private const val MAX_MANIFEST_BYTES = 1024 * 1024
        private const val MAX_PHOTOS = 30
        private const val MAX_PHOTO_BYTES = 32L * 1024 * 1024
        private const val MAX_ASSETS = ClockDesign.MAX_ELEMENTS * 6 + 3 + MAX_PHOTOS + 1
        private const val MAX_TOTAL_BYTES = 512L * 1024 * 1024
        private val ASSET_PATH = Regex("assets/[0-9]{1,3}\\.(ttf|otf|img|json|jpg|png|webp|gif)")
        private val FONT_REFERENCE = Regex("(import:[a-f0-9-]{36}\\.(ttf|otf)|bundled:[A-Za-z0-9_-]+)")
        private val PHOTO_REFERENCE = Regex("[A-Za-z0-9_-]{1,64}\\.jpg")
        private val SUBJECT_REFERENCE = Regex("subject\\.(png|webp|gif)")
    }
}
