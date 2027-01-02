package app.seb3thehacker.gearslip.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.seb3thehacker.gearslip.R

/** What a row asks Android for: runtime permissions, or a page of Android's own settings. */
private sealed interface Ask {
    class Runtime(val permissions: List<String>) : Ask
    object InstallApps : Ask
    object NotificationAccess : Ask
}

private class Perm(val key: String, val title: Int, val why: Int, val ask: Ask)

private fun perms(): List<Perm> {
    val sdk = Build.VERSION.SDK_INT
    fun rt(vararg p: String?) = Ask.Runtime(p.filterNotNull())
    return listOfNotNull(
        Perm("loc", R.string.perm_location, R.string.perm_location_why, rt(Manifest.permission.ACCESS_FINE_LOCATION)),
        if (sdk >= Build.VERSION_CODES.Q) Perm("bgloc", R.string.perm_location_always, R.string.perm_location_always_why, rt(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) else null,
        Perm(
            "near", R.string.perm_nearby, R.string.perm_nearby_why,
            rt(
                if (sdk >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_CONNECT else null,
                if (sdk >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.NEARBY_WIFI_DEVICES else null,
                if (sdk < Build.VERSION_CODES.S) Manifest.permission.ACCESS_FINE_LOCATION else null,
            ),
        ),
        if (sdk >= Build.VERSION_CODES.TIRAMISU) Perm("notif", R.string.perm_notifications, R.string.perm_notifications_why, rt(Manifest.permission.POST_NOTIFICATIONS)) else null,
        Perm("mic", R.string.perm_microphone, R.string.perm_microphone_why, rt(Manifest.permission.RECORD_AUDIO)),
        Perm("cal", R.string.perm_calendar, R.string.perm_calendar_why, rt(Manifest.permission.READ_CALENDAR)),
        Perm("phone", R.string.perm_phone, R.string.perm_phone_why, rt(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.CALL_PHONE)),
        Perm("log", R.string.perm_calllog, R.string.perm_calllog_why, rt(Manifest.permission.READ_CALL_LOG)),
        Perm("contacts", R.string.perm_contacts, R.string.perm_contacts_why, rt(Manifest.permission.READ_CONTACTS)),
        Perm("install", R.string.perm_install, R.string.perm_install_why, Ask.InstallApps),
        Perm("listener", R.string.perm_listener, R.string.perm_listener_why, Ask.NotificationAccess),
    )
}

private fun allowed(context: Context, ask: Ask): Boolean = when (ask) {
    is Ask.Runtime -> ask.permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    Ask.InstallApps -> context.packageManager.canRequestPackageInstalls()
    Ask.NotificationAccess -> context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
}

internal fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * One request for [permissions], made just before asking. After two refusals Android says no
 * without showing its dialog, and only the app's settings can still allow them.
 */
internal class PermissionAsk(private val activity: Activity, private val permissions: List<String>) {
    private val askedAt = SystemClock.elapsedRealtime()
    private val refusedOnce = refusedOnce()

    private fun refusedOnce() = permissions.any(activity::shouldShowRequestPermissionRationale)

    /**
     * Whether Android gave these [answers] itself, so the person saw no dialog. Answers to another
     * request don't count: a tap on a second row can come before the first row's dialog.
     */
    fun refusedUnseen(answers: Map<String, Boolean>): Boolean = answers.keys == permissions.toSet() &&
        refusedUnseen(answers.values, refusedOnce || refusedOnce(), SystemClock.elapsedRealtime() - askedAt)
}

/** Android refuses by itself faster than this: in 1 to 2 seconds on a slow emulator. */
private const val UNSEEN_MS = 2_000L

/**
 * [refusedOnce]: Android reports a single refusal before or after the request, so it still had a
 * dialog to show. Closing the dialog without an answer looks just like Android's own refusal,
 * except that a person takes longer.
 */
internal fun refusedUnseen(answers: Collection<Boolean>, refusedOnce: Boolean, tookMs: Long): Boolean =
    answers.isNotEmpty() && answers.none { it } && !refusedOnce && tookMs < UNSEEN_MS

/** Every permission a person can choose to give, with what it's for and whether it's on. */
@Composable
internal fun PermissionsSection(titled: Boolean = true) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    // Android's own pages hand back to Gearslip, so read the answers again whenever it returns.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    var asked by remember { mutableStateOf(emptySet<String>()) }
    var asking by remember { mutableStateOf<PermissionAsk?>(null) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        if (asking?.refusedUnseen(answers) == true) openAppSettings(context)
        tick++
    }
    val list = remember { perms() }
    SettingsSection(if (titled) stringResource(R.string.perm_section) else null, footer = stringResource(R.string.perm_footer)) {
        list.forEachIndexed { i, p ->
            if (i > 0) SettingsDivider()
            val on = tick >= 0 && allowed(context, p.ask)
            val grant = {
                when (val ask = p.ask) {
                    is Ask.Runtime ->
                        // Android stops asking after a refusal, so the second try opens its settings.
                        if (p.key in asked || p.key == "bgloc") openAppSettings(context)
                        else {
                            asked = asked + p.key
                            val missing = ask.permissions.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                            asking = (context as? Activity)?.let { PermissionAsk(it, missing) }
                            request.launch(missing.toTypedArray())
                        }
                    Ask.InstallApps -> runCatching {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                    }
                    Ask.NotificationAccess -> runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                }
                Unit
            }
            SettingsRow(
                stringResource(p.title),
                Modifier.clickable(onClick = if (on) ({ openAppSettings(context) }) else grant),
                subtitle = stringResource(p.why),
                // Every row keeps its icon, so the titles line up: a tick when allowed, an empty
                // ring when not. "Allowed" is quiet text, and "Allow" a button, so the two read apart.
                icon = if (on) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                trailing = {
                    if (on) Text(stringResource(R.string.perm_allowed), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else FilledTonalButton(onClick = grant) { Text(stringResource(R.string.perm_allow)) }
                },
            )
        }
        // Shizuku isn't an Android permission, but the Shizuku sound choice can't work without it.
        val shizuku by app.seb3thehacker.gearslip.car.CarSettings.shizukuAudio.collectAsState()
        val shizukuState by app.seb3thehacker.gearslip.shizuku.ShizukuSetup.state.collectAsState()
        if (shizuku || shizukuState != app.seb3thehacker.gearslip.shizuku.ShizukuSetup.State.MISSING) {
            SettingsDivider()
            SettingsRow("Shizuku", subtitle = stringResource(R.string.perm_shizuku_why), icon = null)
            ShizukuGrantButton(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), required = shizuku)
        }
    }
}
