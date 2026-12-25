package app.sliver.core.weather

import app.sliver.core.config.ConfigLimits
import app.sliver.core.config.Place
import app.sliver.core.config.WeatherConfig
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_KM = 6371.0
private const val SAME_PLACE_RADIUS_KM = 25.0

fun samePlace(a: Place, b: Place): Boolean {
    if (!a.name.trim().equals(b.name.trim(), ignoreCase = true)) return false
    return distanceKm(a, b) <= SAME_PLACE_RADIUS_KM
}

fun WeatherConfig.choosePlace(place: Place): WeatherConfig =
    copy(place = place, auto = false, places = rememberedPlaces(place, place))

fun WeatherConfig.detectedPlace(place: Place, remember: Boolean): WeatherConfig {
    if (!auto) return this
    val places = if (remember) rememberedPlaces(place, place) else this.places
    return copy(place = place, places = places)
}

fun WeatherConfig.movePlace(place: Place, dir: Int): WeatherConfig {
    val index = places.indexOfFirst { samePlace(it, place) }
    if (index < 0) return this
    val target = when (dir) {
        -1 -> index - 1
        1 -> index + 1
        else -> return this
    }
    if (target !in places.indices) return this
    val moved = places.toMutableList()
    val item = moved.removeAt(index)
    moved.add(target, item)
    return copy(places = moved)
}

fun WeatherConfig.removePlace(place: Place): WeatherConfig {
    val remaining = places.filterNot { samePlace(it, place) }
    val wasActive = place.equalsPlace(this.place)
    val nextPlace = if (wasActive && !auto) remaining.firstOrNull() else this.place
    return copy(place = nextPlace, places = remaining)
}

private fun WeatherConfig.rememberedPlaces(place: Place, active: Place): List<Place> {
    val known = places.any { samePlace(it, place) }
    var updated = if (known) places else listOf(place) + places
    while (updated.size > ConfigLimits.WEATHER_PLACES_MAX) {
        val dropIndex = updated.indexOfLast { !samePlace(it, active) }
        if (dropIndex < 0) break
        updated = updated.filterIndexed { index, _ -> index != dropIndex }
    }
    return if (updated.size > ConfigLimits.WEATHER_PLACES_MAX) {
        updated.take(ConfigLimits.WEATHER_PLACES_MAX)
    } else {
        updated
    }
}

private fun Place.equalsPlace(other: Place?): Boolean = other != null && samePlace(this, other)

private fun distanceKm(a: Place, b: Place): Double {
    val lat1 = Math.toRadians(a.latitude)
    val lat2 = Math.toRadians(b.latitude)
    val deltaLat = lat2 - lat1
    val deltaLon = Math.toRadians(b.longitude - a.longitude)
    val sinLat = sin(deltaLat / 2)
    val sinLon = sin(deltaLon / 2)
    val h = sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon
    return 2 * EARTH_RADIUS_KM * asin(sqrt(h.coerceIn(0.0, 1.0)))
}
