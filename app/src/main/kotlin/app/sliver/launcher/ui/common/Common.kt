package app.sliver.launcher.ui.common

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.sliver.core.config.LauncherConfig
import app.sliver.core.model.AppKey

internal class BoundsRef {
    var rect = Rect.Zero
}

fun LauncherConfig.hasDot(key: AppKey, dots: Set<Pair<String, Long>>): Boolean =
    notificationDots && (key.packageName to key.userSerial) in dots

fun LauncherConfig.glyphMap(): Map<AppKey, String> =
    overrides.mapNotNull { entry -> entry.glyph?.let { entry.key to it } }.toMap()

/** A plain list of text choices in a dialog. */
@Composable
fun MenuDialog(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            Modifier.widthIn(max = 360.dp).fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(vertical = 16.dp).verticalScroll(rememberScrollState())) {
                Text(title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
                content()
            }
        }
    }
}

@Composable
fun MenuRow(text: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun TextDialog(
    title: String,
    initial: String,
    hint: String,
    onDismiss: () -> Unit,
    learn: Boolean = true,
    onSave: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            val field: @Composable () -> Unit = {
                OutlinedTextField(
                    value, { value = it }, singleLine = true, supportingText = { Text(hint) },
                    keyboardOptions = if (learn) KeyboardOptions.Default else KeyboardOptions(autoCorrectEnabled = false),
                )
            }
            if (learn) field() else NoLearnTextInput(field)
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.trim()) }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

/** Keeps the keyboard from suggesting or learning text typed inside [content], e.g. the secret word. */
@Composable
internal fun NoLearnTextInput(content: @Composable () -> Unit) {
    val interceptor = remember { noLearnInterceptor() }
    InterceptPlatformTextInput(interceptor, content)
}

internal fun noLearnInterceptor(): PlatformTextInputInterceptor = object : PlatformTextInputInterceptor {
    override suspend fun interceptStartInputMethod(
        request: PlatformTextInputMethodRequest,
        nextHandler: PlatformTextInputSession,
    ): Nothing {
        val private = object : PlatformTextInputMethodRequest {
            override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                // Compose overwrites these while creating the connection, so set them afterwards.
                val connection = request.createInputConnection(outAttributes)
                outAttributes.inputType = outAttributes.inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                return connection
            }
        }
        nextHandler.startInputMethod(private)
    }
}
