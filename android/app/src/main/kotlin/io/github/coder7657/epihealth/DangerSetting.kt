package io.github.coder7657.epihealth

import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource

@Composable
internal fun DangerSetting(
    alerts: DangerAlerts,
    shown: Shown,
    look: Look,
) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { asking = false }
    Switch(R.string.danger_alerts, R.string.danger_note, alerts.enabled, shown, look) { on ->
        if (on) {
            failed = !alerts.start()
            if (!failed && Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED
            ) {
                asking = true
                permission.launch(POST_NOTIFICATIONS)
            }
        } else {
            alerts.stop()
        }
    }
    if (failed) Text(stringResource(R.string.danger_failed), style = look.lead)
    // Read again with every new state, because the place may have just been saved.
    if (alerts.enabled && shown.state.run { alerts.savedPlace() == null }) {
        Text(stringResource(R.string.danger_no_place), style = look.source)
    }
    if (alerts.enabled && !asking && !alerts.allowed()) {
        Text(stringResource(R.string.danger_blocked), style = look.lead)
        BigButton(R.string.open_app_settings, look, shown.paint, shown.actions.openAppSettings)
    }
}
