package app.seb3thehacker.gearslip.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.R
import kotlinx.coroutines.delay

/**
 * Right under "Through Gearslip", in setup and in Settings: the two adb commands that end the
 * screen-sharing prompt for good and keep notifications readable, each marked done once it has
 * run. Before, they sat on a later setup page and in Help, and drivers missed them.
 */
@Composable
internal fun UsbAudioGrants(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var noPrompt by remember { mutableStateOf(hasProjectMediaOp(context)) }
    var readable by remember { mutableStateOf(canWriteSecureSettings(context)) }
    // The commands run on a computer, so nothing here hears when they do: look again now and then.
    LaunchedEffect(Unit) {
        while (!(noPrompt && readable)) {
            delay(2_000)
            noPrompt = hasProjectMediaOp(context)
            readable = canWriteSecureSettings(context)
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (noPrompt && readable) {
            Text(stringResource(R.string.usb_audio_grants_done), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            return@Column
        }
        Text(stringResource(R.string.usb_audio_grants_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.usb_audio_grants_body), style = MaterialTheme.typography.bodyMedium)
        Grant(stringResource(R.string.usb_audio_grant_prompt), noPrompt, "adb shell appops set ${BuildConfig.APPLICATION_ID} PROJECT_MEDIA allow")
        Grant(stringResource(R.string.usb_audio_grant_readable), readable, "adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.WRITE_SECURE_SETTINGS")
        Text(stringResource(R.string.usb_audio_grants_shizuku), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ShizukuGrantButton()
    }
}

@Composable
private fun Grant(label: String, done: Boolean, command: String) {
    Text(
        if (done) stringResource(R.string.usb_audio_grant_done, label) else label,
        style = MaterialTheme.typography.labelLarge,
        color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
    )
    if (!done) CopyableCommand(command)
}

private fun canWriteSecureSettings(context: android.content.Context) =
    context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
