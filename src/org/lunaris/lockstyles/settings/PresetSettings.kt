/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles.settings

import android.content.Context
import org.json.JSONObject

data class PresetSettings(private val values: Map<String, String?> = emptyMap()) {
    val isEmpty: Boolean get() = values.isEmpty()

    fun toJson(): JSONObject = JSONObject().also { json ->
        ENTRIES.forEach { entry ->
            if (entry.setting.key in values) json.put(entry.setting.key, values[entry.setting.key] ?: JSONObject.NULL)
        }
    }

    fun apply(context: Context) {
        ENTRIES.forEach { entry ->
            if (entry.setting.key in values) entry.setting.putString(context, values[entry.setting.key])
        }
    }

    fun mergedWith(changes: PresetSettings) = PresetSettings(values + changes.values)

    fun int(setting: LockSetting.Num): Int? = values[setting.key]?.toIntOrNull()

    private class Entry(val setting: LockSetting<*>, val sanitize: (String) -> String?)

    companion object {
        private val SLOTS = Regex("[a-z0-9_]{1,32}(,[a-z0-9_]{1,32}){0,7}")

        private fun bool(setting: LockSetting.Bool) = Entry(setting) { value ->
            value.trim().toIntOrNull()?.let { if (it != 0) "1" else "0" }
        }

        private fun number(setting: LockSetting.Num, range: IntRange) = Entry(setting) { value ->
            value.trim().toIntOrNull()?.coerceIn(range)?.toString()
        }

        private fun slots(setting: LockSetting.Text) = Entry(setting) { value ->
            value.trim().takeIf { SLOTS.matches(it) }
        }

        private val ENTRIES = listOf(
            bool(Keys.INFO_WIDGETS),
            bool(Keys.WIDGETS),
            Entry(Keys.WIDGETS_STYLE) { value -> value.trim().toIntOrNull()?.takeIf { it in 0..15 }?.toString() },
            slots(Keys.WIDGETS_MAIN),
            slots(Keys.WIDGETS_EXTRAS),
            bool(Keys.DEPTH_SPATIAL),
            number(Keys.DEPTH_SPATIAL_SENSITIVITY, 0..100),
            number(Keys.DEPTH_OPACITY, 1..100),
            number(Keys.DEPTH_OFFSET_X, -200..200),
            number(Keys.DEPTH_OFFSET_Y, -200..200),
            number(Keys.DEPTH_BOTTOM_FADE, 0..600),
            number(Keys.DEPTH_FADE_CURVE, 0..100),
            number(Keys.DEPTH_BOTTOM_INSET, 0..400),
        )

        fun load(context: Context) = PresetSettings(ENTRIES.associate { it.setting.key to it.setting.getString(context) })

        fun fromJson(json: JSONObject) = PresetSettings(buildMap {
            ENTRIES.forEach { entry ->
                val key = entry.setting.key
                when {
                    !json.has(key) -> Unit
                    json.isNull(key) -> put(key, null)
                    else -> entry.sanitize(json.optString(key))?.let { put(key, it) }
                }
            }
        })

        fun changes(before: PresetSettings, after: PresetSettings) =
            PresetSettings(after.values.filter { (key, value) -> key !in before.values || before.values[key] != value })
    }
}
