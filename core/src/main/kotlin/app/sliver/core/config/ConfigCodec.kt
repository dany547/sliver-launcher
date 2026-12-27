package app.sliver.core.config

import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.weather.samePlace
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

object ConfigCodec {
    private const val FIRST_SCHEMA_VERSION = 1
    private const val SUPPORTED_SCHEMA_VERSION = 3

    /**
     * Ordered migrations on the raw config object. Index i upgrades schema version i + 1
     * to i + 2; the next schema version adds its step here.
     */
    private val migrations: List<(JsonObject) -> JsonObject> = listOf(::migrateV1ToV2, ::migrateV2ToV3)

    private val format = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = true
    }

    fun encode(config: LauncherConfig): String =
        format.encodeToString(LauncherConfig.serializer(), config.normalized())

    fun decode(json: String): LauncherConfig? = try {
        val element = format.parseToJsonElement(json)
        val source = element as? JsonObject ?: return null
        val migrated = migrate(source) ?: return null
        format.decodeFromJsonElement(LauncherConfig.serializer(), sanitize(migrated)).normalized()
    } catch (_: Exception) {
        null
    }

    private fun migrate(source: JsonObject): JsonObject? {
        val rawVersion = source["schemaVersion"]
        val version = when {
            rawVersion == null -> FIRST_SCHEMA_VERSION
            rawVersion is JsonPrimitive && !rawVersion.isString -> rawVersion.intOrNull ?: return null
            else -> return null
        }
        if (version > SUPPORTED_SCHEMA_VERSION) return null

        var current = source
        var at = version
        while (at < SUPPORTED_SCHEMA_VERSION) {
            val step = migrations.getOrNull(at - 1) ?: return null
            current = step(current)
            at++
        }
        return JsonObject(current + ("schemaVersion" to JsonPrimitive(SUPPORTED_SCHEMA_VERSION)))
    }

    /**
     * Removes values that would abort deserialization but have a safe fallback: unknown enum
     * names fall back to their declared default, and invalid bindings are dropped one by one.
     */
    private fun sanitize(source: JsonObject): JsonObject {
        var result = source
        val defaultStyle = StyleSpec()
        result = result.mapObject("style") { style ->
            style
                .withEnum("theme", ThemeMode.entries)
                .mapObject("icon") { icon ->
                    icon.withEnum("fill", IconFill.entries)
                        .mapObject("letter") { letter ->
                            letter.withTextDefaults(defaultStyle.icon.letter)
                                .withEnum("font", FontChoice.entries)
                        }
                }
                .mapObject("label") { label ->
                    label.withTextDefaults(defaultStyle.label).withEnum("font", FontChoice.entries)
                }
                .mapObject("list") { list ->
                    list.withTextDefaults(defaultStyle.list).withEnum("font", FontChoice.entries)
                }
        }
        result = result.mapObject("clock") { clock ->
            clock
                .withEnum("align", HorizontalAlign.entries)
                .mapObject("text") { text ->
                    text.withTextDefaults(ClockConfig().text).withEnum("font", FontChoice.entries)
                }
        }
        result = result.mapObject("drawer") { it.drawerEnums() }
        result = result.mapObject("hidden") { hidden ->
            hidden.mapObject("drawer") { it.drawerEnums() }
        }
        result = result
            .withBoolean("onboarded")
            .withBoolean("folders")
            .withBoolean("notificationDots")
            .withObjectOrDrop("weather")
            .withObjectOrDrop("topRow")
            .withObjectOrDrop("wallpaper")
            .withObjectOrDrop("updates")
        result = result.mapObject("weather") { weather ->
            weather
                .withBoolean("visible")
                .withBoolean("auto")
                .withEnum("unit", TemperatureUnit.entries)
                .withPlace()
                .withPlaces()
        }
        result = result.mapObject("topRow") { topRow ->
            topRow
                .withEnum("mode", TopRowMode.entries)
                .withInt("count")
        }
        result = result.mapObject("wallpaper") { it.sanitizeWallpaper() }
        result = result.mapObject("updates") { it.withEnumTolerant("mode", UpdateMode.entries) }
        result = result.withStatList()

        val bindings = result["bindings"]
        if (bindings is JsonArray) {
            val valid = bindings.mapNotNull { element ->
                if (element !is JsonObject) return@mapNotNull null
                try {
                    format.decodeFromJsonElement(Binding.serializer(), element).let { element }
                } catch (_: Exception) {
                    null
                }
            }
            result = JsonObject(result + ("bindings" to JsonArray(valid)))
        }
        return result
    }

    /**
     * v1 -> v2: Wikimedia Commons joins the default sources. A saved selection of exactly
     * [OPENVERSE] (the old default) becomes [COMMONS, OPENVERSE]; every other explicit
     * selection, including a missing one, is left unchanged.
     */
    private fun migrateV1ToV2(source: JsonObject): JsonObject {
        val wallpaper = source["wallpaper"] as? JsonObject ?: return source
        val sources = wallpaper["sources"] as? JsonArray ?: return source
        val onlyOpenverse = sources.size == 1 &&
            (sources[0] as? JsonPrimitive)?.takeIf { it.isString }?.content == WallpaperSource.OPENVERSE.name
        if (!onlyOpenverse) return source
        val migrated = JsonObject(
            wallpaper + ("sources" to JsonArray(listOf(
                JsonPrimitive(WallpaperSource.COMMONS.name),
                JsonPrimitive(WallpaperSource.OPENVERSE.name),
            ))),
        )
        return JsonObject(source + ("wallpaper" to migrated))
    }

    /**
     * v2 -> v3: tapping the date opens the calendar unless the saved bindings already set a
     * DATE/TAP or HOME/TAP action (DATE inherits HOME). A missing bindings key uses the new default.
     */
    private fun migrateV2ToV3(source: JsonObject): JsonObject {
        val bindings = source["bindings"] as? JsonArray ?: return source
        val hasTap = bindings.any { element ->
            val binding = try {
                format.decodeFromJsonElement(Binding.serializer(), element)
            } catch (_: Exception) {
                null
            }
            binding?.trigger == Trigger(Zone.DATE, Gesture.TAP) ||
                binding?.trigger == Trigger(Zone.HOME, Gesture.TAP)
        }
        if (hasTap) return source
        val calendar = Binding(Trigger(Zone.DATE, Gesture.TAP), Action.OpenCalendar)
        val added = format.encodeToJsonElement(Binding.serializer(), calendar)
        return JsonObject(source + ("bindings" to JsonArray(bindings + added)))
    }

    private fun JsonObject.drawerEnums(): JsonObject =
        withEnum("layout", DrawerLayout.entries).withEnum("sort", SortMode.entries)
            .withBoolean("autoLaunchBest").withInt("autoLaunchBestChars")

    private fun JsonObject.withTextDefaults(default: TextSpec): JsonObject {
        var result = this
        if ("sizeSp" !in result) result = JsonObject(result + ("sizeSp" to JsonPrimitive(default.sizeSp)))
        if ("weight" !in result) result = JsonObject(result + ("weight" to JsonPrimitive(default.weight)))
        return result
    }

    private fun JsonObject.withObjectOrDrop(key: String): JsonObject {
        val value = this[key] ?: return this
        return if (value is JsonObject) this else JsonObject(this - key)
    }

    private fun JsonObject.withBoolean(key: String): JsonObject {
        val value = this[key] ?: return this
        val valid = value is JsonPrimitive && !value.isString &&
            (value.content == "true" || value.content == "false")
        return if (valid) this else JsonObject(this - key)
    }

    private fun JsonObject.withInt(key: String): JsonObject {
        val value = this[key] ?: return this
        val valid = value is JsonPrimitive && !value.isString && value.intOrNull != null
        return if (valid) this else JsonObject(this - key)
    }

    private fun JsonObject.withPlace(): JsonObject {
        val place = this["place"] ?: return this
        return if (validPlace(place)) this else JsonObject(this - "place")
    }

    private fun JsonObject.withPlaces(): JsonObject {
        val value = this["places"]
        if (value == null) {
            val place = this["place"] as? JsonObject ?: return this
            if (parsePlace(place) == null) return this
            return JsonObject(this + ("places" to JsonArray(listOf(place))))
        }
        if (value !is JsonArray) return JsonObject(this - "places")
        val seen = mutableListOf<Place>()
        val kept = mutableListOf<JsonElement>()
        for (element in value) {
            val place = parsePlace(element) ?: continue
            if (seen.any { samePlace(it, place) }) continue
            seen += place
            kept += element
            if (kept.size == ConfigLimits.WEATHER_PLACES_MAX) break
        }
        return JsonObject(this + ("places" to JsonArray(kept)))
    }

    private fun validPlace(element: JsonElement): Boolean =
        element is JsonNull || parsePlace(element) != null

    private fun parsePlace(element: JsonElement): Place? {
        val place = element as? JsonObject ?: return null
        val name = place["name"] as? JsonPrimitive ?: return null
        if (!name.isString) return null
        val latitude = (place["latitude"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: return null
        val longitude = (place["longitude"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: return null
        return Place(name.content, latitude, longitude).takeIf { it.isValid() }
    }

    private fun JsonObject.sanitizeWallpaper(): JsonObject =
        withBoolean("enabled")
            .withBoolean("wifiOnly")
            .withEnumTolerant("style", WallpaperStyle.entries)
            .withEnumTolerant("tone", WallpaperTone.entries)
            .withEnumTolerant("target", WallpaperTarget.entries)
            .withString("query")
            .withStringOrNull("folder")
            .withWallpaperSources()

    private fun JsonObject.withEnumTolerant(key: String, values: Collection<Enum<*>>): JsonObject {
        val value = this[key] ?: return this
        if (value !is JsonPrimitive || !value.isString) return JsonObject(this - key)
        return if (values.any { it.name == value.content }) this else JsonObject(this - key)
    }

    private fun JsonObject.withString(key: String): JsonObject {
        val value = this[key] ?: return this
        val valid = value is JsonPrimitive && value.isString
        return if (valid) this else JsonObject(this - key)
    }

    private fun JsonObject.withStringOrNull(key: String): JsonObject {
        val value = this[key] ?: return this
        if (value is JsonNull) return this
        val valid = value is JsonPrimitive && value.isString
        return if (valid) this else JsonObject(this - key)
    }

    private fun JsonObject.withWallpaperSources(): JsonObject {
        val value = this["sources"] ?: return this
        if (value !is JsonArray) return JsonObject(this - "sources")
        val valid = value.mapNotNull { element ->
            val primitive = element as? JsonPrimitive ?: return@mapNotNull null
            if (!primitive.isString) return@mapNotNull null
            val source = WallpaperSource.entries.firstOrNull { it.name == primitive.content } ?: return@mapNotNull null
            JsonPrimitive(source.name)
        }
        return JsonObject(this + ("sources" to JsonArray(valid)))
    }

    private fun JsonObject.withStatList(): JsonObject {
        val value = this["stats"] ?: return this
        if (value !is JsonArray) return JsonObject(this - "stats")
        val valid = value.mapNotNull { element ->
            val primitive = element as? JsonPrimitive ?: return@mapNotNull null
            if (!primitive.isString) return@mapNotNull null
            val kind = StatKind.entries.firstOrNull { it.name == primitive.content } ?: return@mapNotNull null
            JsonPrimitive(kind.name)
        }
        return JsonObject(this + ("stats" to JsonArray(valid)))
    }

    private fun JsonObject.withEnum(key: String, values: Collection<Enum<*>>): JsonObject {
        val value = this[key] ?: return this
        if (value !is JsonPrimitive || !value.isString) return this
        return if (values.any { it.name == value.content }) this else JsonObject(this - key)
    }

    private inline fun JsonObject.mapObject(key: String, transform: (JsonObject) -> JsonObject): JsonObject {
        val value = this[key]
        if (value !is JsonObject) return this
        val transformed = transform(value)
        return if (transformed === value) this else JsonObject(this + (key to transformed))
    }
}
