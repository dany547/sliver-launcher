package app.sliver.launcher.ui.settings

import android.os.Build
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sliver.core.config.LauncherConfig
import app.sliver.core.config.UpdateMode
import app.sliver.launcher.R
import app.sliver.launcher.SliverApp
import app.sliver.launcher.data.UpdateError
import app.sliver.launcher.data.UpdatePhase
import app.sliver.launcher.system.rememberOnResume
import java.text.DateFormat as JavaDateFormat
import java.util.Calendar
import java.util.Date

@Composable
fun UpdatesPage(config: LauncherConfig, host: SettingsHost) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val updater = remember(context) { (context.applicationContext as SliverApp).updater }
    val state by updater.state.collectAsStateWithLifecycle()
    val canInstall = rememberOnResume { updater.canInstall() }
    val mode = config.updates.mode
    val available = state.available
    val version = rememberAppVersion()

    fun select(next: UpdateMode) {
        host.edit { it.copy(updates = it.updates.copy(mode = next)) }
        if (next == UpdateMode.AUTO && !updater.canInstall()) host.openUnknownAppSources()
    }

    val modeNote = stringResource(
        when (mode) {
            UpdateMode.OFF -> R.string.upd_mode_off_note
            UpdateMode.NOTIFY -> R.string.upd_mode_notify_note
            UpdateMode.AUTO -> if (Build.VERSION.SDK_INT < 31) R.string.upd_mode_auto_old_note
            else R.string.upd_mode_auto_note
        },
    )
    val checkedText = state.checkedAt?.let { at ->
        val format = if (isToday(at)) DateFormat.getTimeFormat(context) else JavaDateFormat.getDateTimeInstance(
            JavaDateFormat.MEDIUM, JavaDateFormat.SHORT, locale,
        )
        format.format(Date(at))
    }
    val error = state.error
    val installError = error?.takeIf {
        it == UpdateError.NOT_ALLOWED || it == UpdateError.VERIFY_FAILED || it == UpdateError.INSTALL_FAILED
    }
    val checkValue = when {
        state.phase == UpdatePhase.CHECKING -> stringResource(R.string.upd_checking)
        error != null && installError == null -> errorLabel(error)
        available != null -> stringResource(R.string.upd_available, available.versionName)
        checkedText != null -> stringResource(R.string.upd_up_to_date_checked, checkedText)
        else -> stringResource(R.string.upd_not_checked)
    }
    val size = available?.sizeBytes?.let { Formatter.formatShortFileSize(context, it) }
    val installSummary = when {
        state.phase == UpdatePhase.INSTALLING -> stringResource(R.string.upd_installing)
        state.phase == UpdatePhase.DOWNLOADING -> stringResource(
            R.string.upd_downloading,
            ((state.progress ?: 0f) * 100).toInt().coerceIn(0, 100),
            size.orEmpty(),
        )
        installError != null -> errorLabel(installError)
        size != null -> size
        else -> null
    }

    SettingsPage(stringResource(R.string.upd_title), host::back) {
        RadioRow(stringResource(R.string.upd_mode_off), mode == UpdateMode.OFF) { select(UpdateMode.OFF) }
        RadioRow(stringResource(R.string.upd_mode_notify), mode == UpdateMode.NOTIFY) { select(UpdateMode.NOTIFY) }
        RadioRow(stringResource(R.string.upd_mode_auto), mode == UpdateMode.AUTO) { select(UpdateMode.AUTO) }
        Note(modeNote)
        if (!canInstall && (mode == UpdateMode.AUTO || available != null)) {
            NavRow(
                stringResource(R.string.upd_allow_install),
                stringResource(R.string.upd_allow_install_summary),
            ) { host.openUnknownAppSources() }
        }
        Column {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                RowText(stringResource(R.string.upd_installed), version, Modifier.fillMaxWidth())
            }
            Hairline()
        }
        NavRow(stringResource(R.string.upd_check_now), checkValue) {
            if (state.phase != UpdatePhase.CHECKING) updater.check()
        }
        if (available != null) {
            NavRow(
                stringResource(R.string.upd_install, available.versionName),
                installSummary,
            ) {
                // IDLE also covers Android's confirmation being open: tapping again restarts it.
                if (state.phase != UpdatePhase.DOWNLOADING && state.phase != UpdatePhase.INSTALLING) {
                    if (updater.canInstall()) updater.install() else host.openUnknownAppSources()
                }
            }
            if (available.notes.isNotBlank()) Note(available.notes)
            NavRow(stringResource(R.string.upd_github)) { host.openLink(available.pageUrl) }
        }
    }
}

private fun isToday(at: Long): Boolean {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = at }
    return now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
}

@Composable
private fun errorLabel(error: UpdateError): String = stringResource(
    when (error) {
        UpdateError.NO_NETWORK -> R.string.upd_err_no_network
        UpdateError.LIMIT_REACHED -> R.string.upd_err_limit
        UpdateError.BAD_RELEASE -> R.string.upd_err_bad_release
        UpdateError.VERIFY_FAILED -> R.string.upd_err_verify
        UpdateError.NOT_ALLOWED -> R.string.upd_err_not_allowed
        UpdateError.INSTALL_FAILED -> R.string.upd_err_install
        UpdateError.FAILED -> R.string.upd_err_failed
    },
)
