/*
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles

import android.Manifest
import android.app.ActivityManager
import android.app.AxSandboxManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import android.provider.AlarmClock
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.util.Log
import com.android.internal.app.IAppLockStateListener
import java.text.Collator
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

class LockscreenApps(private val context: Context) {

    class App internal constructor(
        val packageName: String,
        val label: String,
        val showsPrivateContent: Boolean,
        private val info: ActivityInfo,
    ) {
        internal fun loadIcon(packageManager: PackageManager): Drawable? =
            runCatching { info.loadIcon(packageManager) }.getOrNull()
    }

    enum class Slot(val slotId: String, val affordanceId: String, val settingKey: String) {
        START("bottom_start", "lockscreen_app_start", "lockscreen_app_shortcut_start"),
        END("bottom_end", "lockscreen_app_end", "lockscreen_app_shortcut_end");

        companion object {
            fun forSlot(slotId: String): Slot? = entries.firstOrNull { it.slotId == slotId }
            fun forAffordance(affordanceId: String): Slot? =
                entries.firstOrNull { it.affordanceId == affordanceId }
            val affordanceIds: Set<String> = entries.map { it.affordanceId }.toSet()
        }
    }

    private val packageManager get() = context.packageManager
    private val userId get() = UserHandle.myUserId()
    private val sandbox: AxSandboxManager? by lazy {
        context.getSystemService(AxSandboxManager::class.java)
    }

    fun chosen(slot: Slot): String? =
        Settings.Secure.getString(context.contentResolver, slot.settingKey)?.takeIf { it.isNotEmpty() }

    fun choose(slot: Slot, packageName: String?) {
        runCatching {
            Settings.Secure.putString(context.contentResolver, slot.settingKey, packageName)
        }.onFailure { Log.w(TAG, "Could not save ${slot.settingKey}", it) }
    }

    fun app(packageName: String): App? {
        val info = launcherActivity(packageName) ?: return null
        return if (isEligible(info)) toApp(info) else null
    }

    fun icon(app: App): Drawable? = app.loadIcon(packageManager)

    fun genericIcon(packageName: String): Drawable? {
        val name = genericIconName(packageName) ?: return null
        return runCatching {
            val resources = packageManager.getResourcesForApplication(SYSTEMUI_PACKAGE)
            val id = resources.getIdentifier("ic_lockscreen_app_$name", "drawable", SYSTEMUI_PACKAGE)
            if (id == 0) null else resources.getDrawable(id, null)
        }.onFailure { Log.w(TAG, "Could not load generic icon for $packageName", it) }.getOrNull()
    }

    private fun genericIconName(packageName: String): String? {
        GENERIC_ICONS[packageName]?.let { return it }
        return when {
            packageName == runCatching {
                context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
            }.getOrNull() -> "dialer"
            packageName == runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull() ->
                "messages"
            handles(Intent(Intent.ACTION_CREATE_NOTE), packageName) -> "notes"
            handles(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR), packageName) ->
                "calculator"
            handles(Intent(AlarmClock.ACTION_SHOW_ALARMS), packageName) -> "clock"
            else -> null
        }
    }

    private fun handles(intent: Intent, packageName: String): Boolean =
        packageManager.queryIntentActivities(intent.setPackage(packageName),
            PackageManager.ResolveInfoFlags.of(0)).isNotEmpty()

    fun candidates(): List<App> {
        val collator = Collator.getInstance()
        return packageManager
            .queryIntentActivities(launcherIntent(), PackageManager.ResolveInfoFlags.of(0))
            .asSequence()
            .map { it.activityInfo }
            .distinctBy { it.packageName }
            .filter(::isEligible)
            .map(::toApp)
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
            .toList()
    }

    fun lockStateChanges(): Flow<Unit> = callbackFlow {
        val manager = sandbox
        val listener = object : IAppLockStateListener.Stub() {
            override fun onAppLockStateChanged(packageName: String?, locked: Boolean) {
                trySend(Unit)
            }
        }
        val observer = object : android.database.ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        val registered = manager != null && runCatching {
            manager.registerAppLockStateListener(listener)
        }.onFailure { Log.w(TAG, "Could not observe app lock", it) }.isSuccess
        context.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(AxSandboxManager.SETTING_SANDBOX_CONFIG), false, observer,
            UserHandle.USER_ALL)
        awaitClose {
            if (registered) runCatching { manager?.unregisterAppLockStateListener(listener) }
            context.contentResolver.unregisterContentObserver(observer)
        }
    }.conflate()

    private fun launcherIntent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

    private fun launcherActivity(packageName: String): ActivityInfo? =
        packageManager
            .queryIntentActivities(launcherIntent().setPackage(packageName),
                PackageManager.ResolveInfoFlags.of(0))
            .firstOrNull()
            ?.activityInfo

    private val excludedPackages: Set<String> by lazy {
        buildSet {
            add(context.packageName)
            add(SYSTEMUI_PACKAGE)
            packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )?.activityInfo?.packageName?.let(::add)
        }
    }

    private fun isEligible(info: ActivityInfo): Boolean {
        val app = info.applicationInfo
        if (!app.enabled || UserHandle.getAppId(app.uid) < Process.FIRST_APPLICATION_UID) return false
        if (info.packageName in excludedPackages) return false
        if (PRIVILEGED_PERMISSIONS.any {
                packageManager.checkPermission(it, info.packageName) == PackageManager.PERMISSION_GRANTED
            }) return false
        return !isGuardedBySandbox(info.packageName)
    }

    private fun isGuardedBySandbox(packageName: String): Boolean = runCatching {
        val activityManager = ActivityManager.getService()
        AxSandboxManager.AppLockState.fromOrdinal(
            activityManager.getSandboxAppLockState(packageName, userId)).hasAppLock() ||
            activityManager.isSandboxPackageHidden(packageName, userId) ||
            activityManager.isSandboxPackageHiddenFromLauncher(packageName, userId)
    }.onFailure { Log.w(TAG, "Sandbox state unavailable for $packageName", it) }.getOrDefault(true)

    private fun toApp(info: ActivityInfo): App = App(
        packageName = info.packageName,
        label = info.loadLabel(packageManager).toString(),
        showsPrivateContent = info.applicationInfo.category in PRIVATE_CONTENT_CATEGORIES,
        info = info,
    )

    private companion object {
        const val TAG = "LockscreenApps"
        const val SYSTEMUI_PACKAGE = "com.android.systemui"

        val GENERIC_ICONS = mapOf(
            "com.google.android.dialer" to "dialer",
            "com.android.dialer" to "dialer",
            "com.google.android.apps.messaging" to "messages",
            "com.android.messaging" to "messages",
            "com.google.android.calculator" to "calculator",
            "com.android.calculator2" to "calculator",
            "com.google.android.apps.recorder" to "recorder",
            "com.android.soundrecorder" to "recorder",
            "com.coloros.soundrecorder" to "recorder",
            "com.sec.android.app.voicenote" to "recorder",
            "com.miui.soundrecorder" to "recorder",
            "com.google.android.apps.bard" to "gemini",
            "com.google.android.googlequicksearchbox" to "google",
            "com.google.android.keep" to "notes",
            "com.google.android.deskclock" to "clock",
            "com.android.deskclock" to "clock",
        )

        val PRIVILEGED_PERMISSIONS = arrayOf(
            Manifest.permission.WRITE_SECURE_SETTINGS,
            Manifest.permission.MANAGE_USERS,
            Manifest.permission.INTERACT_ACROSS_USERS_FULL,
            Manifest.permission.INSTALL_PACKAGES,
            Manifest.permission.DELETE_PACKAGES,
            Manifest.permission.GRANT_RUNTIME_PERMISSIONS,
            Manifest.permission.MANAGE_DOCUMENTS,
            Manifest.permission.MASTER_CLEAR,
            Manifest.permission.MANAGE_DEVICE_ADMINS,
            Manifest.permission.CONTROL_KEYGUARD,
        )

        val PRIVATE_CONTENT_CATEGORIES = setOf(
            ApplicationInfo.CATEGORY_SOCIAL,
            ApplicationInfo.CATEGORY_IMAGE,
            ApplicationInfo.CATEGORY_PRODUCTIVITY,
        )
    }
}
