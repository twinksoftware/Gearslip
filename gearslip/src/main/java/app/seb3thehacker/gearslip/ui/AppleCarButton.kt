package app.seb3thehacker.gearslip.ui

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.applecar.AppleCarLink
import app.seb3thehacker.gearslip.applecar.AppleCarPermissions
import app.seb3thehacker.gearslip.car.CarBluetooth
import app.seb3thehacker.gearslip.car.PhoneAddress
import app.seb3thehacker.gearslip.shizuku.ShizukuSetup
import app.seb3thehacker.gearslip.wireless.WirelessAuto
import app.seb3thehacker.gearslip.wireless.WirelessLink

/**
 * Connects to a car that only has CarPlay (beta): pick the paired car, once
 * Gearslip has the phone's Bluetooth address, which the car checks.
 */
@Composable
internal fun AppleCarButton(main: Boolean = false, request: Int = 0, showButton: Boolean = true) {
    val context = LocalContext.current
    var picking by remember { mutableStateOf(false) }
    var askAddress by remember { mutableStateOf(false) }

    fun granted() = AppleCarPermissions.allowed(context)

    fun next() {
        if (CarBluetooth.typedAddress(context) == null) askAddress = true else picking = true
    }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (granted()) next()
        }

    val onClick = {
        val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        when {
            !wifi.isWifiEnabled -> { runCatching { context.startActivity(Intent(Settings.Panel.ACTION_WIFI)) }; Unit }
            granted() -> next()
            else -> ask.launch(AppleCarPermissions.ask)
        }
    }
    androidx.compose.runtime.LaunchedEffect(request) { if (request > 0) onClick() }
    // With CarPlay chosen it is the wireless button itself, in that button's place and look.
    // Either way it carries a large Alpha badge: this is experimental and should look it.
    if (!showButton) Unit else if (main) {
        androidx.compose.material3.Button(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
            Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.apple_connect), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(10.dp))
            AlphaBadge()
        }
    } else {
        FilledTonalButton(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp)) {
            Icon(Icons.Rounded.DirectionsCar, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.apple_connect), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(10.dp))
            AlphaBadge()
        }
    }

    val help = rememberAddressHelp { picking = true }
    if (askAddress) {
        // Shizuku may fetch it while this is open.
        val known by CarBluetooth.addressKnown.collectAsState()
        LaunchedEffect(known) {
            if (known) {
                askAddress = false
                picking = true
            }
        }
        AlertDialog(
            onDismissRequest = { askAddress = false },
            title = { Text(stringResource(R.string.apple_address_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.apple_address_copy))
                    AddressFromShizuku()
                }
            },
            confirmButton = {
                TextButton(onClick = { askAddress = false; help.openAboutPhone() }) { Text(stringResource(R.string.bt_address_open)) }
            },
            dismissButton = {
                TextButton(onClick = { askAddress = false; help.type() }) { Text(stringResource(R.string.bt_address_type)) }
            },
        )
    }

    if (picking) CarPickDialog { picking = false }
}

/** Shizuku's way to the address, where it's installed: one tap to allow it, or a word that it's stopped. */
@Composable
internal fun AddressFromShizuku() {
    val context = LocalContext.current
    val shizuku by ShizukuSetup.state.collectAsState()
    when (shizuku) {
        ShizukuSetup.State.NEEDS_PERMISSION ->
            TextButton(onClick = { PhoneAddress.readWithShizuku(context) }) { Text(stringResource(R.string.apple_address_shizuku)) }
        ShizukuSetup.State.STOPPED ->
            Text(
                stringResource(R.string.apple_address_shizuku_stopped),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        else -> Unit
    }
}

/** The phone's paired Bluetooth devices; a tap connects to that one over CarPlay. */
@Composable
internal fun CarPickDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    remember { WirelessLink.pairedDevices(context) }.let { list ->
        AlertDialog(
            onDismissRequest = { onDismiss() },
            title = { Text(stringResource(R.string.wireless_which_car)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (list.isEmpty()) Text(stringResource(R.string.wireless_none_paired))
                    list.forEach { device ->
                        val name = WirelessLink.name(device)
                        Text(
                            name,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onDismiss()
                                        AppleCarLink.start(context, device, name)
                                        // Asks each time until the driver allows it; silent once they have.
                                        WirelessAuto.askAgain(context, device)
                                    }.padding(vertical = 14.dp),
                        )
                    }
                    if (list.isNotEmpty()) {
                        Text(
                            stringResource(R.string.wireless_not_listed),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    onDismiss()
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) { Text(stringResource(R.string.bluetooth_settings)) }
            },
            // With no car to pick, there is nothing to cancel.
            confirmButton = { TextButton(onClick = { onDismiss() }) { Text(stringResource(if (list.isEmpty()) R.string.close else R.string.cancel)) } },
        )
    }
}

/** "Alpha", big and amber, beside anything CarPlay: it is experimental and may not work. */
@Composable
internal fun AlphaBadge() {
    val dark = gearslipDark()
    androidx.compose.material3.Surface(
        color = warningContainer(dark), contentColor = onWarningContainer(dark),
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            stringResource(R.string.alpha_badge), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/**
 * Android Auto or the CarPlay protocol, in one tap, under Connection. The same choice setup and
 * Home's "Wireless uses" menu make, saved the same way.
 */
@Composable
internal fun CarSystemSwitch(modifier: Modifier = Modifier) {
    val system by app.seb3thehacker.gearslip.car.CarSettings.carSystem.collectAsState()
    val choices = listOf(
        app.seb3thehacker.gearslip.car.CarSystem.ANDROID_AUTO,
        app.seb3thehacker.gearslip.car.CarSystem.CARPLAY,
    )
    val context = androidx.compose.ui.platform.LocalContext.current
    var needCert by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (needCert) NeedCertDialog({ needCert = false }, app.seb3thehacker.gearslip.R.string.certsetup_skip)
    androidx.compose.material3.SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        choices.forEachIndexed { i, choice ->
            SegmentedButton(
                selected = system == choice,
                onClick = {
                    app.seb3thehacker.gearslip.car.CarSettings.setCarSystem(choice)
                    needCert = choice == app.seb3thehacker.gearslip.car.CarSystem.ANDROID_AUTO &&
                        !app.seb3thehacker.gearslip.CertProvider.hasAnyCert(context)
                },
                shape = androidx.compose.material3.SegmentedButtonDefaults.itemShape(i, choices.size),
                icon = {},
            ) {
                // The Alpha badge rides on the CarPlay button below; here it wrapped.
                Text(
                    stringResource(
                        if (choice == app.seb3thehacker.gearslip.car.CarSystem.CARPLAY) R.string.apple_connect else R.string.setup_system_aa,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

/** One line under the switch saying what the choice means for the cable and the certificate. */
@Composable
internal fun CarSystemHint(modifier: Modifier = Modifier) {
    val system by app.seb3thehacker.gearslip.car.CarSettings.carSystem.collectAsState()
    Text(
        stringResource(
            if (system == app.seb3thehacker.gearslip.car.CarSystem.CARPLAY) R.string.wireless_uses_hint_carplay
            else R.string.status_almost_ready_detail,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 6.dp),
    )
}
