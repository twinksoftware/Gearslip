package app.seb3thehacker.gearslip.ui

import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.material.icons.filled.Create

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.car.LauncherMode
import androidx.compose.runtime.withFrameNanos
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.seb3thehacker.gearslip.car.CarBluetooth
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.AppSettings
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.CertProvider
import app.seb3thehacker.gearslip.SessionStatus
import app.seb3thehacker.gearslip.notify.TestMessage
import app.seb3thehacker.gearslip.car.CarSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Gearslip's own settings, as a card on Home beside the car's groups: What's new and language
 * sit in it, and updates and the bigger pieces open a screen of their own.
 */
@Composable
internal fun HomeAppSettings(onOpen: (CarGroup) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // The release notes link sits here once its card on Home is hidden.
    val whatsNewHidden by remember(context) { WhatsNew.hidden(context) }.collectAsStateWithLifecycle()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.home_app),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(start = 4.dp),
        )
        SettingsCard {
            if (whatsNewHidden == true) {
                SettingsRow(
                    stringResource(R.string.settings_whats_new),
                    Modifier.clickable { GearslipLinks.open(context, GearslipLinks.RELEASE_NOTES) },
                    subtitle = stringResource(R.string.settings_whats_new_sub, BuildConfig.VERSION_NAME.substringBefore('+')),
                    icon = Icons.Filled.Star,
                    trailing = { Arrow() },
                )
                SettingsDivider()
            }
            UpdateRow { onOpen(CarGroup.UPDATES) }
            LanguageRow()
            listOf(
                CarGroup.PERMISSIONS to Icons.Filled.Lock,
                CarGroup.USAGE to Icons.Filled.Info,
                CarGroup.ABOUT to Icons.Filled.Info,
            ).forEach { (group, icon) ->
                SettingsDivider()
                SettingsRow(
                    stringResource(group.title),
                    Modifier.clickable { onOpen(group) },
                    icon = icon,
                    trailing = { Arrow() },
                )
            }
        }
    }
}

@Composable
private fun Arrow() = Icon(
    Icons.AutoMirrored.Filled.KeyboardArrowRight,
    contentDescription = null,
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
)

/**
 * Android 13 and later choose an app's language in their own settings, from the languages
 * Gearslip declares; this opens that page, which few people find on their own (issue #51).
 */
@Composable
internal fun LanguageRow() {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    // A new choice arrives as a configuration change, since the manifest keeps the activity.
    val chosen = remember(androidx.compose.ui.platform.LocalConfiguration.current) {
        context.getSystemService(android.app.LocaleManager::class.java)?.applicationLocales?.get(0)
    }
    SettingsDivider()
    SettingsRow(
        stringResource(R.string.settings_language),
        Modifier.clickable {
            runCatching {
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            }
        },
        subtitle = chosen?.let { it.getDisplayName(it).replaceFirstChar { c -> c.titlecase(it) } }
            ?: stringResource(R.string.settings_language_phone),
        icon = androidx.compose.ui.graphics.vector.ImageVector.vectorResource(R.drawable.ic_language),
        trailing = { Arrow() },
    )
}

/** The setup guide replay, and where Gearslip lives outside the app. */
@Composable
internal fun AboutSection(onReplayTutorial: () -> Unit) {
    SettingsSection(null) {
        SettingsRow(
            stringResource(R.string.settings_replay),
            Modifier.clickable(onClick = onReplayTutorial),
            subtitle = stringResource(R.string.settings_replay_sub),
            icon = Icons.Filled.Refresh,
            trailing = { Arrow() },
        )
        SettingsDivider()
        AboutLinkRows()
    }
}

/**
 * How the phone reaches the car, under Home > Car > Connection: whether Gearslip answers at all
 * (off, a stock Android Auto app answers the USB connection instead), cable and wireless in the
 * order it tries them, launcher mode, and the phone's Bluetooth address.
 */
@Composable
internal fun ConnectionRows() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(AppSettings.gearslipEnabled(context)) }
    run {
        SettingsRow(
            stringResource(R.string.settings_use_in_car),
            Modifier.toggleable(enabled, role = Role.Switch) {
                enabled = it
                AppSettings.setGearslipEnabled(context, it)
            },
            subtitle = stringResource(if (enabled) R.string.settings_use_in_car_on else R.string.settings_use_in_car_off),
            icon = Icons.Filled.Settings,
            trailing = { Switch(checked = enabled, onCheckedChange = null) },
        )
        ConnectionOrderRows()
        // For a head unit or a tablet on the dash: the car UI becomes the device's home screen.
        var launcher by remember { mutableStateOf(LauncherMode.enabled(context)) }
        SettingsRow(
            stringResource(R.string.settings_use_as_launcher),
            Modifier.toggleable(launcher, role = Role.Switch) {
                launcher = it
                LauncherMode.setEnabled(context, it)
                // Android doesn't switch home apps by itself; this is where the driver picks Gearslip.
                if (it) LauncherMode.openHomeChoice(context)
            },
            subtitle = stringResource(if (launcher) R.string.settings_use_as_launcher_on else R.string.settings_use_as_launcher_off),
            icon = Icons.Filled.Home,
            trailing = { Switch(checked = launcher, onCheckedChange = null) },
        )
        var address by remember { mutableStateOf(CarBluetooth.typedAddress(context)) }
        var editing by remember { mutableStateOf(false) }
        SettingsRow(
            stringResource(R.string.settings_bt_address),
            Modifier.clickable { editing = true },
            subtitle = address ?: stringResource(R.string.settings_bt_address_off),
            icon = Icons.Filled.Info,
        )
        if (editing) {
            AddressDialog(
                initial = address.orEmpty(),
                onDismiss = { editing = false },
                onSave = { typed ->
                    CarBluetooth.setTypedAddress(context, typed).also { saved ->
                        if (saved) {
                            address = CarBluetooth.typedAddress(context)
                            editing = false
                        }
                    }
                },
            )
        }
    }
}

/**
 * Cable and wireless as a short list in the order Gearslip tries them: arrows move a link up or
 * down, and each has its own switch. Wireless off keeps Gearslip from fighting the car's Bluetooth.
 */
@Composable
private fun ConnectionOrderRows() {
    val context = LocalContext.current
    var cable by remember { mutableStateOf(AppSettings.cableEnabled(context)) }
    var wireless by remember { mutableStateOf(AppSettings.wirelessAutoConnect(context)) }
    var order by remember { mutableStateOf(AppSettings.connectionOrder(context)) }
    val links = if (order == AppSettings.ConnectionOrder.CABLE_FIRST) listOf(true, false) else listOf(false, true)
    fun swap() {
        order = if (order == AppSettings.ConnectionOrder.CABLE_FIRST) AppSettings.ConnectionOrder.WIRELESS_FIRST
        else AppSettings.ConnectionOrder.CABLE_FIRST
        AppSettings.setConnectionOrder(context, order)
    }
    Text(
        stringResource(R.string.settings_order_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
    )
    links.forEachIndexed { index, isCable ->
        val on = if (isCable) cable else wireless
        SettingsRow(
            stringResource(if (isCable) R.string.settings_cable else R.string.settings_wireless_auto),
            Modifier.toggleable(on, role = Role.Switch) {
                if (isCable) {
                    cable = it
                    AppSettings.setCableEnabled(context, it)
                } else {
                    wireless = it
                    AppSettings.setWirelessAutoConnect(context, it)
                }
            },
            subtitle = stringResource(
                when {
                    isCable && on -> R.string.settings_cable_on
                    isCable -> R.string.settings_cable_off
                    on -> R.string.settings_wireless_auto_on
                    else -> R.string.settings_wireless_auto_off
                },
            ),
            leading = {
                Text(
                    "${index + 1}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            trailing = {
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    // With two links, moving either one swaps them.
                    if (index > 0) {
                        IconButton(onClick = ::swap) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.settings_order_up))
                        }
                    } else {
                        IconButton(onClick = ::swap) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.settings_order_down))
                        }
                    }
                    Switch(checked = on, onCheckedChange = null)
                }
            },
        )
    }
}

/** The phone's Bluetooth address, typed in by hand: Android doesn't let apps read it. */
@Composable
internal fun AddressDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Boolean) {
    var text by remember { mutableStateOf(initial) }
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_bt_address)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; invalid = false },
                singleLine = true,
                placeholder = { Text("12:34:56:78:9A:BC") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                isError = invalid,
                supportingText = { Text(stringResource(if (invalid) R.string.settings_bt_address_invalid else R.string.settings_bt_address_hint)) },
            )
        },
        confirmButton = { TextButton(onClick = { invalid = !onSave(text) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** An alert shaped like a map app's question about a hazard, for trying the card. */
private fun showTestAlert() {
    fun button(title: String) = androidx.car.app.model.Action.Builder().setTitle(title).setOnClickListener {}.build()
    app.seb3thehacker.gearslip.car.CarAlerts.show(
        "test",
        androidx.car.app.model.Alert.Builder(1, androidx.car.app.model.CarText.create("Hazard reported ahead"), 8_000)
            .setSubtitle(androidx.car.app.model.CarText.create("Is it still there?"))
            .addAction(button("Yes"))
            .addAction(button("No"))
            .build(),
    )
}

/** Tools for testing a debug build; release builds never show this section. */
@Composable
internal fun DebugSection() {
    val context = LocalContext.current
    SettingsSection("Debug build") {
        SettingsRow(
            "Send a test message",
            // After a few seconds, so there's time to open the car preview and watch it arrive.
            Modifier.clickable {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ TestMessage.post(context.applicationContext) }, 5_000)
            },
            subtitle = "Posts a message notification in 5 seconds, time to open the car preview",
            icon = Icons.AutoMirrored.Filled.Send,
        )
        SettingsDivider()
        SettingsRow(
            "Show a test map alert",
            Modifier.clickable {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ showTestAlert() }, 5_000)
            },
            subtitle = "Puts an app alert on the car preview in 5 seconds",
            icon = Icons.Filled.Info,
        )
        SettingsDivider()
        SettingsRow(
            "Ask for the Bluetooth address",
            Modifier.clickable {
                CarBluetooth.setTypedAddress(context, "")
                CarBluetooth.askForAddressNow(context)
            },
            subtitle = "Clears the saved address and shows Home's card",
            icon = Icons.Filled.Info,
        )
        SettingsDivider()
        val pretend by app.seb3thehacker.gearslip.car.DrivingState.pretendMoving.collectAsState()
        SettingsRow(
            "Pretend the car is moving",
            Modifier.toggleable(pretend, role = Role.Switch) { app.seb3thehacker.gearslip.car.DrivingState.setPretendMoving(it) },
            subtitle = "Turns the driving lock on at a desk",
            trailing = { Switch(checked = pretend, onCheckedChange = null) },
        )
        SettingsDivider()
        val badge by CarSettings.debugBadge.collectAsState()
        SettingsRow(
            "Debug badge on the car screen",
            Modifier.toggleable(badge, role = Role.Switch) { CarSettings.setDebugBadge(it) },
            subtitle = "Turn it off for screenshots",
            trailing = { Switch(checked = badge, onCheckedChange = null) },
        )
    }
}

@Composable
internal fun CertificateSection() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    var refresh by remember { mutableIntStateOf(0) }
    // The cached summary shows at once; the read still runs, in case the cert changed since.
    val summary by produceState(CertSummary.cached, refresh) {
        value = withContext(Dispatchers.Default) { CertSummary.read(context) }
    }

    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var generating by remember { mutableStateOf(false) }
    var detailsOpen by remember { mutableStateOf(false) }
    var linkDialog by remember { mutableStateOf<LinkRequest?>(null) }
    val savedLink = remember(refresh) { app.seb3thehacker.gearslip.CertFromLink.savedLink(context) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingUri = uri
    }

    // With the aasdk certificate loaded, the footer says what to do when a car rejects it.
    val certFooter = stringResource(
        if (summary?.kind == CertProvider.Kind.DOWNLOADED) R.string.cert_downloaded_footer else R.string.cert_next_connection,
    )
    SettingsSection(stringResource(R.string.settings_certificate), footer = notice ?: certFooter) {
        val s = summary
        val loaded = s != null && s.kind != CertProvider.Kind.SELF_SIGNED
        val hasDetails = s?.subject != null || s?.issuer != null
        SettingsRow(
            s?.headline ?: stringResource(R.string.cert_checking),
            if (hasDetails) Modifier.clickable { detailsOpen = !detailsOpen } else Modifier,
            subtitle = s?.validUntil?.let { stringResource(R.string.cert_valid_until, it) },
            icon = if (s == null || loaded) Icons.Filled.Lock else Icons.Filled.Warning,
            tint = if (s == null || loaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            trailing = if (hasDetails) {
                {
                    Icon(
                        if (detailsOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = stringResource(if (detailsOpen) R.string.cert_hide_details else R.string.cert_show_details),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else null,
        )
        AnimatedVisibility(detailsOpen && hasDetails) {
            Column(
                Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                s?.subject?.let { Detail(stringResource(R.string.cert_subject), it) }
                s?.issuer?.let { Detail(stringResource(R.string.cert_issuer), it) }
            }
        }
        if (!BuildConfig.FDROID) {
            SettingsDivider()
            SettingsRow(
                stringResource(if (downloading) R.string.cert_downloading else R.string.cert_download),
                Modifier.clickable(enabled = !downloading) {
                    downloading = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { CertProvider.downloadAndImport(context) } }
                        downloading = false
                        result.onSuccess {
                            notice = resources.getString(R.string.cert_downloaded)
                            refresh++
                        }.onFailure {
                            notice = if (it is app.seb3thehacker.gearslip.CertDownloader.Unreachable) {
                                resources.getString(R.string.cert_unreachable)
                            } else {
                                resources.getString(R.string.cert_download_failed, it.message.toString())
                            }
                        }
                    }
                },
                subtitle = stringResource(R.string.cert_download_sub),
                icon = Icons.Filled.Refresh,
            )
        }
        SettingsDivider()
        SettingsRow(
            stringResource(R.string.cert_link_add),
            Modifier.clickable { linkDialog = LinkRequest() },
            subtitle = stringResource(R.string.cert_link_add_sub),
            icon = Icons.Filled.Create,
        )
        savedLink?.let { (cert, key) ->
            SettingsDivider()
            SettingsRow(
                stringResource(R.string.cert_link_again),
                Modifier.clickable { linkDialog = LinkRequest(cert, key, start = true) },
                subtitle = cert.substringAfter("://").substringBefore('/'),
                icon = Icons.Filled.Refresh,
            )
        }
        SettingsDivider()
        SettingsRow(
            stringResource(R.string.cert_import),
            Modifier.clickable { picker.launch(arrayOf("*/*")) },
            subtitle = stringResource(R.string.cert_import_sub),
            icon = Icons.Filled.Add,
        )
        // Only with nothing loaded: a car would reject this one, so it never stands in for another.
        if (s?.kind == CertProvider.Kind.SELF_SIGNED) {
            SettingsDivider()
            SettingsRow(
                stringResource(if (generating) R.string.cert_generating else R.string.cert_generate),
                Modifier.clickable(enabled = !generating) {
                    generating = true
                    scope.launch {
                        val result = withContext(Dispatchers.Default) { runCatching { CertProvider.generate(context) } }
                        generating = false
                        result.onSuccess {
                            notice = resources.getString(R.string.cert_generated)
                            refresh++
                        }.onFailure { notice = resources.getString(R.string.cert_generate_failed, it.message.orEmpty()) }
                    }
                },
                subtitle = stringResource(R.string.cert_generate_sub),
                icon = Icons.Filled.Build,
            )
        }
        val removable = when (s?.kind) {
            CertProvider.Kind.IMPORTED -> stringResource(R.string.cert_remove_imported)
            CertProvider.Kind.DOWNLOADED -> stringResource(R.string.cert_remove_downloaded)
            CertProvider.Kind.GENERATED -> stringResource(R.string.cert_remove_generated)
            else -> null
        }
        if (removable != null) {
            SettingsDivider()
            SettingsRow(
                removable,
                Modifier.clickable {
                    val removed = when (s?.kind) {
                        CertProvider.Kind.IMPORTED -> { CertProvider.removeImported(context); R.string.cert_removed_imported }
                        CertProvider.Kind.GENERATED -> { CertProvider.removeGenerated(context); R.string.cert_removed_generated }
                        else -> { CertProvider.removeDownloaded(context); R.string.cert_removed_downloaded }
                    }
                    notice = resources.getString(removed)
                    refresh++
                },
                icon = Icons.Filled.Delete,
                tint = MaterialTheme.colorScheme.error,
                titleColor = MaterialTheme.colorScheme.error,
            )
        }
    }

    linkDialog?.let { request ->
        LinkDialog(request, onDismiss = { linkDialog = null }) {
            linkDialog = null
            notice = resources.getString(R.string.cert_link_done)
            refresh++
        }
    }

    pendingUri?.let { uri ->
        PasswordDialog(
            onDismiss = { pendingUri = null },
            onConfirm = { password, reportError ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { CertProvider.importFrom(context, uri, password) }
                    }
                    result.onSuccess {
                        pendingUri = null
                        notice = resources.getString(R.string.cert_imported)
                        refresh++
                    }.onFailure {
                        reportError(resources.getString(R.string.cert_import_failed))
                    }
                }
            },
        )
    }
}

/** What the link dialog opens with: blank, or the saved link to fetch again straight away. */
internal class LinkRequest(val cert: String = "https://", val key: String? = null, val start: Boolean = false)

/**
 * Fetches a certificate from a link (issue #15). It asks for more only when the file needs it:
 * the password of a .p12, or the link to a key that came separately.
 */
@Composable
internal fun LinkDialog(request: LinkRequest, onDismiss: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var cert by remember { mutableStateOf(request.cert) }
    var key by remember { mutableStateOf(request.key) }
    var password by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun go() {
        busy = true
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { app.seb3thehacker.gearslip.CertFromLink.import(context, cert, key?.takeIf { it.isNotBlank() }, password) }
            }
            busy = false
            result.onSuccess { outcome ->
                when (outcome) {
                    app.seb3thehacker.gearslip.CertFromLink.Outcome.Done -> onDone()
                    app.seb3thehacker.gearslip.CertFromLink.Outcome.NeedsKey -> if (key == null) key = "https://" else error = resources.getString(R.string.cert_link_key_note)
                    app.seb3thehacker.gearslip.CertFromLink.Outcome.NeedsPassword -> if (password == null) password = "" else error = resources.getString(R.string.cert_import_failed)
                }
            }.onFailure { error = resources.getString(R.string.cert_link_failed, it.message.orEmpty()) }
        }
    }
    LaunchedEffect(request) { if (request.start) go() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cert_link_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.cert_link_note))
                OutlinedTextField(
                    cert, { cert = it }, label = { Text(stringResource(R.string.cert_link_label)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                key?.let { k ->
                    Text(stringResource(R.string.cert_link_key_note), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        k, { key = it }, label = { Text(stringResource(R.string.cert_link_key)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                }
                password?.let { p ->
                    Text(stringResource(R.string.cert_link_password_note), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        p, { password = it }, label = { Text(stringResource(R.string.cert_link_password)) }, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(::go, enabled = !busy) { Text(stringResource(if (busy) R.string.cert_downloading else R.string.cert_link_download)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Detail(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PasswordDialog(onDismiss: () -> Unit, onConfirm: (String, (String) -> Unit) -> Unit) {
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cert_password_title)) },
        text = {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it; error = null },
                singleLine = true,
                label = { Text(stringResource(R.string.cert_password)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                isError = error != null,
                supportingText = { Text(error ?: stringResource(R.string.cert_password_hint)) },
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(password) { error = it } }) { Text(stringResource(R.string.cert_import_button)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
