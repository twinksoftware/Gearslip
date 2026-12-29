package app.seb3thehacker.gearslip.ui

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import app.seb3thehacker.gearslip.car.CarBluetooth
import app.seb3thehacker.gearslip.wireless.WirelessAuto
import app.seb3thehacker.gearslip.wireless.WirelessLink

/** Bluetooth to reach the car, nearby Wi-Fi to join its network, local network to talk to it. */
private val APPLE_PERMISSIONS =
    buildList {
        add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        if (Build.VERSION.SDK_INT >= 37) add("android.permission.ACCESS_LOCAL_NETWORK")
        add(Manifest.permission.ACCESS_FINE_LOCATION)
    }.toTypedArray()

/**
 * Connects to a car that only has CarPlay (beta, debug builds only): pick the paired car, after
 * typing the phone's Bluetooth address once, which the car checks.
 */
@Composable
internal fun AppleCarButton(main: Boolean = false) {
    val context = LocalContext.current
    var devices by remember { mutableStateOf<List<BluetoothDevice>?>(null) }
    var askAddress by remember { mutableStateOf(false) }

    fun granted() =
        APPLE_PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun next() {
        if (CarBluetooth.typedAddress(context) == null) askAddress = true else devices = WirelessLink.pairedDevices(context)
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
            else -> ask.launch(APPLE_PERMISSIONS)
        }
    }
    // With CarPlay chosen it is the wireless button itself, in that button's place and look.
    // Either way it carries a large Alpha badge: this is experimental and should look it.
    if (main) {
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

    if (askAddress) {
        var typed by remember { mutableStateOf("") }
        var bad by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { askAddress = false },
            title = { Text(stringResource(R.string.apple_address_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.apple_address_body))
                    OutlinedTextField(
                        value = typed,
                        onValueChange = {
                            typed = it
                            bad = false
                        },
                        label = { Text(stringResource(R.string.apple_address_label)) },
                        isError = bad,
                        supportingText = if (bad) ({ Text(stringResource(R.string.apple_address_bad)) }) else null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (typed.isNotBlank() && CarBluetooth.setTypedAddress(context, typed)) {
                        askAddress = false
                        devices = WirelessLink.pairedDevices(context)
                    } else {
                        bad = true
                    }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { askAddress = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    devices?.let { list ->
        AlertDialog(
            onDismissRequest = { devices = null },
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
                                        devices = null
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
                    devices = null
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) { Text(stringResource(R.string.bluetooth_settings)) }
            },
            // With no car to pick, there is nothing to cancel.
            confirmButton = { TextButton(onClick = { devices = null }) { Text(stringResource(if (list.isEmpty()) R.string.close else R.string.cancel)) } },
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
 * Android Auto or the CarPlay protocol, in one tap: on Home above the connect buttons, and under
 * Connection. The same choice setup makes, saved the same way.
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
            if (system == app.seb3thehacker.gearslip.car.CarSystem.CARPLAY) R.string.car_system_hint_carplay
            else R.string.car_system_hint_aa,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 6.dp),
    )
}
