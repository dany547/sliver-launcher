package app.sliver.core.config

import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.DefaultBindings
import app.sliver.core.model.AppKey
import kotlinx.serialization.Serializable

@Serializable enum class DrawerLayout { LIST, GRID }
@Serializable enum class SortMode { ALPHABETICAL, RECENTLY_INSTALLED }
@Serializable enum class ThemeMode { SYSTEM, LIGHT, DARK }
@Serializable enum class FontChoice { INTER, SYSTEM, MONOSPACE, SERIF }
@Serializable enum class HorizontalAlign { START, CENTER, END }
@Serializable enum class IconFill { TRANSPARENT, TINTED, SOLID }
@Serializable enum class TemperatureUnit { CELSIUS, FAHRENHEIT }
@Serializable enum class TopRowMode { OFF, RECENT, NEW }
@Serializable enum class StatKind { BATTERY, MEMORY, STORAGE, UPTIME }
@Serializable enum class UpdateMode { OFF, NOTIFY, AUTO }

@Serializable data class TextSpec(val font: FontChoice = FontChoice.INTER, val sizeSp: Float,
    val weight: Int, val letterSpacingEm: Float = 0f)
@Serializable data class IconSpec(val sizeDp: Float = 52f,
    val cornerPercent: Int = 50,
    val borderDp: Float = 1f,
    val borderAlpha: Float = 0.6f,
    val fill: IconFill = IconFill.TRANSPARENT,
    val letterCount: Int = 1,
    val letter: TextSpec = TextSpec(sizeSp = 20f, weight = 300))
@Serializable data class StyleSpec(val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false, val wallpaperDim: Float = 0.3f,
    val icon: IconSpec = IconSpec(),
    val label: TextSpec = TextSpec(sizeSp = 11f, weight = 300),
    val list: TextSpec = TextSpec(sizeSp = 20f, weight = 300))
@Serializable data class ClockConfig(val visible: Boolean = true, val showDate: Boolean = true,
    val use24h: Boolean? = null,
    val align: HorizontalAlign = HorizontalAlign.START,
    val text: TextSpec = TextSpec(sizeSp = 64f, weight = 200))
@Serializable data class DrawerConfig(val layout: DrawerLayout = DrawerLayout.LIST,
    val columns: Int = 4,
    val showLabels: Boolean = true, val sort: SortMode = SortMode.ALPHABETICAL,
    val searchVisible: Boolean = true, val autoKeyboard: Boolean = true,
    val autoLaunchSingle: Boolean = false, val letterRail: Boolean = true,
    val autoLaunchBest: Boolean = false, val autoLaunchBestChars: Int = 3)
@Serializable data class HiddenConfig(val apps: Set<AppKey> = emptySet(),
    val requireAuth: Boolean = false, val secretWord: String = "",
    val drawer: DrawerConfig? = null)
@Serializable data class Place(val name: String, val latitude: Double, val longitude: Double)
@Serializable data class WeatherConfig(val visible: Boolean = true, val place: Place? = null,
    val unit: TemperatureUnit = TemperatureUnit.CELSIUS,
    val auto: Boolean = false, val places: List<Place> = emptyList())
@Serializable data class TopRowConfig(val mode: TopRowMode = TopRowMode.OFF, val count: Int = 5)
@Serializable data class AppOverride(val key: AppKey, val label: String? = null, val glyph: String? = null)
enum class WallpaperSource { COMMONS, OPENVERSE, MET, FOLDER, GENERATED }
enum class WallpaperStyle { MINIMAL, NATURE, MOUNTAINS, OCEAN, CITY, ARCHITECTURE, SPACE, ABSTRACT, TEXTURE, CLASSIC_ART, CUSTOM }
/** AUTO follows the theme: dark images in the dark theme, light ones in the light theme. */
enum class WallpaperTone { AUTO, ANY, DARK, LIGHT, MONO, WARM, COOL }
enum class WallpaperTarget { HOME, LOCK, BOTH }
/** [query] is used only by the CUSTOM style; [folder] is a persisted document tree URI. */
@Serializable data class WallpaperConfig(val enabled: Boolean = false,
    val sources: Set<WallpaperSource> = setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE),
    val style: WallpaperStyle = WallpaperStyle.MINIMAL, val query: String = "",
    val tone: WallpaperTone = WallpaperTone.AUTO, val target: WallpaperTarget = WallpaperTarget.HOME,
    val wifiOnly: Boolean = true, val folder: String? = null)
@Serializable data class UpdateConfig(val mode: UpdateMode = UpdateMode.OFF)
@Serializable data class LauncherConfig(val schemaVersion: Int = 3,
    val style: StyleSpec = StyleSpec(), val clock: ClockConfig = ClockConfig(),
    val drawer: DrawerConfig = DrawerConfig(), val hidden: HiddenConfig = HiddenConfig(),
    val favorites: List<AppKey> = emptyList(),
    val overrides: List<AppOverride> = emptyList(),
    val bindings: List<Binding> = DefaultBindings,
    val onboarded: Boolean = false, val weather: WeatherConfig = WeatherConfig(),
    val topRow: TopRowConfig = TopRowConfig(), val folders: Boolean = false,
    val notificationDots: Boolean = false, val stats: List<StatKind> = emptyList(),
    val wallpaper: WallpaperConfig = WallpaperConfig(), val updates: UpdateConfig = UpdateConfig())
