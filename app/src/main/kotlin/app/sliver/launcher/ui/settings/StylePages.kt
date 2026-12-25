package app.sliver.launcher.ui.settings

import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.sliver.core.config.ConfigLimits
import app.sliver.core.config.IconFill
import app.sliver.core.config.IconSpec
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.ThemeMode
import app.sliver.core.config.applyPreset
import app.sliver.core.model.AppEntry
import app.sliver.launcher.R
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import app.sliver.launcher.ui.common.presetNames
import kotlin.math.roundToInt

private fun percent(value: Float) = "${(value * 100).roundToInt()}%"

@Composable
private fun PresetsLine(config: LauncherConfig, host: SettingsHost) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).horizontalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        presetNames().forEach { (preset, name) ->
            val selected = applyPreset(config, preset) == config
            Box(
                Modifier.heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton) {
                    host.edit { applyPreset(it, preset) }
                },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    name,
                    maxLines = 1, softWrap = false,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = if (selected) FontWeight.Normal else FontWeight.Light,
                        textDecoration = if (selected) TextDecoration.Underline else null,
                    ),
                    color = if (selected) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun LauncherConfig.icons(change: IconSpec) = copy(style = style.copy(icon = change))

@Composable
internal fun StylePage(config: LauncherConfig, apps: List<AppEntry>?, host: SettingsHost) {
    var preview by remember(config) { mutableStateOf(config) }
    val icon = config.style.icon
    val shapeValue = when (icon.cornerPercent) {
        50 -> stringResource(R.string.set_shape_circle)
        25 -> stringResource(R.string.set_shape_rounded)
        0 -> stringResource(R.string.set_shape_square)
        else -> "${icon.cornerPercent}%"
    }
    SettingsPage(
        stringResource(R.string.set_style), host::back,
        // The preview follows the real layout; only the icon-size drag forces the grid.
        preview = { StylePreview(apps, preview) },
    ) {
        PresetsLine(config, host)
        ChoiceRow(
            stringResource(R.string.theme),
            listOf(
                ThemeMode.SYSTEM to stringResource(R.string.follow_system),
                ThemeMode.LIGHT to stringResource(R.string.theme_light),
                ThemeMode.DARK to stringResource(R.string.theme_dark),
            ),
            config.style.theme,
        ) { v -> host.edit { it.copy(style = it.style.copy(theme = v)) } }
        ChoiceRow(
            stringResource(R.string.set_icon_shape),
            listOf(
                50 to stringResource(R.string.set_shape_circle),
                25 to stringResource(R.string.set_shape_rounded),
                0 to stringResource(R.string.set_shape_square),
            ),
            icon.cornerPercent,
            summary = shapeValue,
        ) { v ->
            host.edit { it.icons(it.style.icon.copy(cornerPercent = v)) }
        }
        SliderRow(
            stringResource(R.string.icon_size), icon.sizeDp,
            ConfigLimits.ICON_SIZE_MIN_DP..ConfigLimits.ICON_SIZE_MAX_DP, 2f, { "${it.roundToInt()} dp" },
            { preview = preview.gridPreview().icons(preview.style.icon.copy(sizeDp = it)) },
        ) { v -> host.edit { it.icons(it.style.icon.copy(sizeDp = v)) } }
        NavRow(stringResource(R.string.set_fonts), fontsSubtitle(config)) { host.open(Route(Page.FONTS)) }
        NavRow(stringResource(R.string.advanced)) { host.open(Route(Page.STYLE_ADVANCED)) }
    }
}

@Composable
internal fun StyleAdvancedPage(config: LauncherConfig, apps: List<AppEntry>?, host: SettingsHost) {
    var preview by remember(config) { mutableStateOf(config) }
    val icon = config.style.icon
    SettingsPage(
        stringResource(R.string.advanced), host::back,
        // Every control here tunes the icons, so the preview shows the grid.
        preview = { StylePreview(apps, preview.gridPreview()) },
    ) {
        SliderRow(
            stringResource(R.string.border_width), icon.borderDp,
            ConfigLimits.ICON_BORDER_MIN_DP..ConfigLimits.ICON_BORDER_MAX_DP, 0.5f,
            { if (it % 1f == 0f) "${it.toInt()} dp" else "$it dp" },
            { preview = preview.icons(preview.style.icon.copy(borderDp = it)) },
        ) { v -> host.edit { it.icons(it.style.icon.copy(borderDp = v)) } }
        SliderRow(
            stringResource(R.string.border_opacity), icon.borderAlpha,
            ConfigLimits.BORDER_ALPHA_MIN..ConfigLimits.BORDER_ALPHA_MAX, 0.05f, ::percent,
            { preview = preview.icons(preview.style.icon.copy(borderAlpha = it)) },
        ) { v -> host.edit { it.icons(it.style.icon.copy(borderAlpha = v)) } }
        ChoiceRow(
            stringResource(R.string.icon_fill),
            listOf(
                IconFill.TRANSPARENT to stringResource(R.string.fill_transparent),
                IconFill.TINTED to stringResource(R.string.fill_tinted),
                IconFill.SOLID to stringResource(R.string.fill_solid),
            ),
            icon.fill,
        ) { v -> host.edit { it.icons(it.style.icon.copy(fill = v)) } }
        ChoiceRow(
            stringResource(R.string.letter_count),
            listOf(1 to stringResource(R.string.one_letter), 2 to stringResource(R.string.two_letters)),
            icon.letterCount,
        ) { v -> host.edit { it.icons(it.style.icon.copy(letterCount = v)) } }
        SliderRow(
            stringResource(R.string.set_corner_radius), icon.cornerPercent.toFloat(),
            ConfigLimits.ICON_CORNER_MIN_PERCENT.toFloat()..ConfigLimits.ICON_CORNER_MAX_PERCENT.toFloat(), 1f,
            { "${it.roundToInt()}%" },
            { preview = preview.icons(preview.style.icon.copy(cornerPercent = it.roundToInt())) },
        ) { v -> host.edit { it.icons(it.style.icon.copy(cornerPercent = v.roundToInt())) } }
        if (Build.VERSION.SDK_INT >= 31) {
            SwitchRow(stringResource(R.string.dynamic_color), config.style.dynamicColor) { v ->
                host.edit { it.copy(style = it.style.copy(dynamicColor = v)) }
            }
        }
    }
}
