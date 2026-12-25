package app.sliver.core.weather

import app.sliver.core.config.ConfigLimits
import app.sliver.core.config.Place
import app.sliver.core.config.WeatherConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacesTest {
    private val cluj = Place("Cluj-Napoca", 46.7667, 23.6)
    private val iasi = Place("Iasi", 47.1585, 27.6014)
    private val bucharest = Place("Bucharest", 44.4268, 26.1025)

    private fun cities(count: Int = 8): List<Place> =
        (1..count).map { Place("City $it", it.toDouble(), it.toDouble()) }

    @Test fun samePlaceMatchesTrimmedCaseInsensitiveNameWithin25Km() {
        assertTrue(samePlace(cluj, Place("Cluj-Napoca", 46.7667, 23.6)))
        assertTrue(samePlace(cluj, Place("  cluj-napoca ", 46.77, 23.61)))
        assertTrue(samePlace(cluj, Place("CLUJ-NAPOCA", 46.7667, 23.6)))
        // 0.22 degrees of latitude is about 24.5 km; 0.23 is about 25.6 km.
        assertTrue(samePlace(cluj, Place("Cluj-Napoca", 46.7667 + 0.22, 23.6)))
        assertFalse(samePlace(cluj, Place("Cluj-Napoca", 46.7667 + 0.23, 23.6)))
        assertFalse(samePlace(cluj, Place("Turda", 46.7667, 23.6)))
        assertFalse(samePlace(cluj, Place("Cluj-Napoca", 46.7667 + 0.3, 23.6)))
        assertFalse(samePlace(cluj, Place("Cluj-Napoca", 46.7667, 23.6 + 0.4)))
    }

    @Test fun choosePlaceSetsActiveDisablesAutoAndPrependsNewPlace() {
        val config = WeatherConfig(auto = true, place = cluj, places = listOf(cluj, iasi))
        val chosen = config.choosePlace(bucharest)
        assertEquals(bucharest, chosen.place)
        assertFalse(chosen.auto)
        assertEquals(listOf(bucharest, cluj, iasi), chosen.places)
    }

    @Test fun choosePlaceKeepsKnownPlacePositionWithoutDuplicate() {
        val config = WeatherConfig(places = listOf(cluj, iasi, bucharest))
        val picked = Place("  iasi ", 47.16, 27.61)
        val chosen = config.choosePlace(picked)
        assertEquals(picked, chosen.place)
        assertFalse(chosen.auto)
        assertEquals(listOf(cluj, iasi, bucharest), chosen.places)

        val full = WeatherConfig(auto = true, places = cities())
        val existing = full.choosePlace(cities()[2])
        assertEquals(cities(), existing.places)
        assertFalse(existing.auto)
    }

    @Test fun choosePlaceCapsHistoryByDroppingLowestEntry() {
        val existing = cities()
        val fresh = Place("Fresh", 50.0, 50.0)
        val chosen = WeatherConfig(places = existing).choosePlace(fresh)
        assertEquals(ConfigLimits.WEATHER_PLACES_MAX, chosen.places.size)
        assertEquals(listOf(fresh) + existing.take(ConfigLimits.WEATHER_PLACES_MAX - 1), chosen.places)
    }

    @Test fun detectedPlaceIsNoOpUnlessAuto() {
        val off = WeatherConfig(auto = false, place = cluj, places = listOf(cluj))
        assertEquals(off, off.detectedPlace(bucharest, remember = true))
        assertEquals(off, off.detectedPlace(bucharest, remember = false))
        assertEquals(listOf(cluj), off.detectedPlace(bucharest, remember = true).places)
    }

    @Test fun detectedPlaceSetsActiveAndRemembersOnlyWhenAsked() {
        val on = WeatherConfig(auto = true, place = cluj, places = listOf(cluj))
        val forgotten = on.detectedPlace(iasi, remember = false)
        assertEquals(iasi, forgotten.place)
        assertTrue(forgotten.auto)
        assertEquals(listOf(cluj), forgotten.places)

        val remembered = on.detectedPlace(iasi, remember = true)
        assertEquals(iasi, remembered.place)
        assertTrue(remembered.auto)
        assertEquals(listOf(iasi, cluj), remembered.places)

        val ordered = WeatherConfig(auto = true, places = listOf(cluj, iasi, bucharest))
        val known = ordered.detectedPlace(Place("  iasi ", 47.16, 27.61), remember = true)
        assertEquals(ordered.places, known.places)
    }

    @Test fun detectedPlaceCapsHistoryByDroppingLowestEntry() {
        val existing = cities()
        val fresh = Place("Fresh", 50.0, 50.0)
        val detected = WeatherConfig(auto = true, places = existing).detectedPlace(fresh, remember = true)
        assertEquals(ConfigLimits.WEATHER_PLACES_MAX, detected.places.size)
        assertEquals(listOf(fresh) + existing.take(ConfigLimits.WEATHER_PLACES_MAX - 1), detected.places)
    }

    @Test fun movePlaceSwapsUpAndDownAndKeepsActive() {
        val config = WeatherConfig(auto = true, place = iasi, places = listOf(cluj, iasi, bucharest))
        assertEquals(listOf(iasi, cluj, bucharest), config.movePlace(cluj, 1).places)
        assertEquals(listOf(cluj, bucharest, iasi), config.movePlace(iasi, 1).places)
        assertEquals(listOf(iasi, cluj, bucharest), config.movePlace(iasi, -1).places)
        val moved = config.movePlace(Place("  CLUJ-NAPOCA ", 46.77, 23.61), 1)
        assertEquals(listOf(iasi, cluj, bucharest), moved.places)
        assertEquals(iasi, moved.place)
        assertTrue(moved.auto)
    }

    @Test fun movePlaceIsNoOpAtEndsWhenMissingOrUnknownDirection() {
        val config = WeatherConfig(place = iasi, places = listOf(cluj, iasi, bucharest))
        assertEquals(config, config.movePlace(cluj, -1))
        assertEquals(config, config.movePlace(bucharest, 1))
        assertEquals(config, config.movePlace(Place("Elsewhere", 1.0, 1.0), 1))
        assertEquals(config, config.movePlace(iasi, 0))
        assertEquals(config, config.movePlace(iasi, 2))
        assertEquals(config, config.movePlace(iasi, -2))
    }

    @Test fun removePlaceDeletesAndMovesActiveToFirstRemainingWhenAutoOff() {
        val manual = WeatherConfig(auto = false, place = iasi, places = listOf(cluj, iasi, bucharest))
        val removedActive = manual.removePlace(iasi)
        assertEquals(listOf(cluj, bucharest), removedActive.places)
        assertEquals(cluj, removedActive.place)
        assertFalse(removedActive.auto)

        val removedOther = manual.removePlace(bucharest)
        assertEquals(listOf(cluj, iasi), removedOther.places)
        assertEquals(iasi, removedOther.place)

        val removedEquivalent = manual.removePlace(Place("  IASI ", 47.16, 27.61))
        assertEquals(listOf(cluj, bucharest), removedEquivalent.places)
        assertEquals(cluj, removedEquivalent.place)

        val only = WeatherConfig(place = cluj, places = listOf(cluj)).removePlace(cluj)
        assertTrue(only.places.isEmpty())
        assertNull(only.place)
        assertFalse(only.auto)
    }

    @Test fun removePlaceKeepsActiveWhenAutoIsOnOrPlaceIsNotActive() {
        val autoOn = WeatherConfig(auto = true, place = iasi, places = listOf(cluj, iasi, bucharest))
        val removed = autoOn.removePlace(iasi)
        assertEquals(listOf(cluj, bucharest), removed.places)
        assertEquals(iasi, removed.place)
        assertTrue(removed.auto)

        val activeElsewhere = WeatherConfig(place = bucharest, places = listOf(cluj, iasi))
        val removedOther = activeElsewhere.removePlace(cluj)
        assertEquals(listOf(iasi), removedOther.places)
        assertEquals(bucharest, removedOther.place)
        assertFalse(removedOther.auto)

        val lastOther = WeatherConfig(place = bucharest, places = listOf(cluj))
        val drained = lastOther.removePlace(cluj)
        assertTrue(drained.places.isEmpty())
        assertEquals(bucharest, drained.place)
    }
}
