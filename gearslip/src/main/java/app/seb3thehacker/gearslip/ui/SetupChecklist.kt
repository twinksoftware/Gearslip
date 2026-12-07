package app.seb3thehacker.gearslip.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.seb3thehacker.gearslip.AppSettings
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.CertProvider
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.call.CarCalls
import app.seb3thehacker.gearslip.car.CarSettings
import app.seb3thehacker.gearslip.car.Prefetch
import app.seb3thehacker.gearslip.host.AndroidAuto
import app.seb3thehacker.gearslip.speech.SpeechModels
import app.seb3thehacker.gearslip.stats.UsageStats

/** The Calls step: who's calling, the contacts, answering and dialling, and the car's Bluetooth for pairing. */
private val CALLS = arrayOf(
    Manifest.permission.READ_PHONE_STATE,
    Manifest.permission.READ_CALL_LOG,
    Manifest.permission.READ_CONTACTS,
    Manifest.permission.ANSWER_PHONE_CALLS,
    Manifest.permission.CALL_PHONE,
    Manifest.permission.BLUETOOTH_CONNECT,
)
private val LOCATION = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
private val MIC = arrayOf(Manifest.permission.RECORD_AUDIO)

private fun allowed(context: Context, vararg permissions: String) =
    permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/** Android Auto's package, when it's installed and still switched on. */
private fun activeAndroidAuto(context: Context): String? =
    AndroidAuto.installedPackage(context)?.takeIf { AndroidAuto.isActive(context, it) }

/** The steps a first drive needs, in the order the footer's button works through them. */
private enum class Needed { CERT, ANDROID_AUTO, CALLS, LOCATION }

/**
 * First-run setup on one page: a checklist with the steps a first drive needs at the top, the
 * optional extras below them, and a footer whose button always does the next step. Each step checks
 * itself again whenever the app comes back to the front, so a permission granted in Android's own
 * settings ticks off here too.
 */
@Composable
fun SetupChecklistScreen(onOpenCertSetup: () -> Unit, onRequestCallScreening: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val c = introColors()

    // Bumped on every return to the front and after each permission answer, to re-read the steps.
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val permissionAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) {
            Prefetch.warm(context, force = true)
            CarCalls.start(context)
        }
        tick++
    }

    val usbAudio by CarSettings.pipeAudio.collectAsState()
    // Re-read on each tick; the reads are cheap system lookups.
    val hasCert = remember(tick) { CertProvider.hasAnyCert(context) }
    val androidAuto = remember(tick) { activeAndroidAuto(context) }
    val calls = remember(tick) { allowed(context, *CALLS) }
    val location = remember(tick) { allowed(context, *LOCATION) }
    val mic = remember(tick) { allowed(context, *MIC) }
    // The microphone is only for voice and music through Gearslip, so it isn't counted here.
    val needed = buildList {
        if (!hasCert) add(Needed.CERT)
        if (androidAuto != null) add(Needed.ANDROID_AUTO)
        if (!calls) add(Needed.CALLS)
        if (!location) add(Needed.LOCATION)
    }
    val next = needed.firstOrNull()

    val openAndroidAuto = {
        androidAuto?.let {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", it, null)))
        }
        Unit
    }
    val askCalls = { permissionAsk.launch(CALLS) }
    val askLocation = { permissionAsk.launch(LOCATION) }

    fun finish() {
        AppSettings.setSeenPermissionsSetup(context)
        // Leaving without answering the usage notes is a no, as on the old guide's last page.
        if (!UsageStats.asked(context)) UsageStats.set(context, false)
        if (!CertProvider.hasAnyCert(context)) AppSettings.setSkippedCertSetup(context)
        onDone()
    }

    Column(Modifier.fillMaxSize().background(c.surface).systemBarsPadding()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.setup_title), color = c.onSurface, style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Black, lineHeight = 38.sp))
            Text(stringResource(R.string.setup_sub), color = c.onVariant, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.guide_safety_body), color = c.onVariant, style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp))

            GroupLabel(c, stringResource(R.string.setup_to_connect))
            Step(
                c, done = hasCert, current = next == Needed.CERT,
                title = stringResource(R.string.setup_cert_title),
                doneLine = stringResource(R.string.setup_cert_done),
                body = stringResource(R.string.setup_cert_body),
                action = stringResource(R.string.setup_cert_action) to onOpenCertSetup,
            )
            Step(
                c, done = androidAuto == null, current = next == Needed.ANDROID_AUTO,
                title = stringResource(R.string.guide_android_auto_title).removeSuffix("."),
                doneLine = stringResource(R.string.setup_aa_done),
                body = stringResource(R.string.guide_android_auto_body),
                action = stringResource(R.string.guide_open_android_auto) to openAndroidAuto,
            )
            Text(stringResource(R.string.guide_default_body), color = c.onVariant, style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp), modifier = Modifier.padding(horizontal = 4.dp))

            GroupLabel(c, stringResource(R.string.setup_for_drive))
            Step(
                c, done = calls, current = next == Needed.CALLS,
                title = stringResource(R.string.guide_calls_title).removeSuffix("."),
                doneLine = stringResource(R.string.setup_allowed),
                body = stringResource(R.string.guide_calls_body),
                action = stringResource(R.string.guide_allow) to askCalls,
            )
            Step(
                c, done = location, current = next == Needed.LOCATION,
                title = stringResource(R.string.guide_location_title).removeSuffix("."),
                doneLine = stringResource(R.string.setup_allowed),
                body = stringResource(R.string.guide_location_body),
                action = stringResource(R.string.guide_allow) to askLocation,
            )
            Step(
                c, done = mic, current = false,
                title = stringResource(R.string.guide_mic_title).removeSuffix("."),
                doneLine = stringResource(R.string.setup_allowed),
                body = stringResource(R.string.guide_mic_body),
                action = stringResource(R.string.guide_allow) to { permissionAsk.launch(MIC) },
            )
            Step(
                c, done = CarSettings.pipeAudioChosen, current = false,
                title = stringResource(R.string.guide_audio_title).removeSuffix("."),
                doneLine = null,
                body = stringResource(R.string.guide_audio_body),
            ) { AudioChoice() }

            MoreSteps(c, tick, usbAudio, onRequestCallScreening) { permissionAsk.launch(it) }
            Spacer(Modifier.height(8.dp))
        }

        // The footer: how much is left, and one button for the next thing.
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HorizontalDivider(color = c.outline.copy(alpha = 0.5f))
            Text(
                if (needed.isEmpty()) stringResource(R.string.setup_ready)
                else pluralStringResource(R.plurals.setup_steps_left, needed.size, needed.size),
                color = c.onSurface, style = MaterialTheme.typography.bodyLarge,
            )
            val (label, act) = when (next) {
                Needed.CERT -> stringResource(R.string.setup_cert_action) to onOpenCertSetup
                Needed.ANDROID_AUTO -> stringResource(R.string.guide_open_android_auto) to openAndroidAuto
                Needed.CALLS -> stringResource(R.string.setup_calls_action) to askCalls
                Needed.LOCATION -> stringResource(R.string.setup_location_action) to askLocation
                null -> stringResource(R.string.guide_done) to ::finish
            }
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(c.primary).clickable(onClick = act)
                    .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = c.onPrimary, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)) }
            if (next != null) {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).clickable(onClick = ::finish).heightIn(min = 48.dp).padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(R.string.setup_finish_later), color = c.primary, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)) }
            }
        }
    }
}

/** The extras, under their own heading: each works later too, so none is counted as left to do. */
@Composable
private fun MoreSteps(
    c: IntroColors, tick: Int, usbAudio: Boolean,
    onRequestCallScreening: () -> Unit, ask: (Array<String>) -> Unit,
) {
    val context = LocalContext.current
    val messages = remember(tick) { hasNotificationAccess(context) }
    val calendar = remember(tick) { allowed(context, Manifest.permission.READ_CALENDAR) }
    val notifications = remember(tick) { allowed(context, Manifest.permission.POST_NOTIFICATIONS) }
    val screening = remember(tick) { hasCallScreeningRole(context) }
    val voice = remember(tick) { SpeechModels.RECOMMENDED.all { SpeechModels.isReady(context, it) } }
    val projectMedia = remember(tick) { hasProjectMediaOp(context) }
    val readable = remember(tick) { allowed(context, Manifest.permission.WRITE_SECURE_SETTINGS) }
    val usage = remember(tick) { UsageStats.asked(context) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GroupLabel(c, stringResource(R.string.setup_extras))
        Text(stringResource(R.string.setup_more_note), color = c.onVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp))
        val done = stringResource(R.string.setup_done)
        Step(
            c, messages, false, stringResource(R.string.guide_messages_title).removeSuffix("."), done,
            stringResource(R.string.guide_messages_body),
            stringResource(R.string.guide_open_notification_access) to { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
        )
        Step(
            c, calendar, false, stringResource(R.string.guide_calendar_title).removeSuffix("."), done,
            stringResource(R.string.guide_calendar_body),
            stringResource(R.string.guide_allow) to { ask(arrayOf(Manifest.permission.READ_CALENDAR)) },
        )
        Step(
            c, notifications, false, stringResource(R.string.guide_notifications_title).removeSuffix("."), done,
            stringResource(R.string.guide_notifications_body),
            stringResource(R.string.guide_allow) to { ask(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) },
        )
        Step(
            c, screening, false, stringResource(R.string.guide_answer_title).removeSuffix("."), done,
            stringResource(R.string.guide_answer_body),
            stringResource(R.string.guide_set_up) to onRequestCallScreening,
        )
        Step(
            c, voice, false, stringResource(R.string.guide_voice_title).removeSuffix("."), done,
            stringResource(R.string.guide_voice_body, SpeechModels.RECOMMENDED.sumOf { it.downloadMb }),
            stringResource(R.string.guide_download_voice) to { SpeechModels.downloadRecommended(context) },
        ) { VoiceDownloadStatus() }
        val shizukuRoute = CarSettings.shizukuAudio.collectAsState().value
        if (usbAudio) {
            Step(
                c, projectMedia, false, stringResource(R.string.guide_audio_prompt_title).removeSuffix("."), done,
                stringResource(R.string.guide_audio_prompt_body),
            ) {
                CopyableCommand("adb shell appops set ${BuildConfig.APPLICATION_ID} PROJECT_MEDIA allow")
                ShizukuGrantButton(required = shizukuRoute)
            }
            Step(
                c, readable, false, stringResource(R.string.guide_readable_title).removeSuffix("."), done,
                stringResource(R.string.guide_readable_body),
            ) {
                CopyableCommand("adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.WRITE_SECURE_SETTINGS")
                ShizukuGrantButton(required = shizukuRoute)
            }
        }
        Step(
            c, usage, false, stringResource(R.string.guide_usage_title).removeSuffix("."), stringResource(R.string.setup_answered),
            usageStatsIntro(context),
        ) { UsageStatsChoices() }
    }
}

@Composable
private fun GroupLabel(c: IntroColors, text: String) {
    Text(text, color = c.primary, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 12.dp, start = 4.dp))
}

/**
 * One step: a round tick, its title, and either a short "done" line or what it's for with its
 * button. The step to do now is outlined. A done step can still be opened to change it.
 */
@Composable
private fun Step(
    c: IntroColors,
    done: Boolean,
    current: Boolean,
    title: String,
    doneLine: String?,
    body: CharSequence,
    action: Pair<String, () -> Unit>? = null,
    content: (@Composable () -> Unit)? = null,
) {
    var opened by rememberSaveable(title) { mutableStateOf(false) }
    val expanded = !done || opened || doneLine == null
    val shape = MaterialTheme.shapes.extraLarge
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.primaryC.copy(alpha = 0.18f).compositeOver(c.surface))
            .then(if (current) Modifier.border(BorderStroke(2.dp, c.primary), shape) else Modifier)
            .clickable(enabled = done && doneLine != null) { opened = !opened }
            .animateContentSize()
            .padding(18.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(30.dp).clip(CircleShape)
                .then(if (done) Modifier.background(c.primary) else Modifier.border(BorderStroke(2.dp, c.outline), CircleShape)),
            contentAlignment = Alignment.Center,
        ) { if (done) Icon(Icons.Filled.Check, null, tint = c.onPrimary, modifier = Modifier.size(20.dp)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = c.onSurface, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
            if (done && doneLine != null && !opened) {
                Text(doneLine, color = c.onVariant, style = MaterialTheme.typography.bodyLarge)
                return@Column
            }
            if (!expanded) return@Column
            Text(
                body as? androidx.compose.ui.text.AnnotatedString ?: androidx.compose.ui.text.AnnotatedString(body.toString()),
                color = c.onVariant, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 21.sp),
            )
            content?.invoke()
            if (action != null && !done) {
                Box(
                    Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50)).background(c.primaryC).clickable(onClick = action.second)
                        .heightIn(min = 44.dp).padding(horizontal = 20.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(action.first, color = c.onPrimaryC, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)) }
            }
        }
    }
}

