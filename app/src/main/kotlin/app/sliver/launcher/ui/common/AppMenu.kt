package app.sliver.launcher.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.sliver.core.config.AppOverride
import app.sliver.core.config.LauncherConfig
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import app.sliver.launcher.R
import java.text.BreakIterator

fun LauncherConfig.withOverride(key: AppKey, change: (AppOverride) -> AppOverride): LauncherConfig {
    val next = change(overrides.firstOrNull { it.key == key } ?: AppOverride(key))
    val others = overrides.filterNot { it.key == key }
    return copy(overrides = if (next.label == null && next.glyph == null) others else others + next)
}

fun LauncherConfig.toggleFavorite(key: AppKey): LauncherConfig =
    copy(favorites = if (key in favorites) favorites - key else favorites + key)

fun LauncherConfig.toggleHidden(key: AppKey): LauncherConfig =
    copy(hidden = hidden.copy(apps = if (key in hidden.apps) hidden.apps - key else hidden.apps + key))

interface AppActions {
    fun edit(transform: (LauncherConfig) -> LauncherConfig)
    fun launch(key: AppKey)
    fun appInfo(key: AppKey)
    fun uninstall(key: AppKey)
}

/** Cuts between graphemes, so an emoji is never left half written. */
internal fun String.takeLetters(count: Int): String {
    val breaks = BreakIterator.getCharacterInstance().apply { setText(this@takeLetters) }
    var end = 0
    repeat(count) {
        val next = breaks.next()
        if (next == BreakIterator.DONE) return this
        end = next
    }
    return substring(0, end)
}

private enum class MenuStep { MENU, RENAME, LETTER }

@Composable
fun AppMenu(app: AppEntry, config: LauncherConfig, actions: AppActions, onDismiss: () -> Unit) {
    var step by remember { mutableStateOf(MenuStep.MENU) }
    val override = config.overrides.firstOrNull { it.key == app.key }
    fun done(block: () -> Unit) {
        onDismiss()
        block()
    }
    when (step) {
        MenuStep.MENU -> MenuDialog(app.label, onDismiss) {
            val hidden = app.key in config.hidden.apps
            if (!hidden) {
                MenuRow(stringResource(if (app.key in config.favorites) R.string.remove_from_home else R.string.add_to_home)) {
                    done { actions.edit { it.toggleFavorite(app.key) } }
                }
            }
            MenuRow(stringResource(R.string.rename)) { step = MenuStep.RENAME }
            MenuRow(stringResource(R.string.change_letter)) { step = MenuStep.LETTER }
            MenuRow(stringResource(if (hidden) R.string.unhide else R.string.hide)) {
                done { actions.edit { it.toggleHidden(app.key) } }
            }
            MenuRow(stringResource(R.string.app_info)) { done { actions.appInfo(app.key) } }
            MenuRow(stringResource(R.string.uninstall)) { done { actions.uninstall(app.key) } }
        }
        MenuStep.RENAME -> TextDialog(
            stringResource(R.string.rename), app.label, stringResource(R.string.rename_hint), onDismiss,
        ) { value ->
            done { actions.edit { c -> c.withOverride(app.key) { it.copy(label = value.ifEmpty { null }) } } }
        }
        MenuStep.LETTER -> TextDialog(
            stringResource(R.string.change_letter), override?.glyph.orEmpty(), stringResource(R.string.letter_hint), onDismiss,
        ) { value ->
            done { actions.edit { c -> c.withOverride(app.key) { it.copy(glyph = value.takeLetters(4).ifEmpty { null }) } } }
        }
    }
}
