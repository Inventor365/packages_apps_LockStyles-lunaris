/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import org.lunaris.extrainfowidgets.ExtraInfoLayout
import org.lunaris.extrainfowidgets.InfoBackground
import org.lunaris.clockmaker.ClockDesign
import org.lunaris.clockmaker.ClockGlass
import java.io.FileNotFoundException
import java.io.FileOutputStream

class ClockGlassWallpaperProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r" || uri.path != "/wallpaper") throw FileNotFoundException("Unsupported wallpaper request")
        val app = requireNotNull(context)
        val width = uri.getQueryParameter("width")?.toIntOrNull()?.coerceIn(1, 2048) ?: 1080
        val height = uri.getQueryParameter("height")?.toIntOrNull()?.coerceIn(1, 4096) ?: 2400
        val lock = uri.getQueryParameter("lock") != "0"
        val store = GalleryStore.get(app)
        val spec = store.liveWallpaper(lock) ?: store.liveWallpaper(!lock)
            ?: throw FileNotFoundException("No gallery wallpaper")
        val index = store.shuffleIndex
        return openPipeHelper(uri, "image/png", null, spec) { output, _, _, _, wallpaper ->
            val bitmap = GalleryRenderer.toBitmap(app, requireNotNull(wallpaper), width, height, shuffleIndex = index)
            try {
                FileOutputStream(output.fileDescriptor).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }

    override fun getType(uri: Uri) = "image/png"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        val URI: Uri = Uri.parse("content://org.lunaris.lockstyles.clockglass/wallpaper")
        private var lastFrame = 0L

        @Synchronized
        fun needsFrame(context: Context, force: Boolean = false): Boolean {
            val now = SystemClock.uptimeMillis()
            if (!force && now - lastFrame < 1000L) return false
            lastFrame = now
            val cr = context.contentResolver
            val style = Settings.Secure.getInt(cr, "lock_screen_custom_clock_style", 0)
            val enabled = if (style == ClockDesign.STYLE) {
                ClockDesign.parse(Settings.Secure.getString(cr, ClockDesign.SETTING))?.elements
                    ?.any { it.glass && it.visible } == true
            } else style in 1..92 && style !in setOf(1, 2, 25, 26) &&
                Settings.Secure.getInt(cr, ClockGlass.ENABLED_SETTING, 0) != 0
            val widgets = Settings.System.getInt(cr, ExtraInfoLayout.ENABLED, 0) != 0 &&
                Settings.System.getInt(cr, ExtraInfoLayout.BLUR, 0) != 0 &&
                InfoBackground.style(Settings.System.getString(cr, InfoBackground.SETTING)) == InfoBackground.LIQUID_GLASS
            return enabled || widgets
        }

        fun notifyFrame(context: Context) {
            if (needsFrame(context)) context.contentResolver.notifyChange(URI, null)
        }
    }
}
