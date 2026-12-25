/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.sync.Mutex
import org.lunaris.clockmaker.DynamicClockSettings
import org.lunaris.lockstyles.GalleryWallpaper.Kind
import org.lunaris.lockstyles.settings.ExtraInfoSettings
import org.lunaris.lockstyles.settings.Keys

/**
 * Applying a saved lock screen without the gallery UI: shared by the gallery activity and the
 * first-boot defaults, so both write the same settings in the same order.
 */
object LockScreenSetup {
    private const val TAG = "LockScreenSetup"

    /** Serialises everything that writes the wallpaper, the clock or the saved lock screens. */
    val applyMutex = Mutex()

    /** The clock half of applying a lock screen. Blocking; call off the main thread. */
    fun applyClock(context: Context, style: ClockStyle, tuning: CustomClocks.Tuning?,
        dynamicClock: DynamicClockConfiguration?, updateBaseClock: Boolean) {
        val resolver = context.contentResolver
        DynamicClocks.apply(context,
            dynamicClock ?: DynamicClocks.defaults(style.copy(tuning = tuning ?: style.tuning)))
        if (!updateBaseClock) return
        if (style.face == 0) applyStockClock(context, style)
        Settings.Secure.putString(resolver, HomeClockLayout.SIZE_SETTING,
            style.homeLayout?.scale?.toString())
        Settings.Secure.putString(resolver, HomeClockLayout.TOP_SETTING,
            style.homeLayout?.marginTop?.toString())
        Settings.Secure.putString(resolver, HomeClockLayout.START_SETTING,
            style.homeLayout?.marginStart?.toString())
        Settings.Secure.putInt(resolver, DynamicClockSettings.HOME_SMALL,
            if (style.useSmallHomeClock) 1 else 0)
        Settings.Secure.putInt(resolver, HomeClockLayout.MAIN_PAGE_ONLY_SETTING,
            if (style.homeClockMainPageOnly) 1 else 0)
        Settings.Secure.putInt(resolver, "lock_screen_home_clock_enabled",
            if (style.showOnHomeScreen && (style.face > 0 || dynamicClock?.enabled == true)) 1 else 0)
        CustomClocks.apply(context, style.face, style.color, tuning, style.design)
    }

    private fun applyStockClock(context: Context, style: ClockStyle) {
        val axes = style.preset?.let {
            val (weight, width) = StockClock.PRESETS[it.coerceIn(0, StockClock.PRESETS.size - 1)]
            mapOf("wght" to weight, "wdth" to width,
                "ROND" to if (style.rounded) 100f else 0f, "slnt" to 0f)
        } ?: style.stockAxes?.plus("ROND" to if (style.rounded) 100f else 0f)
        runCatching { StockClock.apply(context, style.small, style.color, axes) }
    }

    /**
     * Wallpaper, clock and widgets, then saves it as the current lock screen. Blocking; call
     * off the main thread while holding [applyMutex].
     */
    fun apply(context: Context, lockScreen: LockScreen): GalleryApplier.Result {
        val store = GalleryStore.get(context)
        store.retainImportedPhotos(lockScreen.wallpaper.photos)
        try {
            val result = GalleryApplier.apply(context, lockScreen)
            if (result != GalleryApplier.Result.FAILED) {
                applyClock(context, lockScreen.clock, lockScreen.clock.tuning,
                    lockScreen.dynamicClock, updateBaseClock = true)
                lockScreen.extraInfo.apply(context)
                store.save(lockScreen, makeCurrent = true)
                store.pruneImportedPhotos()
            }
            return result
        } finally {
            store.discardImportedPhotos(lockScreen.wallpaper.photos)
        }
    }

    /**
     * The first time, the wallpaper already on the lock screen becomes the first saved lock
     * screen, so the switcher never starts empty. Blocking; hold [applyMutex].
     */
    fun adoptCurrentWallpaper(context: Context, store: GalleryStore) {
        if (store.lockScreens.isNotEmpty()) return
        val wm = WallpaperManager.getInstance(context)
        val drawable = runCatching { wm.getDrawable(WallpaperManager.FLAG_LOCK) }.getOrNull()
            ?: runCatching { wm.builtInDrawable }.getOrNull() ?: return
        val (w, h) = GalleryApplier.screenSize(context)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            drawable.setBounds(0, 0, w, h)
            drawable.draw(Canvas(bitmap))
            val path = store.importBitmap(bitmap) ?: return
            try {
                store.saveInitial(LockScreen(store.newId(),
                    GalleryWallpaper(Kind.PHOTO, photos = listOf(path),
                        depth = Keys.DEPTH.read(context)),
                    clock = CustomClocks.appliedStyle(context, ClockStyle()),
                    dynamicClock = DynamicClocks.load(context),
                    extraInfo = ExtraInfoSettings.load(context)))
            } finally {
                store.discardImportedPhotos(listOf(path))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not import the current wallpaper", e)
        } finally {
            bitmap.recycle()
        }
    }
}
