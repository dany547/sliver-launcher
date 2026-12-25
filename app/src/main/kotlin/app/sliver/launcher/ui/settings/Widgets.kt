package app.sliver.launcher.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.sliver.launcher.R
import app.sliver.launcher.ui.common.MenuDialog
import kotlin.math.roundToInt

/**
 * One settings page. At most seven rows of controls; a [preview], when given, stays pinned
 * above the scrolling controls, except on short screens or at large font scale, where it
 * scrolls away with them instead of squeezing the controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = {
            Text(
                title,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Light),
            )
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    preview: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        Modifier.fillMaxSize(),
        topBar = { SettingsTopBar(title, onBack) },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val scrollAway = preview != null &&
                (LocalDensity.current.fontScale >= 1.8f || maxHeight < 600.dp)
            Column(Modifier.fillMaxSize()) {
                if (preview != null && !scrollAway) {
                    preview()
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                }
                Column(
                    Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp),
                    content = {
                        if (preview != null && scrollAway) preview()
                        content()
                    },
                )
            }
        }
    }
}

/** A settings page whose rows are laid out lazily, for long lists such as every installed app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsLazyPage(title: String, onBack: () -> Unit, content: LazyListScope.() -> Unit) {
    Scaffold(
        Modifier.fillMaxSize(),
        topBar = { SettingsTopBar(title, onBack) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
            content = content,
        )
    }
}

@Composable
internal fun rememberAppVersion(): String {
    val context = LocalContext.current
    return remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
}

@Composable
internal fun RowText(title: String, summary: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Light))
        if (summary != null) {
            Text(
                summary,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Light),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun Hairline() = HorizontalDivider(
    Modifier.fillMaxWidth().padding(horizontal = 24.dp),
    color = MaterialTheme.colorScheme.outlineVariant,
    thickness = 0.5.dp,
)

private val RowModifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
private fun Modifier.rowPadding() = padding(horizontal = 24.dp, vertical = 8.dp)

@Composable
fun NavRow(title: String, summary: String? = null, onClick: () -> Unit) {
    Column {
        Box(
            RowModifier.clickable(role = Role.Button, onClick = onClick).rowPadding(),
            contentAlignment = Alignment.CenterStart,
        ) {
            RowText(title, summary, Modifier.fillMaxWidth())
        }
        Hairline()
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, summary: String? = null, onChange: (Boolean) -> Unit) {
    val value = summary ?: stringResource(if (checked) R.string.set_on else R.string.set_off)
    Column {
        Row(
            RowModifier.toggleable(checked, role = Role.Switch, onValueChange = onChange).rowPadding(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RowText(title, value, Modifier.weight(1f))
            Switch(checked, onCheckedChange = null)
        }
        Hairline()
    }
}

@Composable
fun RadioRow(title: String, selected: Boolean, summary: String? = null, onClick: () -> Unit) {
    Row(
        RowModifier.selectable(selected, role = Role.RadioButton, onClick = onClick).rowPadding(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RadioButton(selected, onClick = null)
        RowText(title, summary, Modifier.weight(1f))
    }
}

/** A row whose subtitle is the currently selected value; choosing opens a plain radio list. */
@Composable
fun <T> ChoiceRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    summary: String? = null,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    NavRow(title, summary ?: options.firstOrNull { it.first == selected }?.second) { open = true }
    if (open) {
        MenuDialog(title, { open = false }) {
            options.forEach { (value, label) ->
                RadioRow(label, value == selected) {
                    open = false
                    onSelect(value)
                }
            }
        }
    }
}

/** Drags update only a draft ([onPreview]); the value is stored when the finger lifts. */
@Composable
fun SliderRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    format: (Float) -> String,
    onPreview: (Float) -> Unit = {},
    onCommit: (Float) -> Unit,
) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    fun snap(raw: Float) = ((raw / step).roundToInt() * step).coerceIn(range.start, range.endInclusive)
    Column {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
            RowText(title, format(draft))
            Spacer(Modifier.height(2.dp))
            Slider(
                draft,
                onValueChange = {
                    draft = snap(it)
                    onPreview(draft)
                },
                modifier = Modifier.semantics { contentDescription = title },
                valueRange = range,
                onValueChangeFinished = { onCommit(draft) },
            )
        }
        Hairline()
    }
}

@Composable
fun Note(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Light),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
