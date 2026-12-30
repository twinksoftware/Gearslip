package app.seb3thehacker.gearslip.ui

import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.SessionStatus
import app.seb3thehacker.gearslip.car.CarSettings
import app.seb3thehacker.gearslip.stats.UsageStats
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * One step: a sentence that says what to do, and optionally how.
 *
 * [command] is for a step that cannot be done on the phone; it is shown as something to copy
 * rather than to read, because a mistyped package name fails silently. [onClick] is for a step
 * that can, in one tap, in which case it is shown as a button instead.
 */
private class Step(
    @param:StringRes val action: Int,
    @param:StringRes val detail: Int? = null,
    val command: String? = null,
    @param:StringRes val buttonLabel: Int? = null,
    val onClick: (() -> Unit)? = null,
)

private val FIRST_DRIVE = listOf(
    Step(R.string.help_aa_off, R.string.help_aa_off_detail),
    Step(R.string.help_cert, R.string.help_cert_detail),
    Step(
        R.string.help_mic,
        R.string.help_mic_detail,
    ),
)

private fun inTheCar(grapheneOs: Boolean, onRequestCallScreening: () -> Unit) = listOfNotNull(
    Step(
        R.string.help_plug_in,
        R.string.help_plug_in_detail,
    ),
    // GrapheneOS can turn off data on the USB port, and then the car never sees the phone (#71).
    if (grapheneOs) Step(R.string.help_usb_data, R.string.help_usb_data_detail) else null,
    Step(
        R.string.help_pair,
        R.string.help_pair_detail,
    ),
    // A Renault Clio V wouldn't take Bluetooth audio when the cable went in first (#74).
    Step(R.string.help_bluetooth_first, R.string.help_bluetooth_first_detail),
    Step(
        R.string.help_answer,
        R.string.help_answer_detail,
        buttonLabel = R.string.guide_set_up,
        onClick = onRequestCallScreening,
    ),
)

private val CARPLAY_FIRST_DRIVE = listOf(
    Step(R.string.help_mic, R.string.help_carplay_mic_detail),
)

private fun inTheCarPlayCar(onRequestCallScreening: () -> Unit) = listOf(
    Step(R.string.help_carplay_pair, R.string.help_carplay_pair_detail),
    Step(R.string.help_carplay_connect, R.string.help_carplay_connect_detail),
    Step(
        R.string.help_answer,
        R.string.help_answer_detail,
        buttonLabel = R.string.guide_set_up,
        onClick = onRequestCallScreening,
    ),
)

private val USB_AUDIO = listOf(
    Step(
        R.string.help_prompt,
        R.string.help_prompt_detail,
        command = "adb shell appops set ${BuildConfig.APPLICATION_ID} PROJECT_MEDIA allow",
    ),
    Step(
        R.string.help_readable,
        R.string.help_readable_detail,
        command = "adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.WRITE_SECURE_SETTINGS",
    ),
)

/** Which cars work, and the setup the one-time guide walks through, to reread at any time. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(onBack: () -> Unit, onRequestCallScreening: () -> Unit) {
    val context = LocalContext.current
    val car = remember(onRequestCallScreening) { inTheCar(UsageStats.isGrapheneOs(context), onRequestCallScreening) }
    val carPlayCar = remember(onRequestCallScreening) { inTheCarPlayCar(onRequestCallScreening) }
    val usb by CarSettings.pipeAudio.collectAsState()
    val system by CarSettings.carSystem.collectAsState()
    val carPlay = system == app.seb3thehacker.gearslip.car.CarSystem.CARPLAY

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.help_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Spacer(Modifier.height(0.dp))
            NotWorking(carPlay)
            SettingsSection(stringResource(R.string.help_which_cars)) {
                Text(
                    stringResource(if (carPlay) R.string.help_carplay_which_cars_body else R.string.help_which_cars_body),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (carPlay) 16.dp else 0.dp),
                )
                // The list is of cars tried over Android Auto.
                if (!carPlay) {
                    FilledTonalButton(
                        onClick = { GearslipLinks.open(context, GearslipLinks.CARS) },
                        modifier = Modifier.padding(16.dp),
                    ) { Text(stringResource(R.string.help_full_list)) }
                }
            }
            Steps(stringResource(R.string.help_first_drive), if (carPlay) CARPLAY_FIRST_DRIVE else FIRST_DRIVE)
            Steps(stringResource(R.string.help_in_car), if (carPlay) carPlayCar else car)
            if (usb && !carPlay) Steps(stringResource(R.string.help_usb_audio), USB_AUDIO)
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** What to try first, for a driver who came here from Home's "Not working?". */
@Composable
private fun NotWorking(carPlay: Boolean) {
    val context = LocalContext.current
    val grapheneOs = remember { UsageStats.isGrapheneOs(context) }
    val idle = SessionStatus.state.collectAsState().value.phase == SessionStatus.Phase.IDLE
    val noCar = chargingWithNoCar(idle)
    SettingsSection(stringResource(R.string.status_not_working)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.status_tips_carplay), style = MaterialTheme.typography.bodyLarge)
            if (!carPlay) {
                Text(
                    stringResource(
                        when {
                            !noCar -> R.string.status_tips
                            grapheneOs -> R.string.status_no_car_graphene
                            else -> R.string.status_no_car
                        },
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                )
                // GrapheneOS keeps its USB-C port setting under Security & privacy.
                if (noCar && grapheneOs) {
                    FilledTonalButton(
                        onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } },
                    ) { Text(stringResource(R.string.status_open_settings)) }
                }
            }
        }
    }
}

/** A titled card of numbered steps. */
@Composable
private fun Steps(title: String, steps: List<Step>) {
    SettingsSection(title) {
        steps.forEachIndexed { index, step ->
            if (index > 0) SettingsDivider()
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    "${index + 1}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(16.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(step.action), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    step.detail?.let {
                        Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    step.command?.let { CopyableCommand(it) }
                    // One button does both steps, so it sits under the first only.
                    if (step === USB_AUDIO.first()) ShizukuGrantButton(Modifier.padding(top = 4.dp))
                    if (step.onClick != null) {
                        FilledTonalButton(onClick = step.onClick, modifier = Modifier.padding(top = 4.dp)) {
                            Text(stringResource(step.buttonLabel ?: R.string.guide_open))
                        }
                    }
                }
            }
        }
    }
}
