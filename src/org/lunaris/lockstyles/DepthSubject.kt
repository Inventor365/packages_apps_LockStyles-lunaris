/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles

import android.content.Context
import android.os.Environment
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.lunaris.lockstyles.settings.Keys
import java.io.File
import java.util.UUID

data class DepthSubject(
    val path: String,
    val source: String?,
    val wallpaper: String,
    val sourceModified: Long = 0L,
    val sourceLength: Long = 0L,
) {

    fun file(context: Context): File? = File(path).takeIf {
        it.parentFile == File(context.filesDir, "gallery") && it.isFile && it.length() > 0
    }

    fun matchesWallpaper(context: Context, wallpaper: GalleryWallpaper): Boolean =
        wallpaper.supportsDepth && this.wallpaper == key(wallpaper) && file(context) != null

    fun matches(context: Context, wallpaper: GalleryWallpaper): Boolean =
        wallpaper.wantsDepth && matchesWallpaper(context, wallpaper)

    fun matchesSource(file: File): Boolean {
        if (source != file.absolutePath || !file.isFile) return false
        if (sourceModified == 0L && sourceLength == 0L) return true
        return file.lastModified() == sourceModified && file.length() == sourceLength
    }

    fun toJson(): JSONObject = JSONObject()
        .put("path", path)
        .put("source", source ?: JSONObject.NULL)
        .put("wallpaper", wallpaper)
        .apply {
            if (sourceModified != 0L) put("source_modified", sourceModified)
            if (sourceLength != 0L) put("source_length", sourceLength)
        }

    companion object {
        fun key(wallpaper: GalleryWallpaper): String =
            if (wallpaper.kind == GalleryWallpaper.Kind.PHOTO) {
                JSONObject()
                    .put("variant", wallpaper.variant)
                    .put("photos", JSONArray(wallpaper.photos))
                    .toString()
            } else {
                JSONObject()
                    .put("kind", wallpaper.kind.name)
                    .put("variant", wallpaper.variant)
                    .put("colors", JSONArray(wallpaper.colors))
                    .put("photos", JSONArray(wallpaper.photos))
                    .put("emojis", wallpaper.emojis)
                    .toString()
            }

        fun fromJson(json: JSONObject): DepthSubject? = runCatching {
            DepthSubject(
                path = json.getString("path"),
                source = if (json.isNull("source")) null else json.optString("source").ifEmpty { null },
                wallpaper = json.getString("wallpaper"),
                sourceModified = json.optLong("source_modified", 0L),
                sourceLength = json.optLong("source_length", 0L),
            )
        }.getOrNull()
    }
}

object DepthSubjects {
    const val MAX_BYTES = 32L * 1024 * 1024
    private const val PREFIX = "DEPTH_WALLPAPER_SUBJECT"

    fun extension(mimeType: String?): String? = when (mimeType) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        else -> null
    }

    fun publishedName(subject: DepthSubject) = "${PREFIX}_${File(subject.path).name}"

    fun isPublishedFor(path: String, subject: DepthSubject): Boolean {
        val name = File(path).name
        val subjectFile = File(subject.path).name
        return name == "${PREFIX}_$subjectFile" ||
            (name.startsWith("${PREFIX}_") && name.endsWith("_$subjectFile"))
    }

    fun publish(context: Context, subject: DepthSubject): Boolean = runCatching {
        val source = requireNotNull(subject.file(context))
        val dir = File(Environment.getExternalStorageDirectory(), "Lunaris-OS/depthwallpaper")
        check(dir.isDirectory || dir.mkdirs())
        val target = File(dir, "${PREFIX}_${UUID.randomUUID()}_${source.name}")
        val temp = File(dir, ".${target.name}.tmp")
        try {
            source.inputStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
            check(temp.length() == source.length() && temp.renameTo(target))
        } finally {
            temp.delete()
        }
        Keys.DEPTH_SUBJECT.write(context, target.absolutePath)
        dir.listFiles { _, name -> name.startsWith("${PREFIX}_") && name != target.name }
            ?.forEach { it.delete() }
        true
    }.onFailure { Log.w("DepthSubjects", "Could not restore a saved depth subject", it) }
        .getOrDefault(false)
}

val GalleryWallpaper.supportsDepth: Boolean
    get() = !kind.live

val GalleryWallpaper.wantsDepth: Boolean
    get() = supportsDepth && depth
