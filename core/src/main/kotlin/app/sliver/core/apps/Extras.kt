package app.sliver.core.apps

import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.TopRowMode
import app.sliver.core.model.AppCategory
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import java.util.Locale

private const val NEW_APP_WINDOW_MS = 14L * 24L * 60L * 60L * 1000L

data class AppFolder(val category: AppCategory, val apps: List<AppEntry>)

fun topRowApps(
    apps: List<AppEntry>,
    config: LauncherConfig,
    recent: List<AppKey>,
    now: Long,
): List<AppEntry> {
    val count = config.topRow.count.coerceAtLeast(0)
    if (config.topRow.mode == TopRowMode.OFF || count == 0) return emptyList()
    val visible = visibleApps(apps, config, Surface.DRAWER)
    return when (config.topRow.mode) {
        TopRowMode.OFF -> emptyList()
        TopRowMode.RECENT -> {
            val byKey = visible.associateBy { it.key }
            recent.asSequence().distinct().mapNotNull(byKey::get).take(count).toList()
        }
        TopRowMode.NEW -> visible
            .filter { app -> now - app.firstInstallTime in 0..NEW_APP_WINDOW_MS }
            .sortedByDescending { it.firstInstallTime }
            .take(count)
    }
}

fun autoFolders(apps: List<AppEntry>, config: LauncherConfig): List<AppFolder> {
    val visible = visibleApps(apps, config, Surface.DRAWER)
    val byCategory = visible.groupBy { it.category }
    val kept = AppCategory.entries.filter { it != AppCategory.OTHER && (byCategory[it]?.size ?: 0) >= 2 }
    val folders = buildList {
        kept.forEach { category -> add(AppFolder(category, byCategory.getValue(category))) }
        val rest = visible.filter { it.category !in kept }
        if (rest.isNotEmpty()) add(AppFolder(AppCategory.OTHER, rest))
    }
    return folders
}

fun letterIndex(apps: List<AppEntry>): List<Pair<String, Int>> {
    val first = LinkedHashMap<String, Int>()
    apps.forEachIndexed { index, app ->
        val letter = railLetter(app.label)
        if (letter !in first) first[letter] = index
    }
    return first.map { it.key to it.value }
}

private fun railLetter(label: String): String {
    val trimmed = label.trim()
    if (trimmed.isEmpty()) return "#"
    val folded = foldDiacritics(trimmed)
    if (folded.isEmpty()) return "#"
    val first = String(Character.toChars(folded.codePointAt(0))).uppercase(Locale.ROOT)
    val upper = first.codePointAt(0)
    if (!Character.isLetter(upper)) return "#"
    return String(Character.toChars(upper))
}
