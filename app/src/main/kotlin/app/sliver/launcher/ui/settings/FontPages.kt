package app.sliver.launcher.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.sliver.core.config.ConfigLimits
import app.sliver.core.config.DrawerLayout
import app.sliver.core.config.FontChoice
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.TextSpec
import app.sliver.core.model.AppEntry
import app.sliver.launcher.R
import app.sliver.launcher.ui.Page
import app.sliver.launcher.ui.Route
import kotlin.math.roundToInt

internal fun LauncherConfig.gridPreview() = copy(drawer = drawer.copy(layout = DrawerLayout.GRID))

@Composable
internal fun fontLabel(font: FontChoice): String = stringResource(
    when (font) {
        FontChoice.INTER -> R.string.font_inter
        FontChoice.SYSTEM -> R.string.font_system
        FontChoice.MONOSPACE -> R.string.font_mono
        FontChoice.SERIF -> R.string.font_serif
    },
)

@Composable
internal fun fontsSubtitle(config: LauncherConfig): String {
    val fonts = listOf(config.clock.text.font, config.style.icon.letter.font, config.style.label.font, config.style.list.font)
    return if (fonts.all { it == fonts.first() }) fontLabel(fonts.first()) else stringResource(R.string.set_mixed)
}

@Composable
private fun specSubtitle(spec: TextSpec) = "${fontLabel(spec.font)} · ${spec.sizeSp.roundToInt()} sp"

@Composable
internal fun FontsPage(config: LauncherConfig, apps: List<AppEntry>?, host: SettingsHost) {
    SettingsPage(
        stringResource(R.string.set_fonts), host::back,
        preview = { StylePreview(apps, config) },
    ) {
        NavRow(stringResource(R.string.zone_clock), specSubtitle(config.clock.text)) {
            host.open(Route(Page.CLOCK_TEXT))
        }
        NavRow(stringResource(R.string.letter_text), specSubtitle(config.style.icon.letter)) {
            host.open(Route(Page.LETTER_TEXT))
        }
        NavRow(stringResource(R.string.label_text), specSubtitle(config.style.label)) {
            host.open(Route(Page.LABEL_TEXT))
        }
        NavRow(stringResource(R.string.list_text), specSubtitle(config.style.list)) {
            host.open(Route(Page.LIST_TEXT))
        }
    }
}

@Composable
internal fun TextSpecPage(
    title: String,
    config: LauncherConfig,
    apps: List<AppEntry>?,
    host: SettingsHost,
    spec: TextSpec,
    sizes: ClosedFloatingPointRange<Float>,
    previewConfig: (LauncherConfig) -> LauncherConfig,
    showClock: Boolean,
    set: (LauncherConfig, (TextSpec) -> TextSpec) -> LauncherConfig,
) {
    var preview by remember(config) { mutableStateOf(config) }
    SettingsPage(title, host::back, preview = { StylePreview(apps, previewConfig(preview), showClock) }) {
        TextSpecControls(spec, sizes, onPreview = { transform -> preview = set(preview, transform) }) { transform ->
            host.edit { set(it, transform) }
        }
    }
}

// One transform per field, applied to the latest spec, so quick successive edits never overwrite each other.
@Composable
private fun TextSpecControls(
    spec: TextSpec,
    sizes: ClosedFloatingPointRange<Float>,
    onPreview: ((TextSpec) -> TextSpec) -> Unit,
    onCommit: ((TextSpec) -> TextSpec) -> Unit,
) {
    ChoiceRow(
        stringResource(R.string.font),
        listOf(
            FontChoice.INTER to stringResource(R.string.font_inter),
            FontChoice.SYSTEM to stringResource(R.string.font_system),
            FontChoice.MONOSPACE to stringResource(R.string.font_mono),
            FontChoice.SERIF to stringResource(R.string.font_serif),
        ),
        spec.font,
    ) { font -> onCommit { it.copy(font = font) } }
    SliderRow(
        stringResource(R.string.text_size), spec.sizeSp, sizes, 1f, { "${it.roundToInt()} sp" },
        { size -> onPreview { it.copy(sizeSp = size) } },
    ) { size -> onCommit { it.copy(sizeSp = size) } }
    SliderRow(
        stringResource(R.string.text_weight), spec.weight.toFloat(),
        ConfigLimits.WEIGHT_MIN.toFloat()..ConfigLimits.WEIGHT_MAX.toFloat(), 50f, { "${it.roundToInt()}" },
        { weight -> onPreview { it.copy(weight = weight.roundToInt()) } },
    ) { weight -> onCommit { it.copy(weight = weight.roundToInt()) } }
    SliderRow(
        stringResource(R.string.letter_spacing), spec.letterSpacingEm,
        ConfigLimits.LETTER_SPACING_MIN_EM..ConfigLimits.LETTER_SPACING_MAX_EM, 0.01f,
        { "${(it * 100).roundToInt()}%" },
        { spacing -> onPreview { it.copy(letterSpacingEm = spacing) } },
    ) { spacing -> onCommit { it.copy(letterSpacingEm = spacing) } }
}
