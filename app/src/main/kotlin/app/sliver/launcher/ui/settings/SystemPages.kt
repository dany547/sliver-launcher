package app.sliver.launcher.ui.settings

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import app.sliver.launcher.R
import app.sliver.launcher.system.isDefaultHome
import app.sliver.launcher.system.isLockServiceEnabled
import app.sliver.launcher.system.isNotificationAccessEnabled
import app.sliver.launcher.system.rememberOnResume

@Composable
fun AccessPage(host: SettingsHost) {
    val isDefault = rememberOnResume(::isDefaultHome)
    val lock = rememberOnResume(::isLockServiceEnabled)
    val notifications = rememberOnResume(::isNotificationAccessEnabled)
    SettingsPage(stringResource(R.string.set_access), host::back) {
        NavRow(
            stringResource(R.string.default_launcher_title),
            stringResource(if (isDefault) R.string.set_on else R.string.set_off),
        ) { host.chooseHomeApp() }
        NavRow(
            stringResource(R.string.set_double_tap_lock),
            stringResource(if (lock) R.string.set_on else R.string.set_off),
        ) { host.openAccessibilitySettings() }
        NavRow(
            stringResource(R.string.set_notification_access),
            stringResource(if (notifications) R.string.set_on else R.string.set_off),
        ) { host.openNotificationAccess() }
        if (Build.VERSION.SDK_INT >= 33 && (!lock || !notifications)) {
            NavRow(
                stringResource(R.string.set_allow_restricted),
                stringResource(R.string.set_restricted_for),
            ) { host.openOwnAppInfo() }
        }
        NavRow(
            stringResource(R.string.set_run_guide),
            stringResource(R.string.set_guide_done),
        ) { host.startOnboarding() }
    }
}

@Composable
fun AboutPage(host: SettingsHost) {
    val resources = LocalResources.current
    val version = rememberAppVersion()
    val font = remember(resources) { resources.openRawResource(R.raw.inter_ofl).bufferedReader().use { it.readText() } }
    SettingsPage(stringResource(R.string.about), host::back) {
        Note(stringResource(R.string.about_version, version))
        Note(stringResource(R.string.about_license))
        Note(stringResource(R.string.about_libraries))
        Note(font)
    }
}
