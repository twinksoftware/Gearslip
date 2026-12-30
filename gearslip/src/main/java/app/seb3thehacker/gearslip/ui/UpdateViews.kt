package app.seb3thehacker.gearslip.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import app.seb3thehacker.gearslip.R
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.SessionStatus
import app.seb3thehacker.gearslip.update.UpdateChecker
import app.seb3thehacker.gearslip.update.UpdateChecker.State


/** Shown on Home once a newer version is found; hidden otherwise. */
@Composable
fun UpdateCard() {
    val context = LocalContext.current
    val state by UpdateChecker.state.collectAsStateWithLifecycle()
    SessionStatus.state.collectAsStateWithLifecycle().value // redraw when the car comes or goes
    val release = when (val s = state) {
        is State.Available -> s.release
        is State.Downloading -> s.release
        is State.Ready -> s.release
        is State.Failed -> s.release
        else -> null
    } ?: return

    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text(stringResource(R.string.update_card_title, release.version), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            when (val s = state) {
                is State.Downloading -> {
                    Text(stringResource(R.string.update_downloading, (s.fraction * 100).toInt()), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth())
                }
                is State.Ready -> {
                    ReleaseAge(release)
                    val connected = UpdateChecker.carConnected
                    Text(
                        if (connected) stringResource(R.string.update_unplug_first) else stringResource(R.string.update_downloaded_ask),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { UpdateChecker.install(context) }, enabled = !connected) { Text(stringResource(R.string.update_install)) }
                }
                else -> {
                    ReleaseAge(release)
                    Text(
                        (s as? State.Failed)?.message ?: stringResource(R.string.update_download_now),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { UpdateChecker.download(context, release) }) {
                            Text(stringResource(if (s is State.Failed) R.string.update_try_again else R.string.update_update))
                        }
                        if (release.pageUrl.isNotBlank()) {
                            TextButton(onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.pageUrl)))
                            }) { Text(stringResource(R.string.settings_whats_new)) }
                        }
                    }
                }
            }
        }
    }
    // Room before whatever Home shows next; nothing when the card is hidden.
    Spacer(Modifier.height(16.dp))
}

/** "Released 2 days ago", so someone installing by hand knows how new it is. */
@Composable
private fun ReleaseAge(release: UpdateChecker.Release, modifier: Modifier = Modifier) {
    val days = UpdateChecker.ageDays(release.publishedAt) ?: return
    Text(
        if (days == 0) stringResource(R.string.update_released_today) else pluralStringResource(R.plurals.update_released_days, days, days),
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier,
    )
}

/** What the update check found, in a line. */
@Composable
private fun statusLine(state: State): String = when (state) {
    State.Idle -> stringResource(if (BuildConfig.DEV_BUILD) R.string.update_debug_manual else R.string.update_checks_daily)
    State.Checking -> stringResource(R.string.update_checking)
    State.UpToDate -> stringResource(R.string.update_latest)
    is State.Available -> stringResource(R.string.update_version_out, state.release.version)
    is State.Downloading -> stringResource(R.string.update_downloading, (state.fraction * 100).toInt())
    is State.Ready -> if (UpdateChecker.carConnected) stringResource(R.string.update_unplug_first) else stringResource(R.string.update_version_ready, state.release.version)
    is State.Failed -> state.message
}

/** The one Settings row for updates. Checking, pre-releases and automatic checks all sit behind it. */
@Composable
internal fun UpdateRow() {
    val context = LocalContext.current
    val state by UpdateChecker.state.collectAsStateWithLifecycle()
    SessionStatus.state.collectAsStateWithLifecycle().value
    var open by remember { mutableStateOf(false) }
    SettingsRow(
        stringResource(R.string.settings_updates),
        Modifier.clickable { open = true },
        subtitle = statusLine(state),
        icon = Icons.Filled.CheckCircle,
        trailing = {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
    if (open) UpdateDialog(state = state, onDismiss = { open = false })
}

@Composable
private fun UpdateDialog(state: State, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val actionLabels = listOf(R.string.update_download, R.string.update_install, R.string.update_try_again, R.string.update_check_now).map { stringResource(it) }
    val action: Pair<String, () -> Unit>? = when (state) {
        State.Checking, is State.Downloading -> null
        is State.Available -> actionLabels[0] to { UpdateChecker.download(context, state.release) }
        is State.Ready -> if (UpdateChecker.carConnected) null else actionLabels[1] to { UpdateChecker.install(context) }
        is State.Failed -> actionLabels[2] to {
            state.release?.let { UpdateChecker.download(context, it) } ?: UpdateChecker.check(context)
        }
        else -> actionLabels[3] to { UpdateChecker.check(context) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_updates)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.update_dialog_status, BuildConfig.VERSION_NAME, statusLine(state)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                val release = when (state) {
                    is State.Available -> state.release
                    is State.Ready -> state.release
                    is State.Failed -> state.release
                    else -> null
                }
                release?.let { ReleaseAge(it) }
                Spacer(Modifier.height(12.dp))
                UpdateModeChoices()
                // Before the first check the status line above already says this.
                if (BuildConfig.DEV_BUILD && state != State.Idle) {
                    Text(
                        stringResource(R.string.update_debug_manual),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                TextButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SECURITY_URL)))
                }) { Text(stringResource(R.string.update_security)) }
            }
        },
        confirmButton = {
            action?.let { (label, run) -> TextButton(onClick = run) { Text(label) } }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.guide_done)) } },
    )
}

/**
 * Off, tell me first, or install on its own, then the switch for pre-releases; silent installs ride on the automatic check. In the
 * Updates dialog and on setup's Sharing data page, which passes [offSub] since it has no Check now
 * button, and [onChange] to tick the step off.
 */
@Composable
internal fun UpdateModeChoices(offSub: Int = R.string.update_mode_off_sub, cards: Boolean = false, onChange: () -> Unit = {}) {
    val context = LocalContext.current
    var auto by remember { mutableStateOf(UpdateChecker.autoCheckEnabled(context)) }
    var silent by remember { mutableStateOf(UpdateChecker.silentEnabled(context)) }
    val askInstall = rememberInstallPermissionGate { allowed ->
        auto = true
        silent = allowed
        UpdateChecker.setAutoCheckEnabled(context, true)
        UpdateChecker.setSilentEnabled(context, allowed)
        onChange()
    }
    val mode = when { !auto -> 0; !silent -> 1; else -> 2 }
    val pick = { value: Int ->
        if (value == 2) askInstall() else {
            auto = value != 0
            silent = false
            UpdateChecker.setAutoCheckEnabled(context, auto)
            UpdateChecker.setSilentEnabled(context, false)
            onChange()
        }
    }
    val options = listOf(
        Triple(0, R.string.update_mode_off, offSub),
        Triple(1, R.string.update_mode_ask, R.string.update_mode_ask_sub),
        Triple(2, R.string.update_mode_auto, R.string.update_mode_auto_when),
    )
    // Setup draws them as the same cards as its sound choice; the Updates dialog keeps plain rows.
    if (cards) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            options.forEach { (value, title, sub) ->
                AudioCard(stringResource(title), null, stringResource(sub), mode == value) { pick(value) }
                if (value == 2 && mode == 2) HoldChoice(Modifier.padding(horizontal = 4.dp))
            }
            PrereleaseSwitch()
        }
        return
    }
    Column {
        options.forEach { (value, title, sub) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(mode == value, role = Role.RadioButton) { pick(value) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = mode == value, onClick = null)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(stringResource(title), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        stringResource(sub),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Indented to line up with the option's text, past its radio button.
            if (value == 2 && mode == 2) HoldChoice(Modifier.padding(start = 36.dp))
        }
        PrereleaseSwitch()
    }
}

private const val SECURITY_URL = "https://github.com/twinksoftware/gearslip/blob/main/SECURITY.md"

/** How long an automatic install waits after a release goes up, and why it would. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HoldChoice(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var days by remember { mutableStateOf(UpdateChecker.holdDays(context)) }
    Column(modifier.padding(vertical = 4.dp)) {
        Text(stringResource(R.string.update_hold_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UpdateChecker.HOLD_CHOICES.forEach { choice ->
                FilterChip(
                    selected = days == choice,
                    onClick = {
                        days = choice
                        UpdateChecker.setHoldDays(context, choice)
                    },
                    label = {
                        Text(if (choice == 0) stringResource(R.string.update_hold_none) else pluralStringResource(R.plurals.update_hold_days, choice, choice))
                    },
                )
            }
        }
        Text(
            stringResource(R.string.update_hold_why),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PrereleaseSwitch() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(UpdateChecker.includePrereleases(context)) }
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(on, role = Role.Switch) {
                on = it
                UpdateChecker.setIncludePrereleases(context, it)
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.update_prereleases), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                stringResource(R.string.update_prereleases_sub),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = on, onCheckedChange = null)
    }
}

/**
 * Returns a function that turns on installing updates by itself. Android keeps that behind a
 * per-app switch ("install unknown apps"), so when it's off this opens that page, and on coming
 * back [onResult] gets whether the switch is now on. When it's already on, [onResult] runs at once.
 */
@Composable
internal fun rememberInstallPermissionGate(onResult: (Boolean) -> Unit): () -> Unit {
    val context = androidx.compose.ui.platform.LocalContext.current
    var waiting by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(waiting) {
        if (waiting) {
            waiting = false
            onResult(context.packageManager.canRequestPackageInstalls())
        }
        onPauseOrDispose { }
    }
    return {
        if (context.packageManager.canRequestPackageInstalls()) onResult(true)
        else {
            waiting = true
            context.startActivity(
                Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
