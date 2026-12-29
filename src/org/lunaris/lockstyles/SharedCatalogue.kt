/*
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.lockstyles

import org.json.JSONArray
import org.json.JSONObject

data class SharedDesign(
    val id: String,
    val name: String,
    val author: String,
    val description: String,
    val category: String,
    val tags: List<String>,
    val kind: Kind,
    val license: String,
    val file: String,
    val size: Long,
    val sha256: String,
    val preview: String,
    val previewSha256: String,
    val added: String,
    val featured: Boolean,
) {
    enum class Kind(val format: Int) {
        LOCKSCREEN(LockScreenArchive.VERSION),
        CLOCK(1),
    }

    fun matches(query: String): Boolean {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.all { word ->
            name.contains(word, ignoreCase = true) || author.contains(word, ignoreCase = true) ||
                tags.any { it.contains(word, ignoreCase = true) }
        }
    }
}

data class SharedCategory(val id: String, val name: String)

data class SharedCount(val downloads: Long, val stars: Long)

/** Published totals, and the stars of this phone that they already include. */
data class SharedStats(private val counts: Map<String, SharedCount>, private val included: Set<String>) {
    val ids: Set<String> get() = counts.keys

    fun of(id: String, starred: Boolean): SharedCount? {
        val count = counts[id] ?: return null
        val own = if (starred) 1L else 0L
        val counted = if (id in included) 1L else 0L
        return count.copy(stars = (count.stars + own - counted).coerceAtLeast(own))
    }

    companion object {
        private const val SCHEMA = 1
        val EMPTY = SharedStats(emptyMap(), emptySet())

        fun parse(text: String, included: Set<String>): SharedStats {
            val json = JSONObject(text)
            if (json.getInt("schema") > SCHEMA) return EMPTY
            val designs = json.getJSONObject("designs")
            val counts = mutableMapOf<String, SharedCount>()
            for (id in designs.keys()) {
                val entry = designs.optJSONObject(id) ?: continue
                counts[id] = SharedCount(entry.optLong("downloads").coerceAtLeast(0),
                    entry.optLong("stars").coerceAtLeast(0))
            }
            return SharedStats(counts, included)
        }
    }
}

class UnsupportedCatalogueException : Exception("Unsupported catalogue")

data class SharedCatalogue(
    val categories: List<SharedCategory>,
    val designs: List<SharedDesign>,
    val unsupported: Int,
) {
    companion object {
        const val SCHEMA = 1
        const val MAX_DESIGN_BYTES = 10L * 1024 * 1024
        private const val MAX_DESIGNS = 5000
        private const val MAX_CATEGORIES = 32
        private val ID = Regex("[a-z0-9]+(-[a-z0-9]+)*")
        private val SHA256 = Regex("[a-f0-9]{64}")

        fun parse(text: String): SharedCatalogue {
            val json = JSONObject(text)
            if (json.getInt("schema") > SCHEMA) throw UnsupportedCatalogueException()
            val array = json.getJSONArray("designs")
            var unsupported = 0
            val designs = mutableListOf<SharedDesign>()
            repeat(minOf(array.length(), MAX_DESIGNS)) { index ->
                val entry = array.optJSONObject(index) ?: return@repeat
                val kind = SharedDesign.Kind.entries.firstOrNull { it.name.lowercase() == entry.optString("kind") }
                if (kind == null || entry.optInt("format", Int.MAX_VALUE) > kind.format) unsupported++
                else design(entry, kind)?.let { designs += it }
            }
            val unique = designs.distinctBy { it.id }
                .sortedWith(compareByDescending<SharedDesign> { it.featured }
                    .thenByDescending { it.added }.thenBy { it.name.lowercase() })
            val used = unique.mapTo(mutableSetOf()) { it.category }
            return SharedCatalogue(
                categories(json.optJSONArray("categories") ?: JSONArray()).filter { it.id in used },
                unique, unsupported)
        }

        private fun categories(array: JSONArray): List<SharedCategory> =
            List(minOf(array.length(), MAX_CATEGORIES)) { array.optJSONObject(it) }.mapNotNull { entry ->
                val id = entry?.optString("id").orEmpty()
                val name = LockScreen.cleanName(entry?.optString("name"))
                if (ID.matches(id) && name != null) SharedCategory(id, name) else null
            }.distinctBy { it.id }

        private fun design(json: JSONObject, kind: SharedDesign.Kind): SharedDesign? {
            val id = json.optString("id")
            if (id.length > 64 || !ID.matches(id)) return null
            val name = LockScreen.cleanName(json.optString("name")) ?: return null
            val size = json.optLong("size")
            val sha256 = json.optString("sha256")
            val previewSha256 = json.optString("preview_sha256")
            if (size !in 1..MAX_DESIGN_BYTES || !SHA256.matches(sha256) || !SHA256.matches(previewSha256)) return null
            val tags = json.optJSONArray("tags") ?: JSONArray()
            return SharedDesign(
                id = id,
                name = name,
                author = LockScreen.cleanName(json.optString("author")).orEmpty(),
                description = json.optString("description").trim().take(200),
                category = json.optString("category"),
                tags = List(minOf(tags.length(), 8)) { tags.optString(it).take(24) }.filter { it.isNotBlank() },
                kind = kind,
                license = json.optString("license").take(24),
                file = "designs/$id/${if (kind == SharedDesign.Kind.CLOCK) "design.clock.zip" else "design.lockscreen.zip"}",
                size = size,
                sha256 = sha256,
                preview = "designs/$id/preview.webp",
                previewSha256 = previewSha256,
                added = json.optString("added").take(10),
                featured = json.optBoolean("featured"),
            )
        }
    }
}
