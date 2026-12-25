package app.sliver.core.apps

import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.SortMode
import app.sliver.core.model.AppEntry
import java.text.BreakIterator
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

enum class Surface { HOME, DRAWER, SEARCH, HIDDEN }

fun visibleApps(apps: List<AppEntry>, config: LauncherConfig, surface: Surface): List<AppEntry> {
    val overrides = config.overrides.associateBy { it.key }
    val candidates = apps.asSequence()
        .filter { (it.key in config.hidden.apps) == (surface == Surface.HIDDEN) }
        .map { entry ->
            val label = overrides[entry.key]?.label?.takeIf { it.isNotBlank() }
            label?.let { entry.copy(label = it) } ?: entry
        }
    if (surface == Surface.HOME) {
        val byKey = candidates.associateBy { it.key }
        return config.favorites.distinct().mapNotNull(byKey::get)
    }
    // PRIMARY strength: case and diacritics do not affect ordering; the key tie-breaks keep it deterministic.
    val visible = candidates.toList()
    val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
    val keys = visible.associateWith { collator.getCollationKey(it.label) }
    val alphabetical = compareBy<AppEntry> { keys.getValue(it) }
        .thenBy { it.key.packageName }.thenBy { it.key.className }.thenBy { it.key.userSerial }
    val drawer = if (surface == Surface.HIDDEN) config.hidden.drawer ?: config.drawer else config.drawer
    val order = when (drawer.sort) {
        SortMode.ALPHABETICAL -> alphabetical
        SortMode.RECENTLY_INSTALLED -> compareByDescending(AppEntry::firstInstallTime).then(alphabetical)
    }
    return visible.sortedWith(order)
}

fun matchesSecretWord(query: String, config: LauncherConfig): Boolean {
    val secret = config.hidden.secretWord.trim()
    return secret.isNotEmpty() && query.trim().equals(secret, ignoreCase = true)
}

// ROOT, never the default locale: under a Turkish locale "I" would lower-case to dotless "ı".
// NFD plus mark stripping folds both Romanian s/t forms (comma below U+0326, cedilla U+0327) to plain s/t.
// Code-point iteration keeps supplementary-plane letters intact.
internal fun foldDiacritics(text: String): String {
    val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
    val out = StringBuilder(decomposed.length)
    var index = 0
    while (index < decomposed.length) {
        val point = decomposed.codePointAt(index)
        index += Character.charCount(point)
        when {
            point == '\u0131'.code -> out.append('i') // dotless i has no decomposition; fold it onto i like dotted İ (via its dot mark)
            else -> {
                val type = Character.getType(point)
                if (type != Character.NON_SPACING_MARK.toInt() && type != Character.ENCLOSING_MARK.toInt()) {
                    out.appendCodePoint(point)
                }
            }
        }
    }
    return out.toString()
}

private fun String.searchable(): String = foldDiacritics(lowercase(Locale.ROOT))

private fun wordsOf(s: String): List<String> {
    val words = ArrayList<String>()
    val current = StringBuilder()
    for (ch in s) {
        if (ch.isLetterOrDigit()) current.append(ch)
        else if (current.isNotEmpty()) {
            words.add(current.toString())
            current.setLength(0)
        }
    }
    if (current.isNotEmpty()) words.add(current.toString())
    return words
}

private fun isSubsequence(needle: String, haystack: String): Boolean {
    var i = 0
    for (ch in haystack) {
        if (i < needle.length && ch == needle[i]) i++
        if (i == needle.length) return true
    }
    return i == needle.length
}

private fun rankedMatches(apps: List<AppEntry>, needle: String): List<Pair<AppEntry, Int>> {
    val needleFlat = needle.filter { !it.isWhitespace() }
    val allowSubsequence = needleFlat.length >= 3
    // Tier order, best first: exact, label prefix, word prefix, initials, substring, subsequence.
    val scored = ArrayList<Pair<AppEntry, Int>>(apps.size)
    for (entry in apps) {
        val label = entry.label.searchable()
        val tier = when {
            label == needle -> 0
            label.startsWith(needle) -> 1
            else -> {
                val words = wordsOf(label)
                when {
                    words.any { it.startsWith(needle) } -> 2
                    needleFlat.isNotEmpty() && words.map { it.first() }.joinToString("").startsWith(needleFlat) -> 3
                    label.contains(needle) -> 4
                    allowSubsequence && isSubsequence(needleFlat, label) -> 5
                    else -> -1
                }
            }
        }
        if (tier >= 0) scored.add(entry to tier)
    }
    // Explicit input-index tie-break: equal tiers keep the caller's order regardless of sort stability.
    return scored.withIndex().sortedWith(compareBy({ it.value.second }, { it.index })).map { it.value }
}

fun searchApps(apps: List<AppEntry>, query: String): List<AppEntry> {
    val needle = query.trim().searchable()
    if (needle.isEmpty()) return apps
    return rankedMatches(apps, needle).map { it.first }
}

/** A clear best match and how long the drawer should wait before launching it (0 = at once). */
data class BestMatch(val app: AppEntry, val waitMs: Long)

/**
 * The only plausible automatic match: a clear tier 0..3 winner for [minChars]+ non-space characters.
 * Wait is 200 ms when other results exist and 0 ms for a lone result.
 */
fun bestMatchSuggestion(apps: List<AppEntry>, query: String, minChars: Int): BestMatch? {
    val needle = query.trim().searchable()
    val chars = needle.count { !it.isWhitespace() }
    if (chars < minChars) return null
    val ranked = rankedMatches(apps, needle)
    val first = ranked.firstOrNull() ?: return null
    if (first.second !in 0..3) return null
    val second = ranked.getOrNull(1)
    if (second != null && second.second <= first.second) return null
    val waitMs = if (second == null) 0L else 200L
    return BestMatch(first.first, waitMs)
}

private fun String.isSignificant(): Boolean {
    if (isEmpty()) return false
    return when (Character.getType(Character.codePointAt(this, 0))) {
        Character.CONNECTOR_PUNCTUATION.toInt(),
        Character.DASH_PUNCTUATION.toInt(),
        Character.START_PUNCTUATION.toInt(),
        Character.END_PUNCTUATION.toInt(),
        Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
        Character.FINAL_QUOTE_PUNCTUATION.toInt(),
        Character.OTHER_PUNCTUATION.toInt(),
        Character.MATH_SYMBOL.toInt(),
        Character.CURRENCY_SYMBOL.toInt(),
        Character.MODIFIER_SYMBOL.toInt(),
        Character.OTHER_SYMBOL.toInt(),
        Character.SPACE_SEPARATOR.toInt(),
        Character.LINE_SEPARATOR.toInt(),
        Character.PARAGRAPH_SEPARATOR.toInt(),
        Character.CONTROL.toInt(),
        Character.FORMAT.toInt(),
        Character.UNASSIGNED.toInt(),
        -> false
        else -> true
    }
}

private fun String.isSeparator(): Boolean {
    val point = Character.codePointAt(this, 0)
    if (Character.isWhitespace(point) || Character.isSpaceChar(point)) return true
    return when (Character.getType(point)) {
        Character.CONNECTOR_PUNCTUATION.toInt(),
        Character.DASH_PUNCTUATION.toInt(),
        Character.START_PUNCTUATION.toInt(),
        Character.END_PUNCTUATION.toInt(),
        Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
        Character.FINAL_QUOTE_PUNCTUATION.toInt(),
        Character.OTHER_PUNCTUATION.toInt(),
        -> true
        else -> false
    }
}

fun iconText(label: String, letterCount: Int, glyph: String? = null): String {
    glyph?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val text = label.trim()
    if (text.isEmpty()) return "?"
    // BreakIterator yields grapheme clusters: surrogate pairs, combining sequences and ZWJ emoji stay whole.
    val clusters = ArrayList<String>()
    val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
    var start = 0
    var end = breaks.next()
    while (end != BreakIterator.DONE) {
        clusters.add(text.substring(start, end))
        start = end
        end = breaks.next()
    }
    // Skip leading punctuation/symbols; fall back to the first cluster when nothing else exists.
    val first = clusters.indexOfFirst { it.isSignificant() }.takeIf { it >= 0 } ?: 0
    val count = letterCount.coerceIn(1, 2)
    val letter = clusters[first].uppercase(Locale.ROOT)
    if (count == 1) return letter
    // The second letter skips whitespace and punctuation ("G Maps" is "Gm"), but keeps symbols and emoji.
    // A label made only of punctuation keeps its first two clusters.
    val rest = clusters.drop(first + 1)
    val second = (if (clusters[first].isSignificant()) rest.firstOrNull { !it.isSeparator() } else rest.firstOrNull())
        ?: return letter
    return letter + second.lowercase(Locale.ROOT)
}
