package app.sliver.core.config

import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.DefaultBindings
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import app.sliver.core.gesture.actionFor
import app.sliver.core.model.AppKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigCodecTest {
    @Test fun limitsExposeContractBounds() {
        assertEquals(24f, ConfigLimits.CLOCK_TEXT_SIZE_MIN_SP)
        assertEquals(160f, ConfigLimits.CLOCK_TEXT_SIZE_MAX_SP)
        assertEquals(12f, ConfigLimits.LIST_TEXT_SIZE_MIN_SP)
        assertEquals(40f, ConfigLimits.LIST_TEXT_SIZE_MAX_SP)
        assertEquals(8f, ConfigLimits.LABEL_TEXT_SIZE_MIN_SP)
        assertEquals(20f, ConfigLimits.LABEL_TEXT_SIZE_MAX_SP)
        assertEquals(8f, ConfigLimits.ICON_LETTER_SIZE_MIN_SP)
        assertEquals(48f, ConfigLimits.ICON_LETTER_SIZE_MAX_SP)
        assertEquals(100, ConfigLimits.WEIGHT_MIN)
        assertEquals(900, ConfigLimits.WEIGHT_MAX)
        assertEquals(-0.1f, ConfigLimits.LETTER_SPACING_MIN_EM)
        assertEquals(0.5f, ConfigLimits.LETTER_SPACING_MAX_EM)
        assertEquals(32f, ConfigLimits.ICON_SIZE_MIN_DP)
        assertEquals(96f, ConfigLimits.ICON_SIZE_MAX_DP)
        assertEquals(0, ConfigLimits.ICON_CORNER_MIN_PERCENT)
        assertEquals(50, ConfigLimits.ICON_CORNER_MAX_PERCENT)
        assertEquals(0f, ConfigLimits.ICON_BORDER_MIN_DP)
        assertEquals(4f, ConfigLimits.ICON_BORDER_MAX_DP)
        assertEquals(0f, ConfigLimits.BORDER_ALPHA_MIN)
        assertEquals(1f, ConfigLimits.BORDER_ALPHA_MAX)
        assertEquals(0f, ConfigLimits.WALLPAPER_DIM_MIN)
        assertEquals(1f, ConfigLimits.WALLPAPER_DIM_MAX)
        assertEquals(1, ConfigLimits.ICON_LETTER_COUNT_MIN)
        assertEquals(2, ConfigLimits.ICON_LETTER_COUNT_MAX)
        assertEquals(3, ConfigLimits.DRAWER_COLUMNS_MIN)
        assertEquals(6, ConfigLimits.DRAWER_COLUMNS_MAX)
        assertEquals(3, ConfigLimits.DRAWER_AUTO_LAUNCH_BEST_CHARS_MIN)
        assertEquals(5, ConfigLimits.DRAWER_AUTO_LAUNCH_BEST_CHARS_MAX)
    }

    @Test fun encodeWritesSchemaVersionAndDefaults() {
        val encoded = ConfigCodec.encode(LauncherConfig())
        val root = Json.parseToJsonElement(encoded).jsonObject
        assertEquals(
            setOf(
                "schemaVersion", "style", "clock", "drawer", "hidden", "favorites", "overrides", "bindings",
                "onboarded", "weather", "topRow", "folders", "notificationDots", "stats", "wallpaper",
                "updates",
            ),
            root.keys,
        )
        assertEquals("3", root["schemaVersion"]!!.jsonPrimitive.content)
        assertEquals(
            setOf("theme", "dynamicColor", "wallpaperDim", "icon", "label", "list"),
            root["style"]!!.jsonObject.keys,
        )
        assertEquals("SYSTEM", root["style"]!!.jsonObject["theme"]!!.jsonPrimitive.content)
        assertEquals("LIST", root["drawer"]!!.jsonObject["layout"]!!.jsonPrimitive.content)
        assertEquals("4", root["drawer"]!!.jsonObject["columns"]!!.jsonPrimitive.content)
        assertEquals("true", root["drawer"]!!.jsonObject["letterRail"]!!.jsonPrimitive.content)
        assertEquals(
            setOf(
                "layout", "columns", "showLabels", "sort", "searchVisible", "autoKeyboard",
                "autoLaunchSingle", "letterRail", "autoLaunchBest", "autoLaunchBestChars",
            ),
            root["drawer"]!!.jsonObject.keys,
        )
        assertEquals("3", root["drawer"]!!.jsonObject["autoLaunchBestChars"]!!.jsonPrimitive.content)
        assertTrue(root["hidden"]!!.jsonObject.containsKey("secretWord"))
        assertTrue(root["clock"]!!.jsonObject.containsKey("use24h"))
        assertTrue(root.containsKey("favorites"))
        assertTrue(root.containsKey("overrides"))
        assertTrue(root.containsKey("bindings"))
        assertEquals("false", root["onboarded"]!!.jsonPrimitive.content)
        assertEquals(
            setOf("visible", "place", "unit", "auto", "places"),
            root["weather"]!!.jsonObject.keys,
        )
        assertEquals("true", root["weather"]!!.jsonObject["visible"]!!.jsonPrimitive.content)
        assertEquals("null", root["weather"]!!.jsonObject["place"]!!.toString())
        assertEquals("CELSIUS", root["weather"]!!.jsonObject["unit"]!!.jsonPrimitive.content)
        assertEquals("false", root["weather"]!!.jsonObject["auto"]!!.jsonPrimitive.content)
        assertEquals("[]", root["weather"]!!.jsonObject["places"]!!.toString())
        assertEquals(
            setOf("mode", "count"),
            root["topRow"]!!.jsonObject.keys,
        )
        assertEquals("OFF", root["topRow"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
        assertEquals("5", root["topRow"]!!.jsonObject["count"]!!.jsonPrimitive.content)
        assertEquals("false", root["folders"]!!.jsonPrimitive.content)
        assertEquals("false", root["notificationDots"]!!.jsonPrimitive.content)
        assertEquals("[]", root["stats"]!!.toString())
        assertEquals(
            setOf("enabled", "sources", "style", "query", "tone", "target", "wifiOnly", "folder"),
            root["wallpaper"]!!.jsonObject.keys,
        )
        assertEquals("false", root["wallpaper"]!!.jsonObject["enabled"]!!.jsonPrimitive.content)
        assertEquals("MINIMAL", root["wallpaper"]!!.jsonObject["style"]!!.jsonPrimitive.content)
        assertEquals(setOf("mode"), root["updates"]!!.jsonObject.keys)
        assertEquals("OFF", root["updates"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
        assertEquals(LauncherConfig(), ConfigCodec.decode(encoded))
    }

    @Test fun decodeInvalidOrWrongShapeReturnsNullWithoutThrowing() {
        val invalid = listOf(
            "",
            "{",
            "not json",
            "null",
            "[]",
            "123",
            "\"text\"",
            """{"drawer":[]}""",
            """{"style":42}""",
            """{"clock":{"text":{"sizeSp":"big"}}}""",
            """{"style":{"icon":{"letter":{"font":5}}}}""",
            """{"schemaVersion":"1"}""",
            """{"schemaVersion":1.5}""",
            """{"schemaVersion":true}""",
            """{"schemaVersion":null}""",
            """{"drawer":{"layout":5}}""",
            """{"favorites":"x"}""",
            """{"bindings":{}}""",
        )
        for (input in invalid) {
            assertNull("expected null for $input", ConfigCodec.decode(input))
        }
    }

    @Test fun decodeRejectsNewerSchemaVersion() {
        assertNull(ConfigCodec.decode("""{"schemaVersion":4}"""))
        assertNull(ConfigCodec.decode("""{"schemaVersion":99,"style":{"theme":"DARK"}}"""))
        assertEquals(3, ConfigCodec.decode("""{"schemaVersion":3}""")?.schemaVersion)
        assertEquals(3, ConfigCodec.decode("""{"schemaVersion":2}""")?.schemaVersion)
        assertEquals(3, ConfigCodec.decode("""{"schemaVersion":1}""")?.schemaVersion)
        assertEquals(3, ConfigCodec.decode("{}")?.schemaVersion)
    }

    @Test fun decodeMissingKeysTakeDefaultsAndUnknownKeysAreIgnored() {
        assertEquals(LauncherConfig(), ConfigCodec.decode("{}"))
        assertEquals(LauncherConfig(), ConfigCodec.decode("""{"future":true,"nested":{"x":1}}"""))
        val partial = ConfigCodec.decode("""{"drawer":{"columns":5,"unknown":true},"mystery":[1,2]}""")!!
        assertEquals(LauncherConfig().copy(drawer = DrawerConfig(columns = 5)), partial)
    }

    @Test fun decodeUnknownEnumsFallBackToDefaultsAndKeepTheRest() {
        val json = """
            {
              "style": {
                "theme": "NEON",
                "dynamicColor": true,
                "icon": {"fill": "RAINBOW", "letter": {"font": "COMIC"}},
                "label": {"font": "NOPE"},
                "list": {"font": "NOPE"}
              },
              "clock": {"align": "MIDDLE", "text": {"font": "NOPE"}, "visible": false},
              "drawer": {"layout": "CAROUSEL", "sort": "RANDOM", "columns": 5},
              "hidden": {
                "secretWord": "  pass  ",
                "requireAuth": true,
                "drawer": {"layout": "GRIDX", "sort": "SORTX", "columns": 3}
              }
            }
        """.trimIndent()
        val config = ConfigCodec.decode(json)!!
        val defaults = LauncherConfig()
        assertEquals(defaults.style.theme, config.style.theme)
        assertTrue(config.style.dynamicColor)
        assertEquals(defaults.style.icon.fill, config.style.icon.fill)
        assertEquals(defaults.style.icon.letter.font, config.style.icon.letter.font)
        assertEquals(defaults.style.label.font, config.style.label.font)
        assertEquals(defaults.style.list.font, config.style.list.font)
        assertEquals(defaults.clock.align, config.clock.align)
        assertEquals(defaults.clock.text.font, config.clock.text.font)
        assertFalse(config.clock.visible)
        assertEquals(defaults.drawer.layout, config.drawer.layout)
        assertEquals(defaults.drawer.sort, config.drawer.sort)
        assertEquals(5, config.drawer.columns)
        assertEquals("pass", config.hidden.secretWord)
        assertTrue(config.hidden.requireAuth)
        assertEquals(defaults.drawer.layout, config.hidden.drawer?.layout)
        assertEquals(defaults.drawer.sort, config.hidden.drawer?.sort)
        assertEquals(3, config.hidden.drawer?.columns)
    }

    @Test fun decodeDropsOnlyInvalidBindings() {
        val json = """
            {
              "style": {"dynamicColor": true},
              "bindings": [
                {"trigger":{"zone":"HOME","gesture":"SWIPE_UP"},"action":{"type":"drawer"}},
                {"trigger":{"zone":"HOME","gesture":"SWIPE_DOWN"},"action":{"type":"teleport"}},
                {"trigger":{"zone":"MOON","gesture":"TAP"},"action":{"type":"lock"}},
                {"trigger":{"zone":"DRAWER","gesture":"LONG_PRESS"},"action":{"type":"app","key":{"packageName":"p","className":"c","userSerial":1}}},
                {"trigger":{"zone":"HOME","gesture":"DOUBLE_TAP"},"action":{"type":"lock"}}
              ]
            }
        """.trimIndent()
        val config = ConfigCodec.decode(json)!!
        assertTrue(config.style.dynamicColor)
        assertEquals(
            listOf(Action.OpenDrawer, Action.LaunchApp(AppKey("p", "c", 1)), Action.LockScreen, Action.OpenCalendar),
            config.bindings.map { it.action },
        )
    }

    @Test fun decodeKeepsLastActionPerTriggerAndDeduplicatesLists() {
        val k1 = AppKey("a", "A", 0)
        val k2 = AppKey("b", "B", 0)
        val json = """
            {
              "favorites": [
                {"packageName":"a","className":"A","userSerial":0},
                {"packageName":"b","className":"B","userSerial":0},
                {"packageName":"a","className":"A","userSerial":0}
              ],
              "overrides": [
                {"key":{"packageName":"a","className":"A","userSerial":0},"label":"first"},
                {"key":{"packageName":"b","className":"B","userSerial":0},"glyph":"G"},
                {"key":{"packageName":"a","className":"A","userSerial":0},"label":"second"}
              ],
              "bindings": [
                {"trigger":{"zone":"HOME","gesture":"SWIPE_UP"},"action":{"type":"drawer"}},
                {"trigger":{"zone":"HOME","gesture":"SWIPE_UP"},"action":{"type":"lock"}},
                {"trigger":{"zone":"CLOCK","gesture":"TAP"},"action":{"type":"search"}}
              ]
            }
        """.trimIndent()
        val config = ConfigCodec.decode(json)!!
        assertEquals(listOf(k1, k2), config.favorites)
        assertEquals(listOf(k1, k2), config.overrides.map { it.key })
        assertEquals("first", config.overrides.first().label)
        assertEquals(3, config.bindings.size)
        assertEquals(Trigger(Zone.HOME, Gesture.SWIPE_UP), config.bindings.first().trigger)
        assertEquals(listOf(Action.LockScreen, Action.OpenSearch, Action.OpenCalendar), config.bindings.map { it.action })
    }

    @Test fun decodeAppliesUpperLimitsAndTrimsSecretWord() {
        val json = """
            {
              "style": {
                "wallpaperDim": 5,
                "icon": {
                  "sizeDp": 200, "cornerPercent": 99, "borderDp": 9, "borderAlpha": 2,
                  "letterCount": 9, "letter": {"sizeSp": 100, "weight": 9999, "letterSpacingEm": 9}
                },
                "label": {"sizeSp": 100, "weight": 5000, "letterSpacingEm": 9},
                "list": {"sizeSp": 100, "weight": 5000, "letterSpacingEm": 9}
              },
              "clock": {"text": {"sizeSp": 200, "weight": 9999, "letterSpacingEm": 9}},
              "drawer": {"columns": 9},
              "hidden": {"secretWord": "  open  ", "drawer": {"columns": 9}}
            }
        """.trimIndent()
        val c = ConfigCodec.decode(json)!!
        assertEquals(1f, c.style.wallpaperDim)
        assertEquals(96f, c.style.icon.sizeDp)
        assertEquals(50, c.style.icon.cornerPercent)
        assertEquals(4f, c.style.icon.borderDp)
        assertEquals(1f, c.style.icon.borderAlpha)
        assertEquals(2, c.style.icon.letterCount)
        assertEquals(48f, c.style.icon.letter.sizeSp)
        assertEquals(900, c.style.icon.letter.weight)
        assertEquals(0.5f, c.style.icon.letter.letterSpacingEm)
        assertEquals(20f, c.style.label.sizeSp)
        assertEquals(900, c.style.label.weight)
        assertEquals(0.5f, c.style.label.letterSpacingEm)
        assertEquals(40f, c.style.list.sizeSp)
        assertEquals(900, c.style.list.weight)
        assertEquals(0.5f, c.style.list.letterSpacingEm)
        assertEquals(160f, c.clock.text.sizeSp)
        assertEquals(900, c.clock.text.weight)
        assertEquals(0.5f, c.clock.text.letterSpacingEm)
        assertEquals(6, c.drawer.columns)
        assertEquals("open", c.hidden.secretWord)
        assertEquals(6, c.hidden.drawer!!.columns)
    }

    @Test fun decodeAppliesLowerLimits() {
        val json = """
            {
              "style": {
                "wallpaperDim": -3,
                "icon": {
                  "sizeDp": 1, "cornerPercent": -5, "borderDp": -2, "borderAlpha": -1,
                  "letterCount": 0, "letter": {"sizeSp": 0, "weight": 50, "letterSpacingEm": -9}
                },
                "label": {"sizeSp": 0, "weight": 0, "letterSpacingEm": -9},
                "list": {"sizeSp": 0, "weight": 0, "letterSpacingEm": -9}
              },
              "clock": {"text": {"sizeSp": 0, "weight": 0, "letterSpacingEm": -9}},
              "drawer": {"columns": 0},
              "hidden": {"drawer": {"columns": 0}}
            }
        """.trimIndent()
        val c = ConfigCodec.decode(json)!!
        assertEquals(0f, c.style.wallpaperDim)
        assertEquals(32f, c.style.icon.sizeDp)
        assertEquals(0, c.style.icon.cornerPercent)
        assertEquals(0f, c.style.icon.borderDp)
        assertEquals(0f, c.style.icon.borderAlpha)
        assertEquals(1, c.style.icon.letterCount)
        assertEquals(8f, c.style.icon.letter.sizeSp)
        assertEquals(100, c.style.icon.letter.weight)
        assertEquals(-0.1f, c.style.icon.letter.letterSpacingEm)
        assertEquals(8f, c.style.label.sizeSp)
        assertEquals(100, c.style.label.weight)
        assertEquals(-0.1f, c.style.label.letterSpacingEm)
        assertEquals(12f, c.style.list.sizeSp)
        assertEquals(100, c.style.list.weight)
        assertEquals(-0.1f, c.style.list.letterSpacingEm)
        assertEquals(24f, c.clock.text.sizeSp)
        assertEquals(100, c.clock.text.weight)
        assertEquals(-0.1f, c.clock.text.letterSpacingEm)
        assertEquals(3, c.drawer.columns)
        assertEquals(3, c.hidden.drawer!!.columns)
    }

    @Test fun normalizationFallsBackToDefaultsForNaN() {
        val defaults = LauncherConfig()
        val wild = LauncherConfig(
            style = StyleSpec(
                wallpaperDim = Float.NaN,
                icon = IconSpec(
                    sizeDp = Float.NaN,
                    borderDp = Float.NaN,
                    borderAlpha = Float.NaN,
                    letter = TextSpec(sizeSp = Float.NaN, weight = 500, letterSpacingEm = Float.NaN),
                ),
                label = TextSpec(sizeSp = Float.NaN, weight = 500, letterSpacingEm = Float.NaN),
                list = TextSpec(sizeSp = Float.NaN, weight = 500, letterSpacingEm = Float.NaN),
            ),
            clock = ClockConfig(text = TextSpec(sizeSp = Float.NaN, weight = 500, letterSpacingEm = Float.NaN)),
        )
        val normalized = wild.normalized()
        assertEquals(defaults.style.wallpaperDim, normalized.style.wallpaperDim)
        assertEquals(defaults.style.icon.sizeDp, normalized.style.icon.sizeDp)
        assertEquals(defaults.style.icon.borderDp, normalized.style.icon.borderDp)
        assertEquals(defaults.style.icon.borderAlpha, normalized.style.icon.borderAlpha)
        assertEquals(defaults.style.icon.letter.sizeSp, normalized.style.icon.letter.sizeSp)
        assertEquals(defaults.style.icon.letter.letterSpacingEm, normalized.style.icon.letter.letterSpacingEm)
        assertEquals(defaults.style.label.sizeSp, normalized.style.label.sizeSp)
        assertEquals(defaults.style.label.letterSpacingEm, normalized.style.label.letterSpacingEm)
        assertEquals(defaults.style.list.sizeSp, normalized.style.list.sizeSp)
        assertEquals(defaults.style.list.letterSpacingEm, normalized.style.list.letterSpacingEm)
        assertEquals(defaults.clock.text.sizeSp, normalized.clock.text.sizeSp)
        assertEquals(defaults.clock.text.letterSpacingEm, normalized.clock.text.letterSpacingEm)
        assertEquals(500, normalized.clock.text.weight)

        val roundTrip = ConfigCodec.decode(ConfigCodec.encode(wild))!!
        assertEquals(defaults.style.wallpaperDim, roundTrip.style.wallpaperDim)
        assertEquals(defaults.clock.text.sizeSp, roundTrip.clock.text.sizeSp)
    }

    @Test fun roundTripPreservesEveryNonDefaultField() {
        val fav1 = AppKey("fav.one", "One", 0)
        val fav2 = AppKey("fav.two", "Two", 10)
        val config = LauncherConfig(
            schemaVersion = 3, // the only supported version, so it cannot be non-default
            style = StyleSpec(
                theme = ThemeMode.DARK,
                dynamicColor = true,
                wallpaperDim = 0.75f,
                icon = IconSpec(
                    sizeDp = 72f,
                    cornerPercent = 12,
                    borderDp = 2.5f,
                    borderAlpha = 0.85f,
                    fill = IconFill.SOLID,
                    letterCount = 2,
                    letter = TextSpec(
                        font = FontChoice.SERIF,
                        sizeSp = 28f,
                        weight = 600,
                        letterSpacingEm = 0.25f,
                    ),
                ),
                label = TextSpec(
                    font = FontChoice.SYSTEM,
                    sizeSp = 15f,
                    weight = 400,
                    letterSpacingEm = 0.1f,
                ),
                list = TextSpec(
                    font = FontChoice.MONOSPACE,
                    sizeSp = 30f,
                    weight = 500,
                    letterSpacingEm = -0.05f,
                ),
            ),
            clock = ClockConfig(
                visible = false,
                showDate = false,
                use24h = false,
                align = HorizontalAlign.END,
                text = TextSpec(
                    font = FontChoice.SERIF,
                    sizeSp = 96f,
                    weight = 300,
                    letterSpacingEm = 0.4f,
                ),
            ),
            drawer = DrawerConfig(
                layout = DrawerLayout.GRID,
                columns = 5,
                showLabels = false,
                sort = SortMode.RECENTLY_INSTALLED,
                searchVisible = false,
                autoKeyboard = true,
                autoLaunchSingle = true,
                autoLaunchBest = true,
                autoLaunchBestChars = 4,
            ),
            hidden = HiddenConfig(
                apps = setOf(AppKey("hidden.pkg", "Hidden", 10), AppKey("other.pkg", "Other", 0)),
                requireAuth = true,
                secretWord = "open sesame",
                drawer = DrawerConfig(
                    layout = DrawerLayout.GRID,
                    columns = 3,
                    showLabels = false,
                    sort = SortMode.RECENTLY_INSTALLED,
                    searchVisible = false,
                    autoKeyboard = true,
                    autoLaunchSingle = true,
                    autoLaunchBest = true,
                    autoLaunchBestChars = 5,
                ),
            ),
            favorites = listOf(fav1, fav2),
            overrides = listOf(
                AppOverride(fav1, label = "First", glyph = "F"),
                AppOverride(fav2, label = "Second", glyph = "S"),
            ),
            bindings = listOf(
                Binding(Trigger(Zone.HOME, Gesture.TRIPLE_TAP), Action.OpenSearch),
                Binding(Trigger(Zone.CLOCK, Gesture.TAP), Action.LockScreen),
                Binding(Trigger(Zone.DRAWER, Gesture.LONG_PRESS), Action.LaunchApp(fav1)),
                Binding(Trigger(Zone.DATE, Gesture.TWO_FINGER_LEFT), Action.ToggleFlashlight),
                Binding(Trigger(Zone.DRAWER_SEARCH, Gesture.SWIPE_DOWN), Action.OpenSettings),
            ),
        )
        val encoded = ConfigCodec.encode(config)
        assertTrue(encoded.contains("\"schemaVersion\":3"))
        assertEquals(config, ConfigCodec.decode(encoded))
    }

    @Test fun decodeOldConfigFillsNewFieldsWithDefaults() {
        val old = """
            {
              "schemaVersion": 1,
              "style": {"theme": "DARK", "dynamicColor": true},
              "clock": {"visible": false},
              "drawer": {"layout": "GRID", "columns": 6}
            }
        """.trimIndent()
        val config = ConfigCodec.decode(old)!!
        assertEquals(3, config.schemaVersion)
        val defaults = LauncherConfig()
        assertEquals(ThemeMode.DARK, config.style.theme)
        assertTrue(config.style.dynamicColor)
        assertFalse(config.clock.visible)
        assertEquals(DrawerConfig(layout = DrawerLayout.GRID, columns = 6), config.drawer)
        assertTrue(config.drawer.letterRail)
        assertFalse(config.drawer.autoLaunchBest)
        assertEquals(3, config.drawer.autoLaunchBestChars)
        assertEquals(defaults.onboarded, config.onboarded)
        assertEquals(defaults.weather, config.weather)
        assertEquals(defaults.topRow, config.topRow)
        assertEquals(defaults.folders, config.folders)
        assertEquals(defaults.notificationDots, config.notificationDots)
        assertEquals(defaults.stats, config.stats)
    }

    @Test fun letterRailDefaultsToTrueAndRoundTripsFalse() {
        assertTrue(LauncherConfig().drawer.letterRail)
        assertTrue(ConfigCodec.decode("""{"drawer":{"layout":"GRID","columns":4}}""")!!.drawer.letterRail)
        val config = LauncherConfig(drawer = DrawerConfig(letterRail = false))
        assertEquals(config, ConfigCodec.decode(ConfigCodec.encode(config)))
        assertEquals(false, ConfigCodec.decode("""{"drawer":{"letterRail":false}}""")!!.drawer.letterRail)
    }

    @Test fun autoLaunchBestDefaultsToFalseRoundTripsAndToleratesInvalidBoolean() {
        assertFalse(LauncherConfig().drawer.autoLaunchBest)
        assertFalse(ConfigCodec.decode("""{"drawer":{"columns":5}}""")!!.drawer.autoLaunchBest)
        val config = LauncherConfig(drawer = DrawerConfig(autoLaunchBest = true))
        assertEquals(config, ConfigCodec.decode(ConfigCodec.encode(config)))
        assertTrue(ConfigCodec.decode("""{"drawer":{"autoLaunchBest":true}}""")!!.drawer.autoLaunchBest)
        val bad = ConfigCodec.decode("""{"drawer":{"autoLaunchBest":"yes","columns":5}}""")!!
        assertFalse(bad.drawer.autoLaunchBest)
        assertEquals(5, bad.drawer.columns)
        val badHidden = ConfigCodec.decode(
            """{"hidden":{"drawer":{"autoLaunchBest":1,"columns":3}}}""",
        )!!
        assertFalse(badHidden.hidden.drawer!!.autoLaunchBest)
        assertEquals(3, badHidden.hidden.drawer!!.columns)
    }

    @Test fun autoLaunchBestCharsDefaultsRoundTripsAndSanitizes() {
        assertEquals(3, LauncherConfig().drawer.autoLaunchBestChars)
        assertEquals(3, ConfigCodec.decode("""{"drawer":{"columns":5}}""")!!.drawer.autoLaunchBestChars)
        for (chars in listOf(3, 4, 5)) {
            val config = LauncherConfig(
                drawer = DrawerConfig(autoLaunchBestChars = chars),
                hidden = HiddenConfig(drawer = DrawerConfig(autoLaunchBestChars = chars)),
            )
            val decoded = ConfigCodec.decode(ConfigCodec.encode(config))!!
            assertEquals(config, decoded)
            assertEquals(chars, decoded.hidden.drawer!!.autoLaunchBestChars)
        }
        val bad = ConfigCodec.decode("""{"drawer":{"autoLaunchBestChars":"4","columns":5}}""")!!
        assertEquals(3, bad.drawer.autoLaunchBestChars)
        assertEquals(5, bad.drawer.columns)
        val badBool = ConfigCodec.decode("""{"drawer":{"autoLaunchBestChars":true,"columns":5}}""")!!
        assertEquals(3, badBool.drawer.autoLaunchBestChars)
        val low = ConfigCodec.decode("""{"drawer":{"autoLaunchBestChars":2}}""")!!
        assertEquals(3, low.drawer.autoLaunchBestChars)
        val high = ConfigCodec.decode("""{"drawer":{"autoLaunchBestChars":9}}""")!!
        assertEquals(5, high.drawer.autoLaunchBestChars)
        val hiddenBad = ConfigCodec.decode(
            """{"hidden":{"drawer":{"autoLaunchBestChars":"x","columns":3}}}""",
        )!!
        assertEquals(3, hiddenBad.hidden.drawer!!.autoLaunchBestChars)
        assertEquals(3, hiddenBad.hidden.drawer!!.columns)
        val hiddenLow = ConfigCodec.decode(
            """{"hidden":{"drawer":{"autoLaunchBestChars":2}}}""",
        )!!
        assertEquals(3, hiddenLow.hidden.drawer!!.autoLaunchBestChars)
        val hiddenHigh = ConfigCodec.decode(
            """{"hidden":{"drawer":{"autoLaunchBestChars":9}}}""",
        )!!
        assertEquals(5, hiddenHigh.hidden.drawer!!.autoLaunchBestChars)
    }

    @Test fun encodeRoundTripsNewFields() {
        val config = LauncherConfig(
            onboarded = true,
            weather = WeatherConfig(
                visible = false,
                place = Place("Bucure\u0219ti", 44.4268, 26.1025),
                unit = TemperatureUnit.FAHRENHEIT,
            ),
            topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 8),
            folders = true,
            notificationDots = true,
            stats = listOf(StatKind.BATTERY, StatKind.MEMORY, StatKind.STORAGE, StatKind.UPTIME),
        )
        assertEquals(config, ConfigCodec.decode(ConfigCodec.encode(config)))
    }

    @Test fun decodeSanitizesNewEnumsListsAndInvalidPlace() {
        val json = """
            {
              "onboarded": true,
              "folders": true,
              "notificationDots": true,
              "weather": {
                "visible": false,
                "unit": "KELVIN",
                "place": {"name": "Paris", "latitude": "north", "longitude": 2.35}
              },
              "topRow": {"mode": "SOMETIMES", "count": 99},
              "stats": ["BATTERY", "NOPE", 7, "MEMORY", "BATTERY"],
              "style": {"dynamicColor": true}
            }
        """.trimIndent()
        val config = ConfigCodec.decode(json)!!
        val defaults = LauncherConfig()
        assertTrue(config.onboarded)
        assertTrue(config.folders)
        assertTrue(config.notificationDots)
        assertFalse(config.weather.visible)
        assertNull(config.weather.place)
        assertEquals(defaults.weather.unit, config.weather.unit)
        assertEquals(defaults.topRow.mode, config.topRow.mode)
        assertEquals(ConfigLimits.TOP_ROW_COUNT_MAX, config.topRow.count)
        assertEquals(listOf(StatKind.BATTERY, StatKind.MEMORY), config.stats)
        assertTrue(config.style.dynamicColor)
    }

    @Test fun decodeKeepsValidPlaceAndClampsTopRowCountLow() {
        val json = """
            {
              "weather": {
                "place": {"name": "Ia\u0219i", "latitude": 47.1585, "longitude": 27.6014},
                "unit": "FAHRENHEIT"
              },
              "topRow": {"mode": "NEW", "count": 1}
            }
        """.trimIndent()
        val config = ConfigCodec.decode(json)!!
        assertEquals(Place("Ia\u0219i", 47.1585, 27.6014), config.weather.place)
        assertEquals(TemperatureUnit.FAHRENHEIT, config.weather.unit)
        assertEquals(TopRowMode.NEW, config.topRow.mode)
        assertEquals(ConfigLimits.TOP_ROW_COUNT_MIN, config.topRow.count)
    }

    @Test fun decodeDropsInvalidPlacesAndBadNewScalarsWithoutLosingConfig() {
        val invalidPlaces = listOf(
            "\"Paris\"",
            "{}",
            """{"name":"Paris"}""",
            """{"name":"","latitude":1.0,"longitude":2.0}""",
            """{"name":"Paris","latitude":91.0,"longitude":2.0}""",
            """{"name":"Paris","latitude":1.0,"longitude":-181.0}""",
            """{"name":5,"latitude":1.0,"longitude":2.0}""",
        )
        for (place in invalidPlaces) {
            val config = ConfigCodec.decode(
                """{"style":{"dynamicColor":true},"weather":{"place":$place}}""",
            )!!
            assertNull(place, config.weather.place)
            assertTrue(config.style.dynamicColor)
        }
        val config = ConfigCodec.decode(
            """
                {
                  "style": {"dynamicColor": true},
                  "onboarded": "yes",
                  "folders": 1,
                  "notificationDots": null,
                  "weather": [],
                  "topRow": {"mode": "RECENT", "count": "many"},
                  "stats": "BATTERY"
                }
            """.trimIndent(),
        )!!
        assertTrue(config.style.dynamicColor)
        assertFalse(config.onboarded)
        assertFalse(config.folders)
        assertFalse(config.notificationDots)
        assertEquals(LauncherConfig().weather, config.weather)
        assertEquals(TopRowMode.RECENT, config.topRow.mode)
        assertEquals(LauncherConfig().topRow.count, config.topRow.count)
        assertEquals(emptyList<StatKind>(), config.stats)
    }

    @Test fun normalizationClampsNewFieldsAndDropsInvalidPlace() {
        val config = LauncherConfig(
            weather = WeatherConfig(place = Place("Nowhere", Double.NaN, 0.0)),
            topRow = TopRowConfig(count = 100),
            stats = listOf(StatKind.BATTERY, StatKind.BATTERY, StatKind.UPTIME),
        ).normalized()
        assertNull(config.weather.place)
        assertEquals(ConfigLimits.TOP_ROW_COUNT_MAX, config.topRow.count)
        assertEquals(listOf(StatKind.BATTERY, StatKind.UPTIME), config.stats)
    }

    @Test fun encodeRoundTripsWeatherAutoAndPlaces() {
        val places = listOf(
            Place("Cluj-Napoca", 46.7667, 23.6),
            Place("Iasi", 47.1585, 27.6014),
        )
        val config = LauncherConfig(
            weather = WeatherConfig(
                visible = false,
                place = places[1],
                unit = TemperatureUnit.FAHRENHEIT,
                auto = true,
                places = places,
            ),
        )
        val encoded = ConfigCodec.encode(config)
        assertTrue(encoded.contains("\"auto\":true"))
        assertEquals(config, ConfigCodec.decode(encoded))
    }

    @Test fun decodeWeatherAutoFallsBackToFalseAndKeepsTheRest() {
        val valid = ConfigCodec.decode(
            """{"weather":{"visible":false,"unit":"FAHRENHEIT","auto":true}}""",
        )!!
        assertTrue(valid.weather.auto)
        assertFalse(valid.weather.visible)
        assertEquals(TemperatureUnit.FAHRENHEIT, valid.weather.unit)

        for (bad in listOf("\"yes\"", "1", "null", "[]", "{}")) {
            val config = ConfigCodec.decode(
                """{"style":{"dynamicColor":true},"weather":{"auto":$bad,"visible":false}}""",
            )!!
            assertFalse(bad, config.weather.auto)
            assertFalse(bad, config.weather.visible)
            assertTrue(bad, config.style.dynamicColor)
        }
    }

    @Test fun decodeWeatherPlacesDropsInvalidDeduplicatesAndCapsKeepingOrder() {
        val first = Place("Cluj-Napoca", 46.7667, 23.6)
        val second = Place("Iasi", 47.1585, 27.6014)
        val extras = (1..10).map { Place("City $it", it.toDouble(), it.toDouble()) }
        val json = """
            {
              "weather": {
                "places": [
                  {"name":"Cluj-Napoca","latitude":46.7667,"longitude":23.6},
                  null,
                  "Paris",
                  {"name":"Bad","latitude":91.0,"longitude":2.0},
                  {"name":"  cluj-napoca ","latitude":46.77,"longitude":23.61},
                  {"name":"Iasi","latitude":47.1585,"longitude":27.6014,
                   "country":"Romania","future":true},
                  {"name":"IASI","latitude":47.16,"longitude":27.6},
                  {"name":"City 1","latitude":1.0,"longitude":1.0},
                  {"name":"City 2","latitude":2.0,"longitude":2.0},
                  {"name":"City 3","latitude":3.0,"longitude":3.0},
                  {"name":"City 4","latitude":4.0,"longitude":4.0},
                  {"name":"City 5","latitude":5.0,"longitude":5.0},
                  {"name":"City 6","latitude":6.0,"longitude":6.0},
                  {"name":"City 7","latitude":7.0,"longitude":7.0}
                ]
              }
            }
        """.trimIndent()
        val places = ConfigCodec.decode(json)!!.weather.places
        assertEquals(
            listOf(first, second) + extras.take(ConfigLimits.WEATHER_PLACES_MAX - 2),
            places,
        )
        assertEquals(8, ConfigLimits.WEATHER_PLACES_MAX)
    }

    @Test fun decodeWeatherPlacesKeepsFarApartSameNamedPlaces() {
        val json = """
            {"weather":{"places":[
              {"name":"Springfield","latitude":39.8,"longitude":-89.6},
              {"name":"Springfield","latitude":37.2,"longitude":-93.3},
              {"name":"Springfield","latitude":39.81,"longitude":-89.61}
            ]}}
        """.trimIndent()
        assertEquals(
            listOf(
                Place("Springfield", 39.8, -89.6),
                Place("Springfield", 37.2, -93.3),
            ),
            ConfigCodec.decode(json)!!.weather.places,
        )
    }

    @Test fun decodeWeatherPlacesUpgradesMissingPlacesFromValidPlace() {
        val place = Place("Iasi", 47.1585, 27.6014)
        val upgraded = ConfigCodec.decode(
            """
                {
                  "schemaVersion": 1,
                  "weather": {
                    "place": {"name":"Iasi","latitude":47.1585,"longitude":27.6014},
                    "unit": "FAHRENHEIT"
                  }
                }
            """.trimIndent(),
        )!!
        assertEquals(3, upgraded.schemaVersion)
        assertEquals(place, upgraded.weather.place)
        assertEquals(listOf(place), upgraded.weather.places)
        assertFalse(upgraded.weather.auto)

        val explicitEmpty = ConfigCodec.decode(
            """{"weather":{"place":{"name":"Iasi","latitude":47.1585,"longitude":27.6014},"places":[]}}""",
        )!!
        assertEquals(place, explicitEmpty.weather.place)
        assertTrue(explicitEmpty.weather.places.isEmpty())

        val nullPlace = ConfigCodec.decode("""{"weather":{"place":null}}""")!!
        assertNull(nullPlace.weather.place)
        assertTrue(nullPlace.weather.places.isEmpty())

        val invalidPlace = ConfigCodec.decode(
            """{"weather":{"place":{"name":"","latitude":1.0,"longitude":2.0}}}""",
        )!!
        assertNull(invalidPlace.weather.place)
        assertTrue(invalidPlace.weather.places.isEmpty())

        val badShape = ConfigCodec.decode(
            """{"weather":{"place":{"name":"Iasi","latitude":1.0,"longitude":2.0},"places":"x"}}""",
        )!!
        assertTrue(badShape.weather.places.isEmpty())
    }

    @Test fun normalizationSanitizesWeatherPlaces() {
        val places = (1..10).map { Place("City $it", it.toDouble(), it.toDouble()) }
        val config = LauncherConfig(
            weather = WeatherConfig(
                places = listOf(Place("Bad", Double.NaN, 0.0)) +
                    listOf(places[0], Place(" city 1 ", 1.01, 1.0)) + places.drop(1),
            ),
        ).normalized()
        assertEquals(places.take(ConfigLimits.WEATHER_PLACES_MAX), config.weather.places)
    }

    @Test fun decodeSanitizesUpdatesObjectAndMode() {
        val auto = ConfigCodec.decode("""{"updates":{"mode":"AUTO"}}""")!!
        assertEquals(UpdateMode.AUTO, auto.updates.mode)
        for (mode in UpdateMode.entries) {
            val config = LauncherConfig(updates = UpdateConfig(mode))
            assertEquals(config, ConfigCodec.decode(ConfigCodec.encode(config)))
        }
        for (bad in listOf("""{"mode":"SOMETIMES"}""", """{"mode":5}""", """{"mode":null}""", """{"mode":true}""")) {
            val config = ConfigCodec.decode("""{"style":{"dynamicColor":true},"updates":$bad}""")!!
            assertTrue(bad, config.style.dynamicColor)
            assertEquals(bad, UpdateMode.OFF, config.updates.mode)
        }
        for (bad in listOf("[]", "\"AUTO\"", "7", "null")) {
            val config = ConfigCodec.decode("""{"style":{"dynamicColor":true},"updates":$bad}""")!!
            assertTrue(bad, config.style.dynamicColor)
            assertEquals(bad, UpdateConfig(), config.updates)
        }
    }

    @Test fun migrationV2ToV3AddsCalendarOnlyWhenDateAndHomeTapAreUnset() {
        val added = ConfigCodec.decode(
            """{"schemaVersion":2,"style":{"dynamicColor":true},"bindings":[{"trigger":{"zone":"HOME","gesture":"SWIPE_UP"},"action":{"type":"drawer"}}]}""",
        )!!
        assertEquals(3, added.schemaVersion)
        assertTrue(added.style.dynamicColor)
        assertEquals(2, added.bindings.size)
        assertEquals(Action.OpenCalendar, actionFor(added.bindings, Trigger(Zone.DATE, Gesture.TAP)))
        assertEquals(Action.OpenDrawer, actionFor(added.bindings, Trigger(Zone.HOME, Gesture.SWIPE_UP)))

        val homeTap = ConfigCodec.decode(
            """{"schemaVersion":2,"bindings":[{"trigger":{"zone":"HOME","gesture":"TAP"},"action":{"type":"drawer"}}]}""",
        )!!
        assertEquals(1, homeTap.bindings.size)
        assertEquals(Action.OpenDrawer, actionFor(homeTap.bindings, Trigger(Zone.DATE, Gesture.TAP)))

        val explicitNone = ConfigCodec.decode(
            """{"schemaVersion":2,"bindings":[{"trigger":{"zone":"DATE","gesture":"TAP"},"action":{"type":"none"}}]}""",
        )!!
        assertEquals(1, explicitNone.bindings.size)
        assertEquals(Action.None, actionFor(explicitNone.bindings, Trigger(Zone.DATE, Gesture.TAP)))

        val custom = ConfigCodec.decode(
            """{"schemaVersion":2,"bindings":[{"trigger":{"zone":"DATE","gesture":"TAP"},"action":{"type":"settings"}}]}""",
        )!!
        assertEquals(1, custom.bindings.size)
        assertEquals(Action.OpenSettings, actionFor(custom.bindings, Trigger(Zone.DATE, Gesture.TAP)))

        val missingBindings = ConfigCodec.decode("""{"schemaVersion":2}""")!!
        assertEquals(DefaultBindings, missingBindings.bindings)
        assertEquals(Action.OpenCalendar, actionFor(missingBindings.bindings, Trigger(Zone.DATE, Gesture.TAP)))

        val current = ConfigCodec.decode(
            """{"schemaVersion":3,"bindings":[{"trigger":{"zone":"HOME","gesture":"SWIPE_UP"},"action":{"type":"drawer"}}]}""",
        )!!
        assertEquals(1, current.bindings.size)
    }

    @Test fun migrationV2ToV3KeepsConfigWhenBindingsAreMalformed() {
        val json = """
            {
              "schemaVersion": 2,
              "style": {"dynamicColor": true},
              "bindings": [
                "broken",
                null,
                {"trigger":{"zone":"MOON","gesture":"TAP"},"action":{"type":"lock"}},
                {"trigger":{"zone":"HOME","gesture":"SWIPE_UP"},"action":{"type":"teleport"}},
                {"trigger":{"zone":"HOME","gesture":"SWIPE_UP"},"action":{"type":"drawer"}}
              ]
            }
        """.trimIndent()
        val config = ConfigCodec.decode(json)!!
        assertTrue(config.style.dynamicColor)
        assertEquals(listOf(Action.OpenDrawer, Action.OpenCalendar), config.bindings.map { it.action })
    }

    @Test fun migrationV1ToV3ChainsWallpaperAndCalendarBindings() {
        val withBindings = ConfigCodec.decode(
            """{"schemaVersion":1,"wallpaper":{"sources":["OPENVERSE"]},"bindings":[{"trigger":{"zone":"HOME","gesture":"SWIPE_UP"},"action":{"type":"drawer"}}]}""",
        )!!
        assertEquals(3, withBindings.schemaVersion)
        assertEquals(setOf(WallpaperSource.COMMONS, WallpaperSource.OPENVERSE), withBindings.wallpaper.sources)
        assertEquals(listOf(Action.OpenDrawer, Action.OpenCalendar), withBindings.bindings.map { it.action })
        val withoutBindings = ConfigCodec.decode("""{"schemaVersion":1}""")!!
        assertEquals(3, withoutBindings.schemaVersion)
        assertEquals(DefaultBindings, withoutBindings.bindings)
    }
}
