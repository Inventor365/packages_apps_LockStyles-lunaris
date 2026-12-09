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

data class DepthSubject(val path: String, val source: String?, val wallpaper: String) {

    fun file(context: Context): File? = File(path).takeIf {
        it.parentFile == File(context.filesDir, "gallery") && it.isFile && it.length() > 0
    }

    fun matches(context: Context, wallpaper: GalleryWallpaper): Boolean =
        wallpaper.wantsDepth && this.wallpaper == key(wallpaper) && file(context) != null

    fun toJson(): JSONObject = JSONObject()
        .put("path", path)
        .put("source", source ?: JSONObject.NULL)
        .put("wallpaper", wallpaper)

    companion object {
        fun key(wallpaper: GalleryWallpaper): String = JSONObject()
            .put("variant", wallpaper.variant)
            .put("photos", JSONArray(wallpaper.photos))
            .toString()

        fun fromJson(json: JSONObject): DepthSubject? = runCatching {
            DepthSubject(
                path = json.getString("path"),
                source = if (json.isNull("source")) null else json.optString("source").ifEmpty { null },
                wallpaper = json.getString("wallpaper"),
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

    fun publish(context: Context, subject: DepthSubject): Boolean = runCatching {
        val source = requireNotNull(subject.file(context))
        val dir = File(Environment.getExternalStorageDirectory(), "Lunaris-OS/depthwallpaper")
        check(dir.isDirectory || dir.mkdirs())
        val target = File(dir, publishedName(subject))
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

val GalleryWallpaper.wantsDepth: Boolean
    get() = kind == GalleryWallpaper.Kind.PHOTO && depth
