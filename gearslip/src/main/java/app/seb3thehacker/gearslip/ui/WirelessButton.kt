package app.seb3thehacker.gearslip.ui

import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.R
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.bluetooth.BluetoothDevice
import android.content.pm.PackageManager
import android.os.Build
import android.content.Context
import android.net.wifi.WifiManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.seb3thehacker.gearslip.wireless.WirelessLink

/** What the wireless start-up needs: Bluetooth to reach the car, nearby Wi-Fi to join its network, local network to talk to it. */
private val WIRELESS_PERMISSIONS = buildList {
    add(Manifest.permission.BLUETOOTH_CONNECT)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
    // Android 17 silently drops traffic to local addresses, the car included, without it.
    if (Build.VERSION.SDK_INT >= 37) add("android.permission.ACCESS_LOCAL_NETWORK")
    add(Manifest.permission.ACCESS_FINE_LOCATION)
}.toTypedArray()

/**
 * Wireless Android Auto, in Home's status card: pick the paired car, and Gearslip connects to
 * it over Bluetooth and Wi-Fi.
 */
@Composable
internal fun WirelessButton(request: Int = 0, showButton: Boolean = true) {
    val context = LocalContext.current
    var devices by remember { mutableStateOf<List<BluetoothDevice>?>(null) }
    var denied by remember { mutableStateOf(false) }
    var showWifiDialog by remember { mutableStateOf(false) }
    var needCert by remember { mutableStateOf(false) }
    if (needCert) NeedCertDialog({ needCert = false })

    fun granted() = WIRELESS_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted()) devices = WirelessLink.pairedDevices(context) else denied = true
    }

    val connect = {
        val wifiManager = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (!app.seb3thehacker.gearslip.CertProvider.hasAnyCert(context)) {
            needCert = true
        } else if (!wifiManager.isWifiEnabled) {
            showWifiDialog = true
        } else {
            denied = false
            if (granted()) devices = WirelessLink.pairedDevices(context) else ask.launch(WIRELESS_PERMISSIONS)
        }
        Unit
    }
    // Home's one Connect button asks for this link by counting up [request].
    androidx.compose.runtime.LaunchedEffect(request) { if (request > 0) connect() }
    if (showButton) Button(
        onClick = connect,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
    ) {
        Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.wireless_connect), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
    // Under the button, in the error colour: above it, the message pushed the button down from
    // under the finger that had just tapped it.
    if (denied) {
        Text(
            stringResource(R.string.wireless_needs_permission),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 8.dp),
        )
        // Once Android stops asking, the only way back is the app's own permission settings.
        TextButton(
            onClick = {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                    )
                }
            },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(stringResource(R.string.wireless_enable_permission)) }
    }

    devices?.let { list ->
        AlertDialog(
            onDismissRequest = { devices = null },
            title = { Text(stringResource(R.string.wireless_which_car)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (list.isEmpty()) {
                        Text(stringResource(R.string.wireless_none_paired))
                    }
                    list.forEach { device ->
                        Text(
                            WirelessLink.name(device),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    devices = null
                                    WirelessLink.start(context, device)
                                    // Asks each time until the driver allows it, as for a CarPlay car.
                                    app.seb3thehacker.gearslip.wireless.WirelessAuto.askAgain(context, device)
                                }
                                .padding(vertical = 14.dp),
                        )
                        // A car the driver once said no to never asks again, so offer the way back here.
                        if (app.seb3thehacker.gearslip.wireless.WirelessAuto.declinedEarlier(context, device)) {
                            Text(
                                stringResource(R.string.wireless_auto_off),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = {
                                    devices = null
                                    app.seb3thehacker.gearslip.wireless.WirelessAuto.askAgain(context, device)
                                },
                                modifier = Modifier.padding(bottom = 4.dp),
                            ) { Text(stringResource(R.string.wireless_auto_turn_on)) }
                        }
                    }
                    // The car has to be paired before it shows up here, and pairing happens in Android's settings.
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

    // A wireless car hands over its own Wi-Fi network, which the phone can't join with Wi-Fi off.
    if (showWifiDialog) {
        AlertDialog(
            onDismissRequest = { showWifiDialog = false },
            title = { Text(stringResource(R.string.wireless_wifi_off_title)) },
            text = { Text(stringResource(R.string.wireless_wifi_off_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showWifiDialog = false
                    runCatching { context.startActivity(Intent(Settings.Panel.ACTION_WIFI)) }
                }) { Text(stringResource(R.string.wireless_wifi_turn_on)) }
            },
            dismissButton = { TextButton(onClick = { showWifiDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * A VPN kept wireless Android Auto from reaching the car: Android sent the phone's traffic
 * through it instead of the car's Wi-Fi. Home's card says so too, but the driver is usually
 * away from the phone by then, so this is still there when they come back.
 */
@Composable
fun VpnDialog(car: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.vpn_title)) },
        text = { Text(stringResource(R.string.vpn_body, car)) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                runCatching { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
            }) { Text(stringResource(R.string.vpn_settings)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.overlay_ok)) } },
    )
}
