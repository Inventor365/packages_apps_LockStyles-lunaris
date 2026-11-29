/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles

import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.lunaris.lockstyles.GalleryWallpaper.Kind
import org.lunaris.lockstyles.settings.ExtraInfoSettings

/**
 * The ROM's default lock screen, added once per user next to the stock one:
 * the default wallpaper with the bundled ClockMaker clock (a large and a small layout, switched
 * by the dynamic clock). On a device that is still being set up it is also applied, so it is
 * what the first boot shows; an existing setup only gains it in the gallery.
 */
object RomDefaults {
    private const val TAG = "RomDefaults"
    private const val PREFS = "rom_defaults"
    private const val KEY_LARGE = "clock_large"
    private const val KEY_SMALL = "clock_small"

    fun seed(context: Context) {
        val store = GalleryStore.get(context)
        if (store.romDefaultsSeeded) return
        runBlocking {
            LockScreenSetup.applyMutex.withLock {
                if (store.romDefaultsSeeded) return@withLock
                val resolver = context.contentResolver
                val settingUp = Settings.Global.getInt(resolver, Settings.Global.DEVICE_PROVISIONED, 0) == 0 ||
                    Settings.Secure.getInt(resolver, Settings.Secure.USER_SETUP_COMPLETE, 0) == 0
                val (large, small) = clocks(context)
                val photo = WallpaperManager.openDefaultWallpaper(context, WallpaperManager.FLAG_LOCK)
                    ?.use { it.readBytes() }?.let(store::importPhoto)
                    ?: error("no default wallpaper")
                try {
                    // The stock lock screen stays in the gallery. While setting up it is the
                    // default wallpaper with the stock clock (imported at its own aspect, not
                    // stretched to the screen); otherwise whatever is on the lock screen now.
                    if (settingUp && store.lockScreens.isEmpty()) {
                        store.saveInitial(LockScreen(store.newId(),
                            GalleryWallpaper(Kind.PHOTO, photos = listOf(photo)),
                            clock = CustomClocks.appliedStyle(context, ClockStyle()),
                            dynamicClock = DynamicClocks.load(context),
                            extraInfo = ExtraInfoSettings.load(context)))
                    } else {
                        LockScreenSetup.adoptCurrentWallpaper(context, store)
                    }
                    val lockScreen = LockScreen(store.newId(),
                        GalleryWallpaper(Kind.PHOTO, photos = listOf(photo)),
                        clock = large,
                        extraInfo = ExtraInfoSettings.load(context),
                        dynamicClock = DynamicClockConfiguration(enabled = true,
                            small = small, large = large))
                    if (settingUp) {
                        check(LockScreenSetup.apply(context, lockScreen) != GalleryApplier.Result.FAILED)
                    } else {
                        store.save(lockScreen)
                    }
                } finally {
                    store.discardImportedPhotos(listOf(photo))
                }
                store.romDefaultsSeeded = true
                Log.i(TAG, "Added the default lock screen" + if (settingUp) " and applied it" else "")
            }
        }
    }

    /**
     * Imports the bundled clocks into ClockMaker once; a retry after a later failure reuses
     * them instead of adding the designs twice.
     */
    private fun clocks(context: Context): Pair<ClockStyle, ClockStyle> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun saved(key: String) = prefs.getString(key, null)?.let {
            runCatching { ClockStyle.fromJson(JSONObject(it)) }.getOrNull()
        }
        val archive = ClockStyleArchive(context, ClockMakerStore(context))
        fun imported(key: String, res: Int, small: Boolean): ClockStyle =
            saved(key) ?: archive.importClock({ context.resources.openRawResource(res) })
                .copy(small = small)
                .also { check(prefs.edit().putString(key, it.toJson().toString()).commit()) }
        return imported(KEY_LARGE, R.raw.rom_default_clock_large, small = false) to
            imported(KEY_SMALL, R.raw.rom_default_clock_small, small = true)
    }
}

/** Adds the ROM's default lock screen after the first unlock of each user. */
class RomDefaultsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked == false) return
        val pending = goAsync()
        Thread {
            try {
                RomDefaults.seed(context.applicationContext)
            } catch (e: Exception) {
                Log.e("RomDefaults", "Could not add the default lock screen", e)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
