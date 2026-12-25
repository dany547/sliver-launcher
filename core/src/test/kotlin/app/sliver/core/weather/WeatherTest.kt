package app.sliver.core.weather

import app.sliver.core.config.Place
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherTest {
    private fun forecastJson(
        temperature: String = "7.0",
        code: String = "3",
        high: String = "9.0",
        low: String = "2.0",
    ) = """{"current":{"temperature_2m":$temperature,"weather_code":$code},""" +
        """"daily":{"temperature_2m_max":[$high],"temperature_2m_min":[$low]}}"""

    @Test
    fun forecastReadsCurrentAndTodaysRange() {
        val weather = WeatherCodec.forecast(forecastJson(), now = 1_234L)
        assertEquals(Weather(7.0, 3, 9.0, 2.0, 1_234L), weather)
    }

    @Test
    fun forecastRejectsMissingNullNonFiniteAndOutOfRangeValues() {
        val now = 99L
        val bad = listOf(
            "",
            "not json",
            "[]",
            "{}",
            """{"current":{"temperature_2m":7.0,"weather_code":3}}""",
            """{"daily":{"temperature_2m_max":[9.0],"temperature_2m_min":[2.0]}}""",
            """{"current":null,"daily":{"temperature_2m_max":[9.0],"temperature_2m_min":[2.0]}}""",
            """{"current":{"temperature_2m":7.0,"weather_code":3},"daily":null}""",
            forecastJson(temperature = "null"),
            forecastJson(temperature = "\"7\""),
            forecastJson(temperature = "NaN"),
            forecastJson(temperature = "1e999"),
            forecastJson(temperature = "100.1"),
            forecastJson(temperature = "-100.1"),
            forecastJson(code = "null"),
            forecastJson(code = "\"3\""),
            forecastJson(code = "-1"),
            forecastJson(code = "42"),
            forecastJson(code = "100"),
            forecastJson(high = "null"),
            forecastJson(high = "\"9\""),
            forecastJson(high = "1e999"),
            forecastJson(high = "101.0"),
            forecastJson(low = "null"),
            forecastJson(low = "-101.0"),
            forecastJson(high = ""),
            forecastJson(low = ""),
        )
        for (json in bad) assertNull(json, WeatherCodec.forecast(json, now))
    }

    @Test
    fun forecastReadsDaysAndUtcOffsetSkippingInvalidDays() {
        // The shape the real API returns: time inside daily is automatic,
        // it is not a variable that can be requested.
        val json = """{"utc_offset_seconds":3600,"current":{"time":"2026-01-05T10:00","interval":900,"temperature_2m":7.0,"weather_code":3},""" +
            """"daily":{"time":["2026-01-05","2026-01-06","2026-01-07","2026-01-08","2026-01-09","2026-02-30","2026-01-05"],""" +
            """"weather_code":[3,61,"1",0,95,3,1],"temperature_2m_max":[9.0,11.0,8.0,7.0,10.0,5.0,20.0],""" +
            """"temperature_2m_min":[2.0,4.0,1.0,0.0,3.0,1.0,-5.0]}}"""
        val weather = WeatherCodec.forecast(json, now = 42L)
        assertEquals(7.0, weather!!.temperature, 0.0)
        assertEquals(3_600, weather.utcOffsetSeconds)
        assertEquals(
            listOf(
                ForecastDay("2026-01-05", 3, 9.0, 2.0),
                ForecastDay("2026-01-06", 61, 11.0, 4.0),
                ForecastDay("2026-01-08", 0, 7.0, 0.0),
                ForecastDay("2026-01-09", 95, 10.0, 3.0),
            ),
            weather.days,
        )
    }

    @Test
    fun forecastStillWorksWhenDaysAreMissingOrUnusable() {
        val noDayArrays = WeatherCodec.forecast(forecastJson(), now = 7L)
        assertEquals(Weather(7.0, 3, 9.0, 2.0, 7L), noDayArrays)

        val noCodes = """{"current":{"temperature_2m":7.0,"weather_code":3},""" +
            """"daily":{"time":["2026-01-05"],"temperature_2m_max":[9.0],"temperature_2m_min":[2.0]}}"""
        assertEquals(emptyList<ForecastDay>(), WeatherCodec.forecast(noCodes, 7L)!!.days)

        val badOffset = """{"utc_offset_seconds":"7200","current":{"temperature_2m":7.0,"weather_code":3},""" +
            """"daily":{"temperature_2m_max":[9.0],"temperature_2m_min":[2.0]}}"""
        assertEquals(7.0, WeatherCodec.forecast(badOffset, 7L)!!.temperature, 0.0)
        assertEquals(0, WeatherCodec.forecast(badOffset, 7L)!!.utcOffsetSeconds)
    }

    @Test
    fun placeDateUsesTheOffsetAtThePlace() {
        // 22:30 UTC is already 00:30 the next day two hours east.
        val now = Instant.parse("2026-01-05T22:30:00Z").toEpochMilli()
        assertEquals(LocalDate.of(2026, 1, 5), placeDate(now, 0))
        assertEquals(LocalDate.of(2026, 1, 6), placeDate(now, 7_200))
        assertEquals(LocalDate.of(2026, 1, 5), placeDate(now, -7_200))
    }

    @Test
    fun upcomingDaysDropPastDaysAtThePlaceAndTakeAtMostFive() {
        val days = (4..10).map { day ->
            ForecastDay("2026-01-%02d".format(day), 3, 9.0 + day, day.toDouble())
        }
        val weather = Weather(7.0, 3, 9.0, 2.0, 0L, days, utcOffsetSeconds = 7_200)
        val beforeMidnightAtPlace = Instant.parse("2026-01-05T21:30:00Z").toEpochMilli()
        assertEquals(
            listOf("2026-01-05", "2026-01-06", "2026-01-07", "2026-01-08", "2026-01-09"),
            weather.upcomingDays(beforeMidnightAtPlace).map { it.date },
        )
        val afterMidnightAtPlace = Instant.parse("2026-01-05T22:30:00Z").toEpochMilli()
        assertEquals(
            listOf("2026-01-06", "2026-01-07", "2026-01-08", "2026-01-09", "2026-01-10"),
            weather.upcomingDays(afterMidnightAtPlace).map { it.date },
        )
    }

    @Test
    fun forecastAcceptsBoundaryValues() {
        val cold = WeatherCodec.forecast(forecastJson("-100.0", "0", "100.0", "-100.0"), 5L)
        assertEquals(Weather(-100.0, 0, 100.0, -100.0, 5L), cold)
    }

    @Test
    fun placesBuildReadableNamesAndKeepAtMostEight() {
        val items = (1..10).joinToString(",") { index ->
            """{"name":"City $index","latitude":${index.toDouble()},"longitude":${-index.toDouble()},"country":"Romania"}"""
        }
        val places = WeatherCodec.places("""{"results":[$items]}""")
        assertEquals(8, places.size)
        assertEquals(Place("City 1, Romania", 1.0, -1.0), places.first())
        assertEquals(Place("City 8, Romania", 8.0, -8.0), places.last())

        val cluj = WeatherCodec.places(
            """{"results":[{"name":"Cluj-Napoca","latitude":46.76667,"longitude":23.6,"country":"Romania"}]}""",
        )
        assertEquals(listOf(Place("Cluj-Napoca, Romania", 46.76667, 23.6)), cluj)
    }

    @Test
    fun placesIncludeRegionAndDropRepeatedParts() {
        val json = """{"results":[
            {"name":"Springfield","latitude":39.8,"longitude":-89.6,"admin1":"Illinois","country":"United States"},
            {"name":"Springfield","latitude":37.2,"longitude":-93.3,"admin1":"Missouri","country":"United States"},
            {"name":"Luxembourg","latitude":49.6,"longitude":6.1,"admin1":"Luxembourg","country":"Luxembourg"},
            {"name":"Paris","latitude":48.8,"longitude":2.3,"admin1":"  ","country":"France"},
            {"name":"Rome","latitude":41.9,"longitude":12.5,"admin1":"Lazio","country":null}
        ]}"""
        assertEquals(
            listOf(
                Place("Springfield, Illinois, United States", 39.8, -89.6),
                Place("Springfield, Missouri, United States", 37.2, -93.3),
                Place("Luxembourg", 49.6, 6.1),
                Place("Paris, France", 48.8, 2.3),
                Place("Rome, Lazio", 41.9, 12.5),
            ),
            WeatherCodec.places(json),
        )
    }

    @Test
    fun placesSkipUnusableEntriesWithoutThrowing() {
        val json = """{"results":[
            {"name":"Good","latitude":1.0,"longitude":2.0},
            {"name":null,"latitude":1.0,"longitude":2.0},
            {"name":"","latitude":1.0,"longitude":2.0},
            {"name":"String latitude","latitude":"1.0","longitude":2.0},
            {"name":"North of range","latitude":91.0,"longitude":2.0},
            {"name":"Infinite","latitude":1e999,"longitude":2.0},
            {"name":7,"latitude":1.0,"longitude":2.0},
            {"name":"Missing longitude","latitude":1.0},
            null
        ]}"""
        assertEquals(listOf(Place("Good", 1.0, 2.0)), WeatherCodec.places(json))
        assertTrue(WeatherCodec.places("").isEmpty())
        assertTrue(WeatherCodec.places("not json").isEmpty())
        assertTrue(WeatherCodec.places("null").isEmpty())
        assertTrue(WeatherCodec.places("{}").isEmpty())
        assertTrue(WeatherCodec.places("""{"results":null}""").isEmpty())
    }

    @Test
    fun placesFallBackToAdminAreaWhenCountryIsMissing() {
        val places = WeatherCodec.places(
            """{"results":[{"name":"Springfield","latitude":39.8,"longitude":-89.6,"admin1":"Illinois"}]}""",
        )
        assertEquals(listOf(Place("Springfield, Illinois", 39.8, -89.6)), places)
    }
}
