package app.sliver.core.config

import app.sliver.core.weather.samePlace

/** Bounds shared by config normalization and the settings sliders. */
object ConfigLimits {
    const val CLOCK_TEXT_SIZE_MIN_SP = 24f
    const val CLOCK_TEXT_SIZE_MAX_SP = 160f
    const val LIST_TEXT_SIZE_MIN_SP = 12f
    const val LIST_TEXT_SIZE_MAX_SP = 40f
    const val LABEL_TEXT_SIZE_MIN_SP = 8f
    const val LABEL_TEXT_SIZE_MAX_SP = 20f
    const val ICON_LETTER_SIZE_MIN_SP = 8f
    const val ICON_LETTER_SIZE_MAX_SP = 48f
    const val WEIGHT_MIN = 100
    const val WEIGHT_MAX = 900
    const val LETTER_SPACING_MIN_EM = -0.1f
    const val LETTER_SPACING_MAX_EM = 0.5f
    const val ICON_SIZE_MIN_DP = 32f
    const val ICON_SIZE_MAX_DP = 96f
    const val ICON_CORNER_MIN_PERCENT = 0
    const val ICON_CORNER_MAX_PERCENT = 50
    const val ICON_BORDER_MIN_DP = 0f
    const val ICON_BORDER_MAX_DP = 4f
    const val BORDER_ALPHA_MIN = 0f
    const val BORDER_ALPHA_MAX = 1f
    const val WALLPAPER_DIM_MIN = 0f
    const val WALLPAPER_DIM_MAX = 1f
    const val ICON_LETTER_COUNT_MIN = 1
    const val ICON_LETTER_COUNT_MAX = 2
    const val DRAWER_COLUMNS_MIN = 3
    const val DRAWER_COLUMNS_MAX = 6
    const val DRAWER_AUTO_LAUNCH_BEST_CHARS_MIN = 3
    const val DRAWER_AUTO_LAUNCH_BEST_CHARS_MAX = 5
    const val TOP_ROW_COUNT_MIN = 3
    const val TOP_ROW_COUNT_MAX = 8
    const val WALLPAPER_QUERY_MAX_LENGTH = 100
    const val WEATHER_PLACES_MAX = 8
}

fun Place.isValid(): Boolean =
    name.isNotBlank() && latitude in -90.0..90.0 && longitude in -180.0..180.0

/** Returns a copy whose text metrics, sizes and topology fit the supported limits. */
fun LauncherConfig.normalized(): LauncherConfig = copy(
    style = style.normalized(),
    clock = clock.copy(text = clock.text.normalized(
        ConfigLimits.CLOCK_TEXT_SIZE_MIN_SP,
        ConfigLimits.CLOCK_TEXT_SIZE_MAX_SP,
        ClockConfig().text,
    )),
    drawer = drawer.normalized(),
    hidden = hidden.normalized(),
    weather = weather.normalized(),
    topRow = topRow.copy(
        count = topRow.count.coerceIn(ConfigLimits.TOP_ROW_COUNT_MIN, ConfigLimits.TOP_ROW_COUNT_MAX),
    ),
    wallpaper = wallpaper.normalized(),
    stats = stats.distinct(),
    favorites = favorites.distinct(),
    overrides = overrides.distinctBy { it.key },
    bindings = bindings.asReversed().distinctBy { it.trigger }.asReversed(),
)

private fun StyleSpec.normalized(): StyleSpec {
    val default = StyleSpec()
    return copy(
        wallpaperDim = wallpaperDim.bounded(
            ConfigLimits.WALLPAPER_DIM_MIN,
            ConfigLimits.WALLPAPER_DIM_MAX,
            default.wallpaperDim,
        ),
        icon = icon.normalized(default.icon),
        label = label.normalized(
            ConfigLimits.LABEL_TEXT_SIZE_MIN_SP,
            ConfigLimits.LABEL_TEXT_SIZE_MAX_SP,
            default.label,
        ),
        list = list.normalized(
            ConfigLimits.LIST_TEXT_SIZE_MIN_SP,
            ConfigLimits.LIST_TEXT_SIZE_MAX_SP,
            default.list,
        ),
    )
}

private fun IconSpec.normalized(default: IconSpec = IconSpec()): IconSpec = copy(
    sizeDp = sizeDp.bounded(ConfigLimits.ICON_SIZE_MIN_DP, ConfigLimits.ICON_SIZE_MAX_DP, default.sizeDp),
    cornerPercent = cornerPercent.coerceIn(
        ConfigLimits.ICON_CORNER_MIN_PERCENT,
        ConfigLimits.ICON_CORNER_MAX_PERCENT,
    ),
    borderDp = borderDp.bounded(ConfigLimits.ICON_BORDER_MIN_DP, ConfigLimits.ICON_BORDER_MAX_DP, default.borderDp),
    borderAlpha = borderAlpha.bounded(ConfigLimits.BORDER_ALPHA_MIN, ConfigLimits.BORDER_ALPHA_MAX, default.borderAlpha),
    letterCount = letterCount.coerceIn(ConfigLimits.ICON_LETTER_COUNT_MIN, ConfigLimits.ICON_LETTER_COUNT_MAX),
    letter = letter.normalized(
        ConfigLimits.ICON_LETTER_SIZE_MIN_SP,
        ConfigLimits.ICON_LETTER_SIZE_MAX_SP,
        default.letter,
    ),
)

private fun DrawerConfig.normalized(): DrawerConfig = copy(
    columns = columns.coerceIn(ConfigLimits.DRAWER_COLUMNS_MIN, ConfigLimits.DRAWER_COLUMNS_MAX),
    autoLaunchBestChars = autoLaunchBestChars.coerceIn(
        ConfigLimits.DRAWER_AUTO_LAUNCH_BEST_CHARS_MIN,
        ConfigLimits.DRAWER_AUTO_LAUNCH_BEST_CHARS_MAX,
    ),
)

private fun WeatherConfig.normalized(): WeatherConfig = copy(
    place = place?.takeIf { it.isValid() },
    places = places.normalizedPlaces(),
)

private fun List<Place>.normalizedPlaces(): List<Place> {
    val result = mutableListOf<Place>()
    for (place in this) {
        if (!place.isValid() || result.any { samePlace(it, place) }) continue
        result += place
        if (result.size == ConfigLimits.WEATHER_PLACES_MAX) break
    }
    return result
}

private fun WallpaperConfig.normalized(): WallpaperConfig = copy(
    sources = sources.ifEmpty { setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE) },
    query = query.trim().take(ConfigLimits.WALLPAPER_QUERY_MAX_LENGTH),
    folder = folder?.takeIf { it.isNotBlank() },
)

private fun HiddenConfig.normalized(): HiddenConfig = copy(
    secretWord = secretWord.trim(),
    drawer = drawer?.normalized(),
)

private fun TextSpec.normalized(minSp: Float, maxSp: Float, default: TextSpec): TextSpec = copy(
    sizeSp = sizeSp.bounded(minSp, maxSp, default.sizeSp),
    weight = weight.coerceIn(ConfigLimits.WEIGHT_MIN, ConfigLimits.WEIGHT_MAX),
    letterSpacingEm = letterSpacingEm.bounded(
        ConfigLimits.LETTER_SPACING_MIN_EM,
        ConfigLimits.LETTER_SPACING_MAX_EM,
        default.letterSpacingEm,
    ),
)

private fun Float.bounded(min: Float, max: Float, default: Float): Float =
    if (isNaN()) default else coerceIn(min, max)
