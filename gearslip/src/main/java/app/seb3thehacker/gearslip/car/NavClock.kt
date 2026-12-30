package app.seb3thehacker.gearslip.car

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.Icons
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.notify.CarNotifications
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import java.text.SimpleDateFormat
import java.util.Date

/**
 * The time, the phone's connection and its battery; opens the dashboard, which lists the
 * notifications too, so a dot here marks anything unread.
 */
@Composable
internal fun NavClock(navigator: CarNavigator) {
    val battery by CarEnvironment.battery.collectAsState()
    val now by rememberNow()
    val side by CarSettings.navBarPosition.collectAsState()
    val vertical = side != NavBarPosition.BOTTOM
    val link by rememberPhoneLink()
    val quiet by CarSettings.doNotDisturb.collectAsState()
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    // Big digits and no AM/PM: the driver knows which half of the day it is.
    val twentyFour = android.text.format.DateFormat.is24HourFormat(context)
    val hours = SimpleDateFormat(if (twentyFour) "HH" else "h", locale).format(Date(now))
    val minutes = SimpleDateFormat("mm", locale).format(Date(now))
    val accent = MaterialTheme.colorScheme.primary
    val unread by CarNotifications.unread.collectAsState()

    NavChip(
        selected = navigator.current == CarScreen.Dashboard || navigator.current is CarScreen.Notifications,
        onClick = { navigator.dashboard() },
        padding = if (vertical) 2.dp else 8.dp,
    ) {
        if (unread > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = if (vertical) 2.dp else 8.dp, y = (-2).dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
        }
        val time = @Composable { size: Int ->
            Text(
                "$hours:$minutes",
                style = TextStyle(fontSize = size.sp, lineHeight = (size + 1).sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
            )
        }
        val icons = @Composable {
            if (quiet) Icon(Icons.Filled.DoNotDisturbOn, stringResource(R.string.notif_dnd), Modifier.size(14.dp))
            // A side bar is too narrow for the network's name.
            PhoneLinkIcon(link, label = !vertical)
            if (battery.percent >= 0) BatteryIcon(battery)
        }
        // One row along the bottom, with the time at the end. A side bar puts the time on top, and the
        // icons under it on as many rows as they need.
        if (vertical) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                time(21)
                FlowRow(
                    Modifier.widthIn(max = 66.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) { icons() }
            }
        } else {
            Row(Modifier.height(40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) { icons() }
                time(26)
            }
        }
    }
}

/** The phone's battery, filled to its level, with a bolt inside while charging. */
@Composable
private fun BatteryIcon(battery: CarEnvironment.Battery) {
    val surface = MaterialTheme.colorScheme.surface
    val dark = surface.luminance() < 0.5f
    // Deep enough under light digits, or pale enough under dark ones.
    val color = when {
        battery.percent < 15 -> if (dark) Color(0xFFC62828) else Color(0xFFFF9B9B)
        battery.percent < 30 -> if (dark) Color(0xFF9A6200) else Color(0xFFFFCF66)
        else -> if (dark) Color(0xFF1E7B36) else Color(0xFF8FE3A5)
    }
    val on = LocalContentColor.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 30.dp, height = 15.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val line = 1.3.dp.toPx()
                val nub = 2.dp.toPx()
                val body = Size(size.width - nub - line * 2, size.height - line)
                drawRoundRect(on, Offset(line / 2, line / 2), body, CornerRadius(4.dp.toPx()), style = Stroke(line))
                drawRoundRect(
                    on, Offset(size.width - nub, size.height * 0.3f), Size(nub, size.height * 0.4f), CornerRadius(nub / 2),
                )
                val gap = line * 1.4f
                drawRoundRect(
                    color, Offset(gap, gap),
                    Size((body.width - gap * 2 + line) * battery.percent / 100, size.height - gap * 2),
                    CornerRadius(2.dp.toPx()),
                )
            }
            if (battery.charging) {
                // Centred in the body, not counting the nub.
                Canvas(Modifier.padding(end = 3.dp).size(width = 9.dp, height = 13.dp)) {
                    val w = size.width
                    val h = size.height
                    val bolt = Path().apply {
                        moveTo(w * 0.6f, 0f)
                        lineTo(0f, h * 0.58f)
                        lineTo(w * 0.45f, h * 0.58f)
                        lineTo(w * 0.4f, h)
                        lineTo(w, h * 0.4f)
                        lineTo(w * 0.55f, h * 0.4f)
                        close()
                    }
                    // Edged in the background's colour, so it shows over the fill and beyond it.
                    drawPath(bolt, surface, style = Stroke(2.dp.toPx()))
                    drawPath(bolt, on)
                }
            }
        }
    }
}

/** How the phone reaches the internet. [Mobile.bars] runs from 0, no signal, to 4. */
private sealed interface PhoneLink {
    data object Wifi : PhoneLink
    data class Airplane(val wifi: Boolean) : PhoneLink
    /** [generation] is "5G", "LTE" and the like, or empty when the phone has no data network. */
    data class Mobile(val bars: Int, val generation: String) : PhoneLink
}

@Composable
private fun PhoneLinkIcon(link: PhoneLink, label: Boolean) {
    val modifier = Modifier.size(14.dp)
    when (link) {
        PhoneLink.Wifi -> Icon(ImageVector.vectorResource(R.drawable.wifi_24), null, modifier)
        is PhoneLink.Airplane -> Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            Icon(ImageVector.vectorResource(R.drawable.airplane_24), null, modifier)
            if (link.wifi) Icon(ImageVector.vectorResource(R.drawable.wifi_24), null, modifier)
        }
        is PhoneLink.Mobile -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val on = LocalContentColor.current
            Canvas(Modifier.size(width = 14.dp, height = 12.dp)) {
                val bar = size.width / 5.5f
                repeat(4) { i ->
                    val h = size.height * (i + 1) / 4
                    drawRoundRect(
                        if (i < link.bars) on else on.copy(alpha = 0.3f),
                        topLeft = Offset(i * bar * 1.5f, size.height - h),
                        size = Size(bar, h),
                        cornerRadius = CornerRadius(bar / 3),
                    )
                }
            }
            if (label && link.generation.isNotEmpty()) {
                Text(link.generation, style = TextStyle(fontSize = 12.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
            }
        }
    }
}

/** The network's name as a status bar writes it; 5G on LTE's anchor counts as 5G. */
private fun generation(info: TelephonyDisplayInfo): String {
    when (info.overrideNetworkType) {
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> return "5G"
    }
    return when (info.networkType) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G"
        TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
        TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_EVDO_0,
        TelephonyManager.NETWORK_TYPE_EVDO_A, TelephonyManager.NETWORK_TYPE_EVDO_B -> "3G"
        TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS,
        TelephonyManager.NETWORK_TYPE_CDMA, TelephonyManager.NETWORK_TYPE_1xRTT -> "2G"
        else -> ""
    }
}

/**
 * Airplane mode, else Wi-Fi when that carries the phone's traffic, else mobile signal. None of
 * this needs a permission beyond ACCESS_NETWORK_STATE.
 */
@Composable
private fun rememberPhoneLink(): State<PhoneLink> {
    val context = LocalContext.current.applicationContext
    return produceState<PhoneLink>(PhoneLink.Mobile(0, ""), context) {
        phoneLink(context).collect { value = it }
    }
}

private fun phoneLink(context: Context) = callbackFlow<PhoneLink> {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val telephony = context.getSystemService(TelephonyManager::class.java)
    var wifi = false
    var bars = telephony?.signalStrength?.level ?: 0
    var generation = ""
    fun airplane() = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
    fun send() {
        trySend(if (airplane()) PhoneLink.Airplane(wifi) else if (wifi) PhoneLink.Wifi else PhoneLink.Mobile(bars, generation))
    }

    val network = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            wifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            send()
        }

        override fun onLost(network: Network) {
            wifi = false
            send()
        }
    }
    val signal = object : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
        override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
            bars = signalStrength.level
            send()
        }
    }
    // Apart from the signal listener, so a phone that refuses one still reports the other.
    val display = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
        override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
            generation = generation(telephonyDisplayInfo)
            send()
        }
    }
    val airplaneChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = send()
    }
    send()
    runCatching { connectivity?.registerDefaultNetworkCallback(network) }
    runCatching { telephony?.registerTelephonyCallback(context.mainExecutor, signal) }
    runCatching { telephony?.registerTelephonyCallback(context.mainExecutor, display) }
    context.registerReceiver(airplaneChanged, IntentFilter(Intent.ACTION_AIRPLANE_MODE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
    awaitClose {
        runCatching { connectivity?.unregisterNetworkCallback(network) }
        runCatching { telephony?.unregisterTelephonyCallback(signal) }
        runCatching { telephony?.unregisterTelephonyCallback(display) }
        context.unregisterReceiver(airplaneChanged)
    }
}
