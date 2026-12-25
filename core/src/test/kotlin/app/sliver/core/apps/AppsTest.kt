package app.sliver.core.apps

import app.sliver.core.config.AppOverride
import app.sliver.core.config.DrawerConfig
import app.sliver.core.config.HiddenConfig
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.SortMode
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AppsTest {
    private fun entry(pkg: String, label: String, time: Long = 0, user: Long = 0, cls: String = "Main") =
        AppEntry(AppKey(pkg, cls, user), label, time)

    private fun withLocale(locale: Locale, block: () -> Unit) {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(locale)
            block()
        } finally {
            Locale.setDefault(previous)
        }
    }

    // --- 1. visibleApps: hiding, overrides, favorites, profiles, deterministic sorting ---

    @Test fun hiddenAppsAppearOnlyOnHiddenSurface() {
        val shown = entry("a.shown", "Shown")
        val hidden = entry("b.hidden", "Secret")
        val config = LauncherConfig(
            hidden = HiddenConfig(apps = setOf(hidden.key)),
            favorites = listOf(shown.key)
        )
        for (surface in listOf(Surface.HOME, Surface.DRAWER, Surface.SEARCH)) {
            assertEquals(listOf(shown), visibleApps(listOf(hidden, shown), config, surface))
        }
        assertEquals(listOf(hidden), visibleApps(listOf(hidden, shown), config, Surface.HIDDEN))
    }

    @Test fun labelOverrideAppliesAndBlankOverrideIsIgnored() {
        val renamed = entry("a.app", "Original")
        val blank = entry("b.app", "Keeper")
        val whitespace = entry("c.app", "AlsoKept")
        val config = LauncherConfig(
            overrides = listOf(
                AppOverride(renamed.key, "Renamed"),
                AppOverride(blank.key, ""),
                AppOverride(whitespace.key, "   ")
            )
        )
        val labels = visibleApps(listOf(renamed, blank, whitespace), config, Surface.DRAWER).map { it.label }
        assertEquals(listOf("AlsoKept", "Keeper", "Renamed"), labels)
    }

    @Test fun labelOverrideAffectsAlphabeticalSorting() {
        val zebra = entry("a.zebra", "Zebra")
        val mango = entry("b.mango", "Mango")
        val config = LauncherConfig(overrides = listOf(AppOverride(zebra.key, "Apple")))
        assertEquals(
            listOf("Apple", "Mango"),
            visibleApps(listOf(zebra, mango), config, Surface.DRAWER).map { it.label }
        )
    }

    @Test fun homeFollowsFavoritesOrder() {
        val a = entry("a.app", "Alpha")
        val b = entry("b.app", "Beta")
        val c = entry("c.app", "Gamma")
        val notFav = entry("d.app", "Delta")
        val missing = AppKey("z.missing", "Main", 0)
        val config = LauncherConfig(favorites = listOf(c.key, a.key, missing, c.key, b.key))
        // Non-favorites excluded, favorites order kept, duplicates and missing keys dropped.
        assertEquals(listOf(c, a, b), visibleApps(listOf(a, b, c, notFav), config, Surface.HOME))
    }

    @Test fun homeExcludesHiddenFavorites() {
        val fav = entry("a.app", "Fav")
        val config = LauncherConfig(
            favorites = listOf(fav.key),
            hidden = HiddenConfig(apps = setOf(fav.key))
        )
        assertEquals(emptyList<AppEntry>(), visibleApps(listOf(fav), config, Surface.HOME))
    }

    @Test fun samePackageInTwoProfilesCountsAsTwoApps() {
        val personal = entry("com.example", "Example", user = 0)
        val work = entry("com.example", "Example", user = 10)
        val apps = listOf(work, personal)
        assertEquals(2, visibleApps(apps, LauncherConfig(), Surface.DRAWER).size)

        // Hiding one profile hides only that copy.
        val hidingWork = LauncherConfig(hidden = HiddenConfig(apps = setOf(work.key)))
        assertEquals(listOf(personal), visibleApps(apps, hidingWork, Surface.DRAWER))
        assertEquals(listOf(work), visibleApps(apps, hidingWork, Surface.HIDDEN))

        // An override for one profile does not touch the other copy.
        val overriding = LauncherConfig(overrides = listOf(AppOverride(personal.key, "Personal")))
        assertEquals(
            listOf(10L, 0L),
            visibleApps(apps, overriding, Surface.DRAWER).map { it.key.userSerial }
        )
        assertEquals(
            listOf("Example", "Personal"),
            visibleApps(apps, overriding, Surface.DRAWER).map { it.label }
        )
    }

    @Test fun alphabeticalSortIgnoresCaseAndDiacritics() = withLocale(Locale.US) {
        // É folds onto e, so École lands between Cat and zebra instead of after z.
        val apps = listOf(
            entry("a.zebra", "zebra"),
            entry("b.ecole", "École"),
            entry("c.cat", "Cat"),
            entry("d.apple", "apple")
        )
        assertEquals(
            listOf("apple", "Cat", "École", "zebra"),
            visibleApps(apps, LauncherConfig(), Surface.DRAWER).map { it.label }
        )
    }

    @Test fun sortingIsDeterministicOnLabelTies() {
        val later = entry("b.same", "Same", user = 5)
        val earlierPkg = entry("a.same", "Same", user = 9)
        val earlierUser = entry("a.same", "Same", user = 0)
        val otherClass = entry("a.same", "Same", user = 0, cls = "Alt")
        val expected = listOf(otherClass, earlierUser, earlierPkg, later)
        assertEquals(expected, visibleApps(listOf(later, earlierPkg, otherClass, earlierUser), LauncherConfig(), Surface.DRAWER))
        assertEquals(expected, visibleApps(expected.reversed(), LauncherConfig(), Surface.DRAWER))
    }

    @Test fun recentlyInstalledSortsNewestFirstWithAlphabeticalTies() {
        val old = entry("a.old", "Alpha", time = 1)
        val mid = entry("b.mid", "Beta", time = 5)
        val newB = entry("c.new", "Zulu", time = 9)
        val newA = entry("d.new", "Bravo", time = 9)
        val config = LauncherConfig(drawer = DrawerConfig(sort = SortMode.RECENTLY_INSTALLED))
        assertEquals(
            listOf(newA, newB, mid, old),
            visibleApps(listOf(old, newB, mid, newA), config, Surface.DRAWER)
        )
    }

    @Test fun hiddenSurfaceUsesItsOwnDrawerSortWhenSet() {
        val a = entry("a.app", "Alpha", time = 1)
        val b = entry("b.app", "Beta", time = 9)
        val hiddenSet = setOf(a.key, b.key)
        val config = LauncherConfig(
            hidden = HiddenConfig(
                apps = hiddenSet,
                drawer = DrawerConfig(sort = SortMode.RECENTLY_INSTALLED)
            )
        )
        assertEquals(listOf(b, a), visibleApps(listOf(a, b), config, Surface.HIDDEN))
        // Without a hidden drawer config the normal drawer sort is inherited.
        val inherited = LauncherConfig(hidden = HiddenConfig(apps = hiddenSet))
        assertEquals(listOf(a, b), visibleApps(listOf(b, a), inherited, Surface.HIDDEN))
    }

    // --- 2. searchApps: ranking, folding, subsequence gate ---

    @Test fun blankQueryReturnsInputUnchanged() {
        val apps = listOf(entry("a.app", "One"), entry("b.app", "Two"))
        assertSame(apps, searchApps(apps, ""))
        assertSame(apps, searchApps(apps, "   "))
    }

    @Test fun searchRankingBestTierFirst() {
        // One app per tier for query "mps", fed in reverse tier order.
        val subsequence = entry("a.maps", "Maps")                       // m..p..s in order, no substring
        val substring = entry("b.remps", "Remps")                       // contains "mps", word does not start with it
        val initials = entry("c.mps", "Mike Pomodoro Sauce")            // initials "mps"
        val wordPrefix = entry("d.google", "Google Mps")                // second word starts with "mps"
        val prefix = entry("e.mpspro", "Mps Pro")                       // label starts with "mps"
        val exact = entry("f.exact", "Mps")                             // exact label
        val ranked = searchApps(listOf(subsequence, substring, initials, wordPrefix, prefix, exact), "mps")
        assertEquals(listOf(exact, prefix, wordPrefix, initials, substring, subsequence), ranked)
    }

    @Test fun initialsFindGoogleMaps() {
        val maps = entry("com.google.maps", "Google Maps")
        val substringOnly = entry("x.agm", "Agm") // also contains "gm" but only as substring
        assertEquals(listOf(maps, substringOnly), searchApps(listOf(substringOnly, maps), "gm"))
        assertEquals(listOf(maps), searchApps(listOf(maps), "gm"))
    }

    @Test fun searchTiesKeepInputOrder() {
        val mango = entry("a.mango", "Mango")
        val banana = entry("b.banana", "Banana")
        // Both are substring-tier matches for "an"; input order must survive either way round.
        assertEquals(listOf(mango, banana), searchApps(listOf(mango, banana), "an"))
        assertEquals(listOf(banana, mango), searchApps(listOf(banana, mango), "an"))
    }

    @Test fun subsequenceOnlyForQueriesOfThreeOrMoreChars() {
        val galleon = entry("a.galleon", "Galleon")
        assertEquals(emptyList<AppEntry>(), searchApps(listOf(galleon), "gl")) // 2 chars: no subsequence
        assertEquals(listOf(galleon), searchApps(listOf(galleon), "gan"))       // 3 chars: g..a..n
        assertEquals(emptyList<AppEntry>(), searchApps(listOf(galleon), "xyz"))
    }

    @Test fun searchIgnoresCaseAndSurroundingSpaces() {
        val maps = entry("a.maps", "maps")
        assertEquals(listOf(maps), searchApps(listOf(maps), "  MAPS "))
    }

    @Test fun searchFoldsDiacriticsInBothDirections() {
        val commaLabel = entry("a.sarba", "S\u0103rb\u0103toare") // Sărbătoare, comma-below s
        val plainLabel = entry("b.plain", "Sarbatoare")
        assertEquals(listOf(commaLabel), searchApps(listOf(commaLabel), "sarbatoare"))
        assertEquals(listOf(plainLabel), searchApps(listOf(plainLabel), "s\u0103rb\u0103toare"))

        val commaT = entry("c.tara", "\u021aar\u0103") // Țară
        val plainT = entry("d.tara", "Tara")
        assertEquals(listOf(commaT), searchApps(listOf(commaT), "tara"))
        assertEquals(listOf(plainT), searchApps(listOf(plainT), "\u021bara"))

        val cedillaS = entry("e.scoala", "\u015Ecoala") // Şcoala, cedilla s
        val plainS = entry("f.scoala", "Scoala")
        assertEquals(listOf(cedillaS), searchApps(listOf(cedillaS), "scoala"))
        assertEquals(listOf(plainS), searchApps(listOf(plainS), "\u015fcoala"))
    }

    @Test fun searchFoldsTurkishI() {
        val dotless = entry("a.isik", "I\u015F\u0131k") // Işık: dotted I, cedilla s, dotless ı
        assertEquals(listOf(dotless), searchApps(listOf(dotless), "isik"))
        val dottedLabel = entry("b.ist", "Istanbul")
        assertEquals(listOf(dottedLabel), searchApps(listOf(dottedLabel), "\u0131stanbul"))
        val capitalDotted = entry("c.ist", "\u0130stanbul") // İstanbul
        assertEquals(listOf(capitalDotted), searchApps(listOf(capitalDotted), "istanbul"))
    }

    @Test fun searchAndIconsDoNotUseDefaultLocaleCaseMapping() = withLocale(Locale("tr", "TR")) {
        val title = entry("a.title", "TITLE")
        assertEquals(listOf(title), searchApps(listOf(title), "title"))
        assertEquals("I", iconText("istanbul", 1))
    }

    @Test fun searchOverFiveHundredAppsReturnsExactHits() {
        val apps = (0 until 500).map { entry("app.$it", "Application ${it.toString().padStart(3, '0')}") }
        assertEquals(listOf(apps[42]), searchApps(apps, "application 042"))
        assertEquals(listOf(apps[7]), searchApps(apps, "APPLICATION 007"))
        assertTrue(searchApps(apps, "zzzz").isEmpty())
    }

    // --- 2b. bestMatchSuggestion: clear winners and the character threshold ---

    @Test fun bestMatchSuggestionReturnsClearWinnerAndStrictlyBetterTier() {
        val atlas = entry("a.atlas", "Atlas")
        val notes = entry("b.notes", "Atlas Notes")
        assertEquals(BestMatch(atlas, 200L), bestMatchSuggestion(listOf(notes, atlas), "atlas", 3))
        // Single result in tier 0..3 is a clear winner.
        assertEquals(BestMatch(atlas, 0L), bestMatchSuggestion(listOf(atlas), "atl", 3))
        val maps = entry("c.maps", "Google Map Studio")
        val half = entry("d.gms", "Agms")
        assertEquals(BestMatch(maps, 200L), bestMatchSuggestion(listOf(half, maps), "gms", 3))
    }

    @Test fun bestMatchSuggestionRejectsAmbiguousTies() {
        val maps = entry("a.maps", "Google Maps")
        val drive = entry("b.drive", "Google Drive")
        assertNull(bestMatchSuggestion(listOf(maps, drive), "goo", 3))
        val mango = entry("c.mango", "Mango")
        val tango = entry("d.tango", "Tango")
        assertNull(bestMatchSuggestion(listOf(mango, tango), "ang", 3))
    }

    @Test fun bestMatchSuggestionHonoursMinCharsForThreeFourAndFive() {
        val atlas = entry("a.atlas", "Atlantis")
        val other = entry("b.other", "Pocket Atlantis")
        for (minChars in 3..5) {
            val below = "atlantis".take(minChars - 1)
            val at = "atlantis".take(minChars)
            val above = "atlantis".take(minChars + 1)
            // Lone result: below the limit is rejected; at and above it opens at once.
            assertNull(bestMatchSuggestion(listOf(atlas), below, minChars))
            assertEquals(BestMatch(atlas, 0L), bestMatchSuggestion(listOf(atlas), at, minChars))
            assertEquals(BestMatch(atlas, 0L), bestMatchSuggestion(listOf(atlas), above, minChars))
            // Several results: below the limit is rejected; at and above wait for a clear winner.
            assertNull(bestMatchSuggestion(listOf(atlas, other), below, minChars))
            assertEquals(BestMatch(atlas, 200L), bestMatchSuggestion(listOf(atlas, other), at, minChars))
            assertEquals(BestMatch(atlas, 200L), bestMatchSuggestion(listOf(atlas, other), above, minChars))
        }
    }

    @Test fun bestMatchSuggestionCountsFoldedCharactersWithoutSpaces() {
        val atlas = entry("a.atlas", "Atlas")
        assertNull(bestMatchSuggestion(listOf(atlas), "", 3))
        assertNull(bestMatchSuggestion(listOf(atlas), "a", 3))
        assertNull(bestMatchSuggestion(listOf(atlas), " a ", 3))
        assertNull(bestMatchSuggestion(listOf(atlas), "at", 3))
        assertNull(bestMatchSuggestion(listOf(atlas), "a\u0301t", 3))
        assertEquals(BestMatch(atlas, 0L), bestMatchSuggestion(listOf(atlas), "a\u0301tl", 3))
        assertEquals(BestMatch(atlas, 0L), bestMatchSuggestion(listOf(atlas), "  atl  ", 3))
        // Internal spaces do not count toward the threshold either.
        val spaced = entry("b.spaced", "A B C")
        assertEquals(BestMatch(spaced, 0L), bestMatchSuggestion(listOf(spaced), "a b c", 3))
        assertNull(bestMatchSuggestion(listOf(spaced), "a b", 3))
    }

    @Test fun bestMatchSuggestionFoldsDiacriticsAndCaseAtEveryThreshold() {
        val sarbatoare = entry("a.sarba", "S\u0103rb\u0103toare")
        val other = entry("b.other", "Pocket S\u0103rb\u0103toare")
        val tara = entry("c.tara", "\u021aar\u0103")
        val otherTara = entry("d.otherTara", "Pocket \u021aar\u0103")
        assertEquals(BestMatch(sarbatoare, 0L), bestMatchSuggestion(listOf(sarbatoare), "S\u0102R", 3))
        assertEquals(BestMatch(sarbatoare, 200L), bestMatchSuggestion(listOf(sarbatoare, other), "S\u0102RB", 3))
        assertEquals(BestMatch(tara, 0L), bestMatchSuggestion(listOf(tara), "tara", 3))
        assertEquals(BestMatch(tara, 200L), bestMatchSuggestion(listOf(tara, otherTara), "\u021bar", 3))
        // Folded characters count, including boundaries for 4 and 5.
        assertEquals(BestMatch(sarbatoare, 0L), bestMatchSuggestion(listOf(sarbatoare), "s\u0103rb", 4))
        assertNull(bestMatchSuggestion(listOf(sarbatoare), "s\u0103rb", 5))
        assertEquals(BestMatch(sarbatoare, 0L), bestMatchSuggestion(listOf(sarbatoare), "s\u0103rb\u0103", 5))
    }

    @Test fun bestMatchSuggestionRejectsSubstringOnlyAndSubsequenceResults() {
        val atlas = entry("a.atlas", "Atlas")
        assertNull(bestMatchSuggestion(listOf(atlas), "tlas", 3))
        val maps = entry("b.maps", "Maps")
        assertNull(bestMatchSuggestion(listOf(maps), "aps", 3))
        val axbxc = entry("c.axbxc", "Axbxc")
        assertNull(bestMatchSuggestion(listOf(axbxc), "abc", 3))
    }

    @Test fun bestMatchSuggestionWaitsByOtherResults() {
        val atlas = entry("a.atlas", "Atlas")
        val pocket = entry("b.pocket", "Pocket Atlas")
        val single = listOf(atlas)
        val several = listOf(atlas, pocket)
        assertNull(bestMatchSuggestion(single, "at", 3))
        assertNull(bestMatchSuggestion(several, "at", 3))
        assertEquals(BestMatch(atlas, 200L), bestMatchSuggestion(several, "atl", 3))
        assertEquals(BestMatch(atlas, 0L), bestMatchSuggestion(single, "atl", 3))
        assertEquals(BestMatch(atlas, 0L), bestMatchSuggestion(single, "atlas", 3))
        assertEquals(BestMatch(atlas, 200L), bestMatchSuggestion(several, "atlas", 3))
    }

    @Test fun exactNameShorterThanMinCharsDoesNotAutoOpen() {
        val x = entry("a.x", "X")
        val uber = entry("b.uber", "Uber")
        assertNull(bestMatchSuggestion(listOf(x), "x", 3))
        assertNull(bestMatchSuggestion(listOf(uber), "uber", 5))
        assertEquals(BestMatch(uber, 0L), bestMatchSuggestion(listOf(uber), "uber", 4))
    }

    // --- 3. iconText ---

    @Test fun glyphOverrideWinsWhenNotBlank() {
        assertEquals("\u2605", iconText("Maps", 1, "\u2605"))
        assertEquals("\u2605", iconText("", 2, "\u2605"))
        assertEquals("Ma", iconText("Maps", 2, "   ")) // blank glyph falls through to the label
        assertEquals("M", iconText("Maps", 1, ""))
        assertEquals("M", iconText("Maps", 1))          // null glyph
    }

    @Test fun iconTextSkipsLeadingPunctuationAndSymbols() {
        assertEquals("Ma", iconText("!!Maps", 2))
        assertEquals("Ma", iconText("\u2605\u2605Maps", 2)) // ★★Maps
        assertEquals("H", iconText("\u2026hello", 1))       // …hello
        assertEquals("Ma", iconText("  Maps", 2))
    }

    @Test fun iconTextSecondLetterSkipsWhitespaceAndPunctuation() {
        assertEquals("Gm", iconText("G Maps", 2))
        assertEquals("Ab", iconText("A.  -b", 2))
        assertEquals("Ev", iconText("e-vote", 2))
        assertEquals("C+", iconText("C++", 2))
        assertEquals("X", iconText("X !", 2))
    }

    @Test fun iconTextFallsBackWhenNothingElseExists() {
        assertEquals("!", iconText("!!!", 1))
        assertEquals("!!", iconText("!!!", 2))
        assertEquals("\u2605", iconText("\u2605\u2605", 1))
    }

    @Test fun iconTextLetterCaseRules() {
        assertEquals("M", iconText("maps", 1))
        assertEquals("Ma", iconText("Maps", 2))
        assertEquals("Ma", iconText("MAPS", 2))
        assertEquals("Ma", iconText("mAPS", 2))
        assertEquals("3d", iconText("3D", 2))
    }

    @Test fun iconTextCoercesLetterCountToOneOrTwo() {
        assertEquals("M", iconText("Maps", 0))
        assertEquals("Ma", iconText("Maps", 9))
    }

    @Test fun iconTextEmptyLabelGivesQuestionMark() {
        assertEquals("?", iconText("", 1))
        assertEquals("?", iconText("   ", 2))
    }

    @Test fun iconTextNeverSplitsGraphemeClusters() {
        // Combining sequence: e + combining acute stays one letter.
        assertEquals("E\u0301", iconText("e\u0301clair", 1))
        assertEquals("E\u0301c", iconText("e\u0301clair", 2))
        // Astral letter (Deseret small letter, surrogate pair) upper-cases as a whole.
        assertEquals("\uD801\uDC00", iconText("\uD801\uDC28abc", 1))
        // ZWJ emoji sequence stays whole when nothing else exists...
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals(family, iconText(family, 1))
        // ...and as the second letter it is not split either.
        assertEquals("A$family", iconText("A$family", 2))
        // Skin-tone modifier stays attached.
        val thumbs = "\uD83D\uDC4D\uD83C\uDFFD"
        assertEquals(thumbs, iconText(thumbs, 1))
    }

    // --- 4. matchesSecretWord ---

    @Test fun matchesSecretWordIsExactTrimmedAndCaseInsensitive() {
        val config = LauncherConfig(hidden = HiddenConfig(secretWord = "Parola"))
        assertTrue(matchesSecretWord("Parola", config))
        assertTrue(matchesSecretWord("  parola  ", config))
        assertTrue(matchesSecretWord("PAROLA", config))
        assertFalse(matchesSecretWord("parol", config))
        assertFalse(matchesSecretWord("parola!", config))
        assertFalse(matchesSecretWord("", config))
        assertFalse(matchesSecretWord("other", config))
    }

    @Test fun matchesSecretWordFalseWhenSecretBlank() {
        assertFalse(matchesSecretWord("", LauncherConfig()))
        assertFalse(matchesSecretWord("anything", LauncherConfig()))
        assertFalse(matchesSecretWord("anything", LauncherConfig(hidden = HiddenConfig(secretWord = "   "))))
    }
}
