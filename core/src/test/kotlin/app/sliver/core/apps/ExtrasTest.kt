package app.sliver.core.apps

import app.sliver.core.config.DrawerConfig
import app.sliver.core.config.HiddenConfig
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.SortMode
import app.sliver.core.config.TopRowConfig
import app.sliver.core.config.TopRowMode
import app.sliver.core.model.AppCategory
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import org.junit.Assert.assertEquals
import org.junit.Test

class ExtrasTest {
    private val day = 24L * 60L * 60L * 1000L
    private val now = 1_800_000_000_000L

    private fun entry(
        name: String,
        category: AppCategory = AppCategory.OTHER,
        installed: Long = now - 100 * day,
    ) = AppEntry(AppKey("pkg.${name.lowercase()}", "Main", 0), name, installed, category)

    @Test fun topRowOffIsEmpty() {
        val apps = listOf(entry("Atlas", installed = now - day))
        val config = LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.OFF, count = 5))
        assertEquals(emptyList<AppEntry>(), topRowApps(apps, config, listOf(apps[0].key), now))
    }

    @Test fun topRowOffDoesNotScanApps() {
        val unreadable = object : AbstractList<AppEntry>() {
            override val size: Int = 1
            override fun get(index: Int): AppEntry = throw AssertionError("apps should not be scanned")
        }
        val config = LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.OFF, count = 5))
        assertEquals(emptyList<AppEntry>(), topRowApps(unreadable, config, emptyList(), now))
    }

    @Test fun recentFollowsHistoryOrderAndCount() {
        val apps = listOf(entry("Atlas"), entry("Beacon"), entry("Cedar"), entry("Drift"))
        val config = LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 3))
        val recent = listOf(key("Cedar"), key("Atlas"), key("Missing"), key("Cedar"), key("Beacon"))
        val result = topRowApps(apps, config, recent, now)
        assertEquals(listOf("Cedar", "Atlas", "Beacon"), result.map { it.label })
    }

    @Test fun recentNeverShowsHiddenOrUninstalledApps() {
        val atlas = entry("Atlas")
        val beacon = entry("Beacon")
        val gone = AppKey("gone.app", "Main", 0)
        val config = LauncherConfig(
            topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 5),
            hidden = HiddenConfig(apps = setOf(beacon.key)),
        )
        val result = topRowApps(listOf(atlas), config, listOf(beacon.key, gone, atlas.key), now)
        assertEquals(listOf("Atlas"), result.map { it.label })
    }

    @Test fun newListsOnlyLastFourteenDaysNewestFirstAndCount() {
        val justNow = entry("Fresh", installed = now)
        val yesterday = entry("Young", installed = now - day)
        val exactly14 = entry("Edge", installed = now - 14 * day)
        val tooOld = entry("Old", installed = now - 14 * day - 1)
        val future = entry("Future", installed = now + 1)
        val hidden = entry("Hidden", installed = now - day)
        val config = LauncherConfig(
            topRow = TopRowConfig(mode = TopRowMode.NEW, count = 3),
            hidden = HiddenConfig(apps = setOf(hidden.key)),
        )
        val result = topRowApps(
            listOf(tooOld, yesterday, exactly14, future, hidden, justNow),
            config,
            emptyList(),
            now,
        )
        assertEquals(listOf("Fresh", "Young", "Edge"), result.map { it.label })
    }

    @Test fun newHonoursConfiguredCount() {
        val apps = (0..5).map { entry("App$it", installed = now - it * day) }
        val config = LauncherConfig(topRow = TopRowConfig(mode = TopRowMode.NEW, count = 3))
        assertEquals(listOf("App0", "App1", "App2"), topRowApps(apps, config, emptyList(), now).map { it.label })
    }

    @Test fun topRowUsesOverrideLabels() {
        val atlas = entry("Atlas", installed = now - day)
        val config = LauncherConfig(
            topRow = TopRowConfig(mode = TopRowMode.RECENT, count = 3),
            overrides = listOf(app.sliver.core.config.AppOverride(atlas.key, label = "Renamed")),
        )
        assertEquals(listOf("Renamed"), topRowApps(listOf(atlas), config, listOf(atlas.key), now).map { it.label })
    }

    @Test fun foldersGroupByCategoryInEnumOrderAndSmallCategoriesGoToOtherLast() {
        val apps = listOf(
            entry("G1", AppCategory.GAMES),
            entry("G2", AppCategory.GAMES),
            entry("A1", AppCategory.AUDIO), // only one -> OTHER
            entry("V1", AppCategory.VIDEO),
            entry("V2", AppCategory.VIDEO),
            entry("O1", AppCategory.OTHER),
            entry("P1", AppCategory.PRODUCTIVITY),
            entry("P2", AppCategory.PRODUCTIVITY),
            entry("P3", AppCategory.PRODUCTIVITY),
        )
        val folders = autoFolders(apps, LauncherConfig())
        assertEquals(
            listOf(
                AppCategory.GAMES,
                AppCategory.VIDEO,
                AppCategory.PRODUCTIVITY,
                AppCategory.OTHER,
            ),
            folders.map { it.category },
        )
        assertEquals(listOf("G1", "G2"), folders[0].apps.map { it.label })
        assertEquals(listOf("V1", "V2"), folders[1].apps.map { it.label })
        assertEquals(listOf("P1", "P2", "P3"), folders[2].apps.map { it.label })
        assertEquals(listOf("A1", "O1"), folders.last().apps.map { it.label })
        assertEquals(AppCategory.OTHER, folders.last().category)
    }

    @Test fun foldersExcludeHiddenAppsAndKeepSingleOtherFolder() {
        val atlas = entry("Atlas", AppCategory.GAMES)
        val beacon = entry("Beacon", AppCategory.GAMES)
        val hidden = entry("Hidden", AppCategory.GAMES)
        val config = LauncherConfig(hidden = HiddenConfig(apps = setOf(hidden.key)))
        val folders = autoFolders(listOf(atlas, beacon, hidden), config)
        assertEquals(listOf(AppCategory.GAMES), folders.map { it.category })
        assertEquals(listOf("Atlas", "Beacon"), folders.single().apps.map { it.label })

        val single = entry("Solo", AppCategory.IMAGES)
        val singleFolders = autoFolders(listOf(single), LauncherConfig())
        assertEquals(listOf(AppCategory.OTHER), singleFolders.map { it.category })
        assertEquals(listOf("Solo"), singleFolders.single().apps.map { it.label })
    }

    @Test fun foldersKeepDrawerSortInsideEachCategory() {
        val old = entry("Old", AppCategory.GAMES, installed = now - 5 * day)
        val new = entry("New", AppCategory.GAMES, installed = now - day)
        val config = LauncherConfig(drawer = DrawerConfig(sort = SortMode.RECENTLY_INSTALLED))
        val folders = autoFolders(listOf(old, new), config)
        assertEquals(listOf("New", "Old"), folders.single().apps.map { it.label })
    }

    @Test fun foldersEmptyWhenNoVisibleApps() {
        val hidden = entry("Hidden", AppCategory.GAMES)
        val config = LauncherConfig(hidden = HiddenConfig(apps = setOf(hidden.key)))
        assertEquals(emptyList<AppFolder>(), autoFolders(listOf(hidden), config))
        assertEquals(emptyList<AppFolder>(), autoFolders(emptyList(), LauncherConfig()))
    }

    @Test fun letterIndexFoldDiacriticsDigitsSymbolsAndRenamedLabels() {
        val apps = listOf(
            entry("Școala"),
            entry("Țară"),
            entry("Éclair"),
            entry("123 Notes"),
            entry("!Bang"),
            entry("Alt"),
            entry("Știri"),
            entry("Înghețată"),
            entry("Renamed from Zed").copy(label = "Obsidian"),
        )
        assertEquals(
            listOf("S" to 0, "T" to 1, "E" to 2, "#" to 3, "A" to 5, "I" to 7, "O" to 8),
            letterIndex(apps),
        )
    }

    @Test fun letterIndexHandlesEmptyAndSymbolOnlyLabels() {
        assertEquals(emptyList<Pair<String, Int>>(), letterIndex(emptyList()))
        assertEquals(
            listOf("#" to 0, "B" to 2),
            letterIndex(listOf(entry("42"), entry("   ").copy(label = ""), entry("Beta"))),
        )
    }

    @Test fun letterIndexKeepsSupplementaryPlaneLettersIntact() {
        val deseret = entry("deseret").copy(label = "\uD801\uDC28abc")
        assertEquals(listOf("\uD801\uDC00" to 0), letterIndex(listOf(deseret)))
    }

    private fun key(name: String) = AppKey("pkg.${name.lowercase()}", "Main", 0)
}
