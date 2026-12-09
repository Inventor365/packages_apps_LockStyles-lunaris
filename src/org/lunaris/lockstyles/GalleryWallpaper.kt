package org.lunaris.lockstyles

import org.json.JSONArray
import org.json.JSONObject
import org.lunaris.clockmaker.ClockDesign
import org.lunaris.lockstyles.settings.ExtraInfoSettings
import org.lunaris.lockstyles.settings.PresetSettings

/** Everything needed to draw one gallery wallpaper; kept as JSON in [GalleryStore]. */
data class GalleryWallpaper(
    val kind: Kind,
    /** Style within the kind: palette, planet, emoji layout, filter... */
    val variant: Int = 0,
    val colors: List<Int> = emptyList(),
    /** Photos copied into the app's files, so the wallpaper service can always read them. */
    val photos: List<String> = emptyList(),
    val emojis: String = "",
    val shuffle: Shuffle = Shuffle.ON_LOCK,
    /** Whether the photo's subject is lifted above the clock (SystemUI depth wallpaper). */
    val depth: Boolean = false,
    /** A [GalleryEffect] ordinal, for photos. */
    val effect: Int = 0,
    val interval: Int = DEFAULT_INTERVAL,
) {
    enum class Kind(val live: Boolean) {
        COLOUR(false),
        BUBBLES(true),
        STRIPES(false),
        WAVES(true),
        PETALS(false),
        ASTRONOMY(true),
        WEATHER(true),
        EMOJI(false),
        KALEIDOSCOPE(false),
        PHOTO(false),
        SHUFFLE(true),
        /** Bundled images: [GalleryRenderer.PAPERS]. */
        PAPER(false),
        WEB(true),
    }

    enum class Shuffle { ON_TAP, ON_LOCK, TIMER, DAILY }

    val shuffles: Boolean
        get() = kind == Kind.SHUFFLE || kind == Kind.WEB

    val intervalMs: Long
        get() = interval.coerceAtLeast(1) * 60_000L

    /** Moves from frame to frame, rather than changing now and then. */
    val isAnimated: Boolean
        get() = kind == Kind.BUBBLES || kind == Kind.WEATHER

    fun toJson(): JSONObject =
        JSONObject()
            .put("kind", kind.name)
            .put("variant", variant)
            .put("colors", JSONArray(colors))
            .put("photos", JSONArray(photos))
            .put("emojis", emojis)
            .put("shuffle", shuffle.name)
            .put("depth", depth)
            .put("effect", effect)
            .apply { if (shuffles) put("interval", interval) }

    companion object {
        const val ASTRO_EARTH = 0
        const val ASTRO_EARTH_DETAIL = 1
        const val ASTRO_MOON = 2
        const val ASTRO_MOON_DETAIL = 3
        const val ASTRO_SOLAR = 4
        const val ASTRO_MARS = 5

        const val COLOUR_VIBRANT = 0
        const val COLOUR_TONE = 1
        const val COLOUR_DEEP = 2
        const val COLOUR_SOLID = 3
        const val COLOUR_GRADIENT = 4

        const val FILTER_NATURAL = 0
        const val FILTER_MONO = 1
        const val FILTER_DUOTONE = 2
        const val FILTER_WASH = 3

        const val EMOJI_SMALL = 0
        const val EMOJI_MEDIUM = 1
        const val EMOJI_LARGE = 2
        const val EMOJI_RINGS = 3
        const val EMOJI_SPIRAL = 4

        const val DEFAULT_INTERVAL = 60
        val INTERVALS = listOf(5, 15, 30, 60, 180, 360)

        fun fromJson(json: JSONObject): GalleryWallpaper {
            val colors = json.optJSONArray("colors") ?: JSONArray()
            val photos = json.optJSONArray("photos") ?: JSONArray()
            val hourly = json.optString("shuffle") == "HOURLY"
            return GalleryWallpaper(
                kind = Kind.valueOf(json.getString("kind")),
                variant = json.optInt("variant"),
                colors = List(colors.length()) { colors.getInt(it) },
                photos = List(photos.length()) { photos.getString(it) },
                emojis = json.optString("emojis"),
                shuffle = if (hourly) Shuffle.TIMER else
                    runCatching { Shuffle.valueOf(json.optString("shuffle")) }
                        .getOrDefault(Shuffle.ON_LOCK),
                depth = json.optBoolean("depth"),
                effect = json.optInt("effect"),
                interval = if (hourly) 60 else
                    json.optInt("interval", DEFAULT_INTERVAL).coerceIn(1, 24 * 60),
            )
        }
    }
}

/** How the home screen relates to the lock screen, like iOS's wallpaper pairs. */
enum class HomeStyle { PAIR, BLUR, COLOUR, GRADIENT, KEEP }

/** A saved lock screen: its wallpaper, the home screen that goes with it and its clock. */
data class LockScreen(
    val id: String,
    val wallpaper: GalleryWallpaper,
    val home: HomeStyle = HomeStyle.PAIR,
    val clock: ClockStyle = ClockStyle(),
    val extraInfo: ExtraInfoSettings = ExtraInfoSettings(),
    val dynamicClock: DynamicClockConfiguration? = null,
    val settings: PresetSettings? = null,
    val name: String? = null,
    val depthSubject: DepthSubject? = null,
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("wallpaper", wallpaper.toJson())
            .put("home", home.name)
            .put("clock", clock.toJson())
            .put("extra_info", extraInfo.toJson())
            .put("dynamic_clock", dynamicClock?.toJson() ?: JSONObject.NULL)
            .apply { settings?.let { put("settings", it.toJson()) } }
            .apply { name?.let { put("name", it) } }
            .apply { depthSubject?.let { put("depth_subject", it.toJson()) } }

    companion object {
        fun fromJson(json: JSONObject) =
            LockScreen(
                id = json.getString("id"),
                wallpaper = GalleryWallpaper.fromJson(json.getJSONObject("wallpaper")),
                home =
                    runCatching { HomeStyle.valueOf(json.optString("home")) }
                        .getOrDefault(HomeStyle.PAIR),
                clock = json.optJSONObject("clock")?.let(ClockStyle::fromJson) ?: ClockStyle(),
                extraInfo = json.optJSONObject("extra_info")?.let(ExtraInfoSettings::fromJson)
                    ?: ExtraInfoSettings(),
                dynamicClock = json.optJSONObject("dynamic_clock")?.let(DynamicClockConfiguration::fromJson),
                settings = json.optJSONObject("settings")?.let(PresetSettings::fromJson),
                name = if (json.isNull("name")) null else cleanName(json.optString("name")),
                depthSubject = json.optJSONObject("depth_subject")?.let(DepthSubject::fromJson),
            )

        const val MAX_NAME_LENGTH = 40

        fun limitName(name: String): String = if (name.length <= MAX_NAME_LENGTH) name
            else name.take(MAX_NAME_LENGTH).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }

        fun cleanName(name: String?): String? =
            name?.replace(Regex("\\s+"), " ")?.trim()?.let(::limitName)?.trim()?.takeIf { it.isNotEmpty() }
    }
}

/**
 * The lock screen clock as SystemUI's flex clock understands it. Null fields leave whatever the
 * device already has.
 */
data class ClockStyle(
    /** A custom clock style from Settings; 0 is SystemUI's own clock, styled below. */
    val face: Int = 0,
    /** Index into the flex clock's weight/width presets, thinnest last. */
    val preset: Int? = null,
    val rounded: Boolean = false,
    val color: Int? = null,
    val small: Boolean = false,
    /** Null preserves the current tuning for lock screens saved by older versions. */
    val tuning: CustomClocks.Tuning? = null,
    val design: ClockDesign? = null,
    val showOnHomeScreen: Boolean = false,
    val useSmallHomeClock: Boolean = false,
    val homeClockMainPageOnly: Boolean = false,
    val homeLayout: HomeClockLayout? = null,
    val font: String? = null,
    val stockAxes: Map<String, Float>? = null,
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("face", face)
            .put("preset", preset ?: JSONObject.NULL)
            .put("rounded", rounded)
            .put("color", color ?: JSONObject.NULL)
            .put("small", small)
            .put("tuning", tuning?.toJson() ?: JSONObject.NULL)
            .put("design", design?.toJson() ?: JSONObject.NULL)
            .put("home_screen", showOnHomeScreen)
            .put("home_small_clock", useSmallHomeClock)
            .put("home_main_page_only", homeClockMainPageOnly)
            .put("home_layout", homeLayout?.toJson() ?: JSONObject.NULL)
            .put("font", font ?: JSONObject.NULL)
            .put("stock_axes", stockAxes?.let { JSONObject(it) } ?: JSONObject.NULL)

    companion object {
        fun fromJson(json: JSONObject) =
            ClockStyle(
                face = json.optInt("face"),
                preset = if (json.isNull("preset")) null else json.optInt("preset"),
                rounded = json.optBoolean("rounded"),
                color = if (json.isNull("color")) null else json.optInt("color"),
                small = json.optBoolean("small"),
                tuning = json.optJSONObject("tuning")?.let(CustomClocks.Tuning::fromJson),
                design = json.optJSONObject("design")?.let { runCatching { ClockDesign.fromJson(it) }.getOrNull() },
                showOnHomeScreen = json.optBoolean("home_screen"),
                useSmallHomeClock = json.optBoolean("home_small_clock"),
                homeClockMainPageOnly = json.optBoolean("home_main_page_only"),
                homeLayout = json.optJSONObject("home_layout")?.let(HomeClockLayout::fromJson),
                font = json.optString("font").takeIf { it.isNotBlank() && it != "null" },
                stockAxes = json.optJSONObject("stock_axes")?.let { axes ->
                    axes.keys().asSequence().take(32).mapNotNull { key ->
                        axes.optDouble(key).toFloat().takeIf { it.isFinite() }?.let { key to it }
                    }.toMap()
                },
            )
    }
}

data class HomeClockLayout(
    val scale: Int = 100,
    val marginTop: Int = 15,
    val marginStart: Int = 0,
) {
    fun toJson() = JSONObject()
        .put("scale", scale)
        .put("margin_top", marginTop)
        .put("margin_start", marginStart)

    fun applyTo(tuning: CustomClocks.Tuning) = tuning.copy(
        scale = scale, marginTop = marginTop, marginStart = marginStart,
    )

    companion object {
        const val SIZE_SETTING = "lock_screen_home_clock_size"
        const val TOP_SETTING = "lock_screen_home_clock_margin_top"
        const val START_SETTING = "lock_screen_home_clock_margin_start"
        const val MAIN_PAGE_ONLY_SETTING = "lock_screen_home_clock_main_page_only"

        fun fromTuning(tuning: CustomClocks.Tuning, style: Int) = HomeClockLayout(
            scale = tuning.scale,
            marginTop = tuning.marginTop,
            marginStart = if (CustomClocks.supportsHorizontalMargin(style)) tuning.marginStart else 0,
        )

        fun fromJson(json: JSONObject) = HomeClockLayout(
            scale = json.optInt("scale", 100).coerceIn(25, 150),
            marginTop = json.optInt("margin_top", 15).coerceIn(0, 2000),
            marginStart = json.optInt("margin_start", 0).coerceIn(-2000, 2000),
        )
    }
}
