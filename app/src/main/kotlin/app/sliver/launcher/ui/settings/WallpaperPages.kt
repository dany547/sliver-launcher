package app.sliver.launcher.ui.settings

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sliver.core.config.ConfigLimits
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.WallpaperSource
import app.sliver.core.config.WallpaperStyle
import app.sliver.core.config.WallpaperTarget
import app.sliver.core.config.WallpaperTone
import app.sliver.launcher.R
import app.sliver.launcher.SliverApp
import app.sliver.launcher.data.WallpaperChanger
import app.sliver.launcher.data.WallpaperCredit
import app.sliver.launcher.data.WallpaperError
import app.sliver.launcher.data.WallpaperState
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import kotlin.math.roundToInt

/** Turns a source on, or off unless it is the last one on. */
internal fun wallpaperSourceToggle(
    config: LauncherConfig,
    source: WallpaperSource,
    on: Boolean,
): LauncherConfig {
    val wallpaper = config.wallpaper
    val sources = if (on) wallpaper.sources + source
    else if (wallpaper.sources.size <= 1) wallpaper.sources
    else wallpaper.sources - source
    return config.copy(wallpaper = wallpaper.copy(sources = sources))
}

/** The last readable part of a document-tree URI, for showing the chosen folder by name. */
internal fun wallpaperFolderName(folder: String?): String? {
    val segment = folder?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        ?.lastPathSegment ?: return null
    val decoded = runCatching { Uri.decode(segment) }.getOrDefault(segment)
    val name = decoded.substringAfterLast('/').substringAfterLast(':').trim()
    return name.takeIf { it.isNotBlank() }
}

/** Links open only over HTTPS, with a real host. */
internal fun httpsUrlOrNull(url: String?): String? {
    val uri = url?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return null
    return url.takeIf { uri.scheme == "https" && !uri.host.isNullOrBlank() }
}

@Composable
internal fun wallpaperStyleLabel(style: WallpaperStyle): String = stringResource(
    when (style) {
        WallpaperStyle.MINIMAL -> R.string.wp_style_minimal
        WallpaperStyle.NATURE -> R.string.wp_style_nature
        WallpaperStyle.MOUNTAINS -> R.string.wp_style_mountains
        WallpaperStyle.OCEAN -> R.string.wp_style_ocean
        WallpaperStyle.CITY -> R.string.wp_style_city
        WallpaperStyle.ARCHITECTURE -> R.string.wp_style_architecture
        WallpaperStyle.SPACE -> R.string.wp_style_space
        WallpaperStyle.ABSTRACT -> R.string.wp_style_abstract
        WallpaperStyle.TEXTURE -> R.string.wp_style_texture
        WallpaperStyle.CLASSIC_ART -> R.string.wp_style_classic_art
        WallpaperStyle.CUSTOM -> R.string.wp_style_custom
    },
)

@Composable
internal fun wallpaperSourceLabel(source: WallpaperSource): String = stringResource(
    when (source) {
        WallpaperSource.COMMONS -> R.string.wp_source_commons
        WallpaperSource.OPENVERSE -> R.string.wp_source_openverse
        WallpaperSource.MET -> R.string.wp_source_met
        WallpaperSource.FOLDER -> R.string.wp_source_folder
        WallpaperSource.GENERATED -> R.string.wp_source_generated
    },
)

@Composable
private fun wallpaperToneLabel(tone: WallpaperTone): String = stringResource(
    when (tone) {
        WallpaperTone.AUTO -> R.string.wp_tone_auto
        WallpaperTone.ANY -> R.string.wp_tone_any
        WallpaperTone.DARK -> R.string.wp_tone_dark
        WallpaperTone.LIGHT -> R.string.wp_tone_light
        WallpaperTone.MONO -> R.string.wp_tone_mono
        WallpaperTone.WARM -> R.string.wp_tone_warm
        WallpaperTone.COOL -> R.string.wp_tone_cool
    },
)

@Composable
private fun wallpaperTargetLabel(target: WallpaperTarget): String = stringResource(
    when (target) {
        WallpaperTarget.HOME -> R.string.wp_target_home
        WallpaperTarget.LOCK -> R.string.wp_target_lock
        WallpaperTarget.BOTH -> R.string.wp_target_both
    },
)

@Composable
private fun wallpaperErrorText(error: WallpaperError): String = stringResource(
    when (error) {
        WallpaperError.NO_NETWORK -> R.string.wp_err_no_network
        WallpaperError.WAITING_FOR_WIFI -> R.string.wp_err_waiting_for_wifi
        WallpaperError.NOTHING_FOUND -> R.string.wp_err_nothing_found
        WallpaperError.NO_FOLDER -> R.string.wp_err_no_folder
        WallpaperError.LIMIT_REACHED -> R.string.wp_err_limit_reached
        WallpaperError.FAILED -> R.string.wp_err_failed
    },
)

/** One short credit line: title, author and licence joined, skipping the parts that are missing. */
@Composable
internal fun wallpaperCreditLine(credit: WallpaperCredit?): String? {
    if (credit == null) return null
    val parts = listOfNotNull(
        credit.title.takeIf { it.isNotBlank() },
        credit.creator?.takeIf { it.isNotBlank() },
        (credit.license ?: credit.licenseUrl)?.takeIf { it.isNotBlank() },
    )
    return parts.joinToString(" · ").takeIf { it.isNotBlank() }
}

@Composable
private fun rememberWallpaperChanger(): WallpaperChanger? {
    val context = LocalContext.current
    return remember(context) { (context.applicationContext as? SliverApp)?.wallpaperChanger }
}

@Composable
private fun rememberWallpaperState(): WallpaperState {
    val changer = rememberWallpaperChanger() ?: return WallpaperState()
    val state by changer.state.collectAsStateWithLifecycle(initialValue = WallpaperState())
    return state
}

@Composable
internal fun WallpaperPage(config: LauncherConfig, host: SettingsHost) {
    val wallpaper = config.wallpaper
    val changer = rememberWallpaperChanger()
    val state = rememberWallpaperState()
    var draft by remember(wallpaper.query) { mutableStateOf(wallpaper.query) }

    fun saveQuery() {
        host.edit { it.copy(wallpaper = it.wallpaper.copy(query = draft.trim())) }
    }

    val sourceLabelPairs = WallpaperSource.entries.map { it to wallpaperSourceLabel(it) }
    val sourcesValue = sourceLabelPairs.filter { it.first in wallpaper.sources }.joinToString(" · ") { it.second }

    SettingsPage(stringResource(R.string.wp_wallpaper), host::back) {
        SwitchRow(stringResource(R.string.wp_daily_wallpaper), wallpaper.enabled) { v ->
            host.edit { it.copy(wallpaper = it.wallpaper.copy(enabled = v)) }
        }
        if (!wallpaper.enabled) Note(stringResource(R.string.wp_replaces))
        ChoiceRow(
            stringResource(R.string.wp_apply_to),
            WallpaperTarget.entries.map { it to wallpaperTargetLabel(it) },
            wallpaper.target,
        ) { v -> host.edit { it.copy(wallpaper = it.wallpaper.copy(target = v)) } }
        ChoiceRow(
            stringResource(R.string.set_style),
            WallpaperStyle.entries.map { it to wallpaperStyleLabel(it) },
            wallpaper.style,
        ) { v -> host.edit { it.copy(wallpaper = it.wallpaper.copy(style = v)) } }
        if (wallpaper.style == WallpaperStyle.CUSTOM) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    draft, { draft = it },
                    Modifier.weight(1f).testTag("wallpaperQuery"),
                    label = { Text(stringResource(R.string.wp_your_search)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { saveQuery() }),
                )
                TextButton(
                    onClick = { saveQuery() },
                    Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.search)) }
            }
        }
        ChoiceRow(
            stringResource(R.string.wp_tone),
            WallpaperTone.entries.map { it to wallpaperToneLabel(it) },
            wallpaper.tone,
        ) { v -> host.edit { it.copy(wallpaper = it.wallpaper.copy(tone = v)) } }
        NavRow(stringResource(R.string.wp_sources), sourcesValue.takeIf { it.isNotBlank() }) {
            host.open(Route(Page.WALLPAPER_SOURCES))
        }
        val nextSummary = when {
            state.working -> stringResource(R.string.wp_working)
            state.error != null -> wallpaperErrorText(state.error)
            else -> null
        }
        NavRow(stringResource(R.string.wp_next_image), nextSummary) {
            if (!state.working) changer?.next()
        }
        if (state.working) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        wallpaperCreditLine(state.credit)?.let { Note(it) }
        SliderRow(
            stringResource(R.string.wallpaper_dim), config.style.wallpaperDim,
            ConfigLimits.WALLPAPER_DIM_MIN..ConfigLimits.WALLPAPER_DIM_MAX, 0.05f,
            { "${(it * 100).roundToInt()}%" },
        ) { v -> host.edit { it.copy(style = it.style.copy(wallpaperDim = v)) } }
        NavRow(stringResource(R.string.advanced)) { host.open(Route(Page.WALLPAPER_ADVANCED)) }
    }
}

@Composable
internal fun WallpaperSourcesPage(config: LauncherConfig, host: SettingsHost) {
    val wallpaper = config.wallpaper
    val folderName = wallpaperFolderName(wallpaper.folder)
    SettingsPage(stringResource(R.string.wp_sources), host::back) {
        SwitchRow(
            stringResource(R.string.wp_source_commons), WallpaperSource.COMMONS in wallpaper.sources,
            summary = stringResource(R.string.wp_source_commons_desc),
        ) { v -> host.edit { wallpaperSourceToggle(it, WallpaperSource.COMMONS, v) } }
        SwitchRow(
            stringResource(R.string.wp_source_openverse), WallpaperSource.OPENVERSE in wallpaper.sources,
            summary = stringResource(R.string.wp_source_openverse_desc),
        ) { v -> host.edit { wallpaperSourceToggle(it, WallpaperSource.OPENVERSE, v) } }
        SwitchRow(
            stringResource(R.string.wp_source_met), WallpaperSource.MET in wallpaper.sources,
            summary = stringResource(R.string.wp_source_met_desc),
        ) { v -> host.edit { wallpaperSourceToggle(it, WallpaperSource.MET, v) } }
        FolderSourceRow(
            checked = WallpaperSource.FOLDER in wallpaper.sources,
            summary = folderName ?: stringResource(R.string.wp_no_folder),
            onPick = { host.pickWallpaperFolder() },
            onToggle = { v ->
                if (v && wallpaper.folder == null) host.pickWallpaperFolder()
                else host.edit { wallpaperSourceToggle(it, WallpaperSource.FOLDER, v) }
            },
        )
        SwitchRow(
            stringResource(R.string.wp_source_generated), WallpaperSource.GENERATED in wallpaper.sources,
            summary = stringResource(R.string.wp_source_generated_desc),
        ) { v -> host.edit { wallpaperSourceToggle(it, WallpaperSource.GENERATED, v) } }
    }
}

/** The folder row: tapping the words picks (or changes) the folder; the switch turns the source on or off. */
@Composable
private fun FolderSourceRow(checked: Boolean, summary: String, onPick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val folderLabel = stringResource(R.string.wp_source_folder)
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onPick),
                contentAlignment = Alignment.CenterStart,
            ) {
                RowText(folderLabel, summary)
            }
            Switch(
                checked, onCheckedChange = onToggle,
                modifier = Modifier.semantics { contentDescription = folderLabel },
            )
        }
        Hairline()
    }
}

@Composable
internal fun WallpaperAdvancedPage(config: LauncherConfig, host: SettingsHost) {
    val wallpaper = config.wallpaper
    val state = rememberWallpaperState()
    val credit = state.credit
    SettingsPage(stringResource(R.string.advanced), host::back) {
        SwitchRow(stringResource(R.string.wp_wifi_only), wallpaper.wifiOnly) { v ->
            host.edit { it.copy(wallpaper = it.wallpaper.copy(wifiOnly = v)) }
        }
        if (credit == null) {
            Note(stringResource(R.string.wp_no_image))
        } else {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                RowText(stringResource(R.string.wp_credit_title), credit.title)
                credit.creator?.takeIf { it.isNotBlank() }?.let { creator ->
                    RowText(stringResource(R.string.wp_author), creator)
                }
                (credit.license ?: credit.licenseUrl)?.takeIf { it.isNotBlank() }?.let { licence ->
                    RowText(stringResource(R.string.wp_licence), licence)
                }
            }
            httpsUrlOrNull(credit.pageUrl)?.let { url ->
                NavRow(stringResource(R.string.wp_open_image_page), url) { host.openLink(url) }
            }
        }
    }
}
