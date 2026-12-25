package app.sliver.launcher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.StatKind
import app.sliver.core.config.TemperatureUnit
import app.sliver.launcher.R
import app.sliver.launcher.SliverApp
import app.sliver.launcher.ui.common.rememberCitySearch

/** Appends a stat when toggled on and removes it when toggled off, keeping the chosen order. */
fun statsToggleTransform(kind: StatKind): (LauncherConfig) -> LauncherConfig = { config ->
    val stats = if (kind in config.stats) config.stats - kind else config.stats + kind
    config.copy(stats = stats)
}

/** Moves a chosen stat one place towards the front ([dir] < 0) or the back ([dir] > 0). */
fun moveStatTransform(kind: StatKind, dir: Int): (LauncherConfig) -> LauncherConfig = { config ->
    val index = config.stats.indexOf(kind)
    val target = index + dir
    if (index < 0 || target !in config.stats.indices) config
    else config.copy(stats = config.stats.toMutableList().apply {
        removeAt(index)
        add(target, kind)
    })
}

@Composable
fun WeatherPage(config: LauncherConfig, host: SettingsHost) {
    val context = LocalContext.current
    val repository = remember(context) { (context.applicationContext as? SliverApp)?.weatherRepository }
    val searchState = rememberCitySearch()
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) { onDispose { searchState.cancelSearch() } }

    fun submit() {
        searchState.search(scope, { true }) { name -> repository?.search(name) }
    }

    SettingsPage(stringResource(R.string.set_weather), host::back) {
        SwitchRow(stringResource(R.string.set_show_weather), config.weather.visible) { v ->
            host.edit { it.copy(weather = it.weather.copy(visible = v)) }
        }
        if (config.weather.visible) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    searchState.query, { searchState.onQueryChange(it) },
                    Modifier.weight(1f).testTag("weatherCity"),
                    label = { Text(stringResource(R.string.set_city)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                )
                TextButton(
                    onClick = { submit() },
                    Modifier.heightIn(min = 48.dp),
                    enabled = !searchState.searching,
                ) { Text(stringResource(R.string.search)) }
            }
            config.weather.place?.let { place ->
                NavRow(
                    stringResource(R.string.set_remove_city), place.name,
                ) { host.edit { it.copy(weather = it.weather.copy(place = null)) } }
            }
            val found = searchState.reply?.places
            when {
                searchState.reply != null && found == null -> Note(stringResource(R.string.set_search_failed))
                found != null && found.isEmpty() -> Note(stringResource(R.string.set_no_city_found))
                found != null -> found.forEach { place ->
                    NavRow(place.name) {
                        host.edit { it.copy(weather = it.weather.copy(place = place)) }
                        searchState.clear()
                    }
                }
            }
            ChoiceRow(
                stringResource(R.string.set_unit),
                listOf(
                    TemperatureUnit.CELSIUS to stringResource(R.string.set_unit_celsius),
                    TemperatureUnit.FAHRENHEIT to stringResource(R.string.set_unit_fahrenheit),
                ),
                config.weather.unit,
            ) { v -> host.edit { it.copy(weather = it.weather.copy(unit = v)) } }
            Note(stringResource(R.string.set_weather_attribution))
        }
    }
}

@Composable
fun StatsPage(config: LauncherConfig, host: SettingsHost) {
    SettingsPage(stringResource(R.string.set_device_stats), host::back) {
        StatKind.entries.forEach { kind ->
            val index = config.stats.indexOf(kind)
            val checked = index >= 0
            Column {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(checked, role = Role.Switch) {
                            host.edit(statsToggleTransform(kind))
                        }
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RowText(
                        statLabel(kind),
                        if (checked) "${index + 1}" else stringResource(R.string.set_off),
                        Modifier.weight(1f),
                    )
                    if (checked && index > 0) {
                        TextButton(
                            onClick = { host.edit(moveStatTransform(kind, -1)) },
                            Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.set_up)) }
                    }
                    if (checked && index < config.stats.lastIndex) {
                        TextButton(
                            onClick = { host.edit(moveStatTransform(kind, 1)) },
                            Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.set_down)) }
                    }
                    Switch(checked, onCheckedChange = null)
                }
                Hairline()
            }
        }
    }
}
