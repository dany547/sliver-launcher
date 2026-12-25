package app.sliver.core.config

enum class Preset { TEXT, CIRCLES, SQUARES, TERMINAL }

fun applyPreset(config: LauncherConfig, preset: Preset): LauncherConfig {
    val terminal = preset == Preset.TERMINAL
    val font = if (terminal) FontChoice.MONOSPACE else FontChoice.INTER
    val layout = if (preset == Preset.CIRCLES || preset == Preset.SQUARES) DrawerLayout.GRID else DrawerLayout.LIST
    val corner = if (preset == Preset.SQUARES) 0 else 50
    val border = if (preset == Preset.CIRCLES || preset == Preset.SQUARES) 1f else StyleSpec().icon.borderDp
    val defaultStyle = StyleSpec()
    val defaultClock = ClockConfig()

    return config.copy(
        style = config.style.copy(
            icon = config.style.icon.copy(
                sizeDp = defaultStyle.icon.sizeDp,
                cornerPercent = corner,
                borderDp = border,
                letter = config.style.icon.letter.withDefaults(defaultStyle.icon.letter, font),
            ),
            label = config.style.label.withDefaults(defaultStyle.label, font),
            list = config.style.list.withDefaults(defaultStyle.list, font),
        ),
        clock = config.clock.copy(
            text = config.clock.text.withDefaults(defaultClock.text, font),
        ),
        drawer = config.drawer.copy(layout = layout),
    )
}

private fun TextSpec.withDefaults(default: TextSpec, font: FontChoice): TextSpec = copy(
    font = font,
    sizeSp = default.sizeSp,
    weight = default.weight,
    letterSpacingEm = default.letterSpacingEm,
)
