package app.sliver.launcher.ui.settings

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.sliver.core.apps.Surface
import app.sliver.core.apps.visibleApps
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.LauncherConfig
import app.sliver.core.model.AppEntry
import app.sliver.launcher.R
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import app.sliver.core.gesture.Action
import app.sliver.launcher.ui.common.TextDialog
import app.sliver.launcher.ui.common.gestureLabel
import app.sliver.launcher.ui.common.toggleHidden
import app.sliver.launcher.ui.common.zoneLabel
import java.text.Collator

@Composable
fun HiddenPage(config: LauncherConfig, host: SettingsHost) {
    val hidden = config.hidden
    var editWord by remember { mutableStateOf(false) }
    SettingsPage(stringResource(R.string.hidden_apps), host::back) {
        NavRow(
            stringResource(R.string.hidden_list),
            pluralStringResource(R.plurals.hidden_count, hidden.apps.size, hidden.apps.size),
        ) { host.open(Route(Page.HIDDEN_APPS)) }
        val trigger = config.bindings.firstOrNull { it.action == Action.OpenHiddenDrawer }
        NavRow(
            stringResource(R.string.trigger),
            trigger?.let { "${zoneLabel(it.trigger.zone)} · ${gestureLabel(it.trigger.gesture)}" }
                ?: stringResource(R.string.action_none),
        ) { host.open(Route(Page.GESTURES)) }
        NavRow(
            stringResource(R.string.secret_word),
            stringResource(if (hidden.secretWord.isEmpty()) R.string.secret_word_off else R.string.secret_word_on),
        ) { editWord = true }
        SwitchRow(stringResource(R.string.require_auth), hidden.requireAuth) { host.setRequireAuth(it) }
        SwitchRow(stringResource(R.string.own_look), hidden.drawer != null) { own ->
            host.edit { it.copy(hidden = it.hidden.copy(drawer = if (own) it.drawer else null)) }
        }
        val ownDrawer = hidden.drawer
        if (ownDrawer != null) NavRow(
            stringResource(R.string.own_look_settings),
            stringResource(
                if (ownDrawer.layout == DrawerLayout.GRID) R.string.layout_grid
                else R.string.layout_list,
            ),
        ) { host.open(Route(Page.HIDDEN_LOOK)) }
        Note(stringResource(R.string.not_security))
    }
    if (editWord) {
        TextDialog(
            stringResource(R.string.secret_word), hidden.secretWord, stringResource(R.string.secret_word_hint),
            { editWord = false },
            learn = false,
        ) { word ->
            editWord = false
            host.edit { it.copy(hidden = it.hidden.copy(secretWord = word)) }
        }
    }
}

@Composable
fun HiddenAppsPage(config: LauncherConfig, apps: List<AppEntry>?, host: SettingsHost) {
    // Hiding an app changes neither its presence nor its order here, so the list is
    // sorted once per app list or override change, not on every toggle recomposition.
    val all = remember(apps, config.overrides) {
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        val byLabel = compareBy<AppEntry, String>(collator) { it.label }
            .thenBy { it.key.packageName }.thenBy { it.key.className }.thenBy { it.key.userSerial }
        (visibleApps(apps.orEmpty(), config, Surface.DRAWER) + visibleApps(apps.orEmpty(), config, Surface.HIDDEN))
            .sortedWith(byLabel)
    }
    SettingsLazyPage(stringResource(R.string.hidden_list), host::back) {
        if (apps != null && all.isEmpty()) item { Note(stringResource(R.string.no_apps)) }
        items(all, key = { "${it.key.packageName}:${it.key.className}:${it.key.userSerial}" }) { app ->
            SwitchRow(app.label, app.key in config.hidden.apps) { host.edit { it.toggleHidden(app.key) } }
        }
    }
}

@Composable
fun HiddenLookPage(config: LauncherConfig, host: SettingsHost) {
    SettingsPage(stringResource(R.string.own_look_settings), host::back) {
        val drawer = config.hidden.drawer
        if (drawer != null) {
            DrawerLayoutControls(drawer) { transform ->
                host.edit { current ->
                    val currentDrawer = current.hidden.drawer ?: return@edit current
                    current.copy(hidden = current.hidden.copy(drawer = transform(currentDrawer)))
                }
            }
        }
    }
}
