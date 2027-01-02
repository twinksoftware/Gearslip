package app.seb3thehacker.gearslip.car

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.SystemClock
import android.telephony.TelephonyManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.car.theme.GsButton
import app.seb3thehacker.gearslip.car.theme.GsTone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * What the driving lock covers while [DrivingState] says the car is moving, and who gets past it.
 *
 *  - [Tier.PASSENGER]: typing, parked-only taps, long text. A passenger unlocks it on the car
 *    screen by holding a button on their side for [HOLD_MS].
 *  - [Tier.PARKED]: the web browser, the phone's screen, and phone apps not made for driving.
 *    All of them can show video, so no passenger unlocks them.
 *  - [Tier.VIDEO]: video apps. Locked like [Tier.PARKED], and the cover says so.
 *
 * Passenger unlock is off unless the driver turned it on ([CarSettings.passengerUnlockActive]).
 * An unlock lasts [UNLOCK_MS], or until the car screen changes, whichever comes first.
 *
 * When nothing says whether the car moves ([DrivingState.State.canConfirmParked]), the cover
 * offers "I'm parked" instead, which someone confirms on the unlocked phone.
 */
object DrivingLock {

    enum class Tier { PASSENGER, PARKED, VIDEO }

    private const val UNLOCK_MS = 5 * 60_000L
    private const val PHONE_WAIT_MS = 60_000L
    internal const val HOLD_MS = 2_000L
    private const val CHANNEL = "driving_lock"
    private const val NOTIFICATION_ID = 0x6c6f636b
    internal const val ACTION_UNLOCK = "app.seb3thehacker.gearslip.action.PARKED"

    /** When the passenger unlock ends, or null with none. */
    private val unlockFlow = MutableStateFlow<Long?>(null)
    private val phoneWaitFlow = MutableStateFlow(false)
    /** True while the car screen waits for the phone to confirm the car is parked. */
    val waitingForPhone: StateFlow<Boolean> = phoneWaitFlow

    private val promptFlow = MutableStateFlow(false)
    /** Whether the passenger prompt is open. */
    val prompt: StateFlow<Boolean> = promptFlow

    /** Opens the passenger prompt over the whole car screen. */
    fun ask() {
        if (CarSettings.passengerUnlockActive) promptFlow.value = true
    }

    fun closePrompt() {
        promptFlow.value = false
    }

    private var context: Context? = null
    private var screen: Any? = null
    private var expiry: Job? = null
    private var phoneWait: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var mirrorWatch: Job? = null
    private var parkedWatch: Job? = null

    fun init(appContext: Context) {
        context = appContext.applicationContext
        // A speed arrived while the phone was asking: the question has no point any more.
        if (parkedWatch?.isActive != true) {
            parkedWatch = scope.launch {
                DrivingState.state.collect { if (!it.canConfirmParked) stopAskingPhone() }
            }
        }
        // The phone mirror takes the whole frame, so no cover can show over it: the lock ends
        // the mirror instead, and the cover shows over the screen it came from.
        if (mirrorWatch?.isActive != true) {
            mirrorWatch = scope.launch {
                kotlinx.coroutines.flow.combine(DrivingState.state, unlockFlow, app.seb3thehacker.gearslip.mirror.PhoneMirror.active) { _, _, mirroring ->
                    mirroring && blocked(Tier.PARKED, DrivingState.Restriction.VIDEO)
                }.collect { stop ->
                    if (stop) {
                        GearslipLog.i("driving lock: stopped the phone mirror")
                        app.seb3thehacker.gearslip.mirror.PhoneMirror.requestStop()
                    }
                }
            }
        }
    }

    /**
     * How an app screen is locked while moving, by its [CarScreen.App] id: null for screens safe
     * while driving. A phone app opts out the way Android Automotive apps do, with
     * `<meta-data android:name="distractionOptimized" android:value="true"/>` on its launch
     * activity.
     */
    fun tierFor(context: Context, id: String): Tier? = when {
        id == "web" -> Tier.PARKED
        id.startsWith(NATIVE_APP_PREFIX) -> phoneAppTier(context, id.removePrefix(NATIVE_APP_PREFIX))
        else -> null
    }

    private fun phoneAppTier(context: Context, packageName: String): Tier? = runCatching {
        val pm = context.packageManager
        val launch = pm.getLaunchIntentForPackage(packageName) ?: return@runCatching Tier.PARKED
        val info = pm.resolveActivity(launch, android.content.pm.PackageManager.GET_META_DATA)?.activityInfo
        when {
            info?.applicationInfo?.category == android.content.pm.ApplicationInfo.CATEGORY_VIDEO -> Tier.VIDEO
            info?.metaData?.getBoolean("distractionOptimized", false) == true -> null
            else -> Tier.PARKED
        }
    }.getOrDefault(Tier.PARKED)

    /**
     * Whether [tier] is locked right now. [restriction] narrows it to one of the car's
     * restrictions; null means any restriction locks it.
     */
    fun blocked(tier: Tier, restriction: DrivingState.Restriction? = null): Boolean =
        blocked(DrivingState.state.value, unlockFlow.value, tier, restriction)

    private fun blocked(state: DrivingState.State, unlockedUntil: Long?, tier: Tier, restriction: DrivingState.Restriction?): Boolean {
        val restricted = if (restriction == null) state.locked else state.restricts(restriction)
        if (!restricted) return false
        return tier != Tier.PASSENGER || unlockedUntil == null || SystemClock.elapsedRealtime() > unlockedUntil
    }

    /** The car screen moved to [key]: an unlock ends with the screen it was made on. */
    fun screenChanged(key: Any) {
        if (screen != null && screen != key && unlockFlow.value != null) {
            GearslipLog.i("driving lock: passenger unlock ended, screen changed")
            clear()
        }
        screen = key
    }

    /** The car went away, or the car stopped: start from locked next time. */
    fun clear() {
        expiry?.cancel()
        unlockFlow.value = null
        promptFlow.value = false
        stopAskingPhone()
    }

    private fun stopAskingPhone() {
        phoneWait?.cancel()
        if (!phoneWaitFlow.value) return
        phoneWaitFlow.value = false
        context?.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    /**
     * A parked-only tap the lock held back: asks the phone when Gearslip can't tell whether the
     * car moves, offers the passenger prompt when that can unlock it, or says why nothing
     * happened, as Android Auto does.
     */
    @androidx.annotation.MainThread
    fun parkedOnlyTapped(tier: Tier = Tier.PASSENGER) {
        val ctx = context ?: return
        if (DrivingState.state.value.canConfirmParked) {
            askPhone()
            val hint = if (phoneCanAsk(ctx)) R.string.drive_lock_tap_phone else R.string.drive_lock_no_notifications
            CarToasts.show(this, ctx.getString(hint), androidx.car.app.CarToast.LENGTH_LONG)
            return
        }
        if (tier == Tier.PASSENGER && CarSettings.passengerUnlockActive) {
            ask()
            return
        }
        CarToasts.show(this, ctx.getString(R.string.drive_lock_parked_only), androidx.car.app.CarToast.LENGTH_SHORT)
    }

    /** The passenger held the button on the car screen. */
    internal fun passengerHeld() {
        if (!CarSettings.passengerUnlockActive) return
        // Logged on purpose: a record that someone confirmed they were a passenger.
        GearslipLog.i("driving lock: passenger unlocked typing and parked-only taps for ${UNLOCK_MS / 60_000} min")
        unlockFlow.value = SystemClock.elapsedRealtime() + UNLOCK_MS
        expiry?.cancel()
        expiry = scope.launch {
            delay(UNLOCK_MS)
            GearslipLog.i("driving lock: passenger unlock ran out")
            unlockFlow.value = null
        }
    }

    /** The phone's notification action. */
    internal fun phoneConfirmed() {
        if (!phoneWaitFlow.value) return
        stopAskingPhone()
        DrivingState.confirmParked()
    }

    /** Whether the phone can show the question at all. */
    internal fun phoneCanAsk(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    /** Asks on the phone whether the car is parked. The phone has to be unlocked to answer. */
    internal fun askPhone() {
        val ctx = context ?: return
        // Nothing would show on the phone, so there's no answer to wait for.
        if (!phoneCanAsk(ctx)) return
        val manager = ctx.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.drive_lock_channel_name), NotificationManager.IMPORTANCE_HIGH),
        )
        val intent = Intent(ctx, ParkedReceiver::class.java).setAction(ACTION_UNLOCK)
        val pending = PendingIntent.getBroadcast(ctx, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val action = Notification.Action.Builder(
            Icon.createWithResource(ctx, android.R.drawable.ic_lock_idle_lock),
            ctx.getString(R.string.drive_lock_im_parked),
            pending,
        ).setAuthenticationRequired(true).build()
        val notification = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(ctx.getString(R.string.drive_lock_ask_title))
            .setContentText(ctx.getString(R.string.drive_lock_ask_body))
            .setCategory(Notification.CATEGORY_STATUS)
            .setTimeoutAfter(PHONE_WAIT_MS)
            .setAutoCancel(true)
            .addAction(action)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
            .onFailure { GearslipLog.w("driving lock: could not post the phone confirmation: ${it.message}") }
        GearslipLog.i("driving lock: asked on the phone whether the car is parked")
        phoneWaitFlow.value = true
        phoneWait?.cancel()
        phoneWait = scope.launch {
            delay(PHONE_WAIT_MS)
            phoneWaitFlow.value = false
        }
    }

    /**
     * Whether the passenger sits on the right, judged from the country the phone is in: right
     * for traffic that drives on the right, as in the US. Left where traffic drives on the left.
     */
    internal fun passengerOnRight(context: Context): Boolean {
        val tm = context.getSystemService(TelephonyManager::class.java)
        val country = (tm?.networkCountryIso?.takeIf { it.isNotBlank() } ?: tm?.simCountryIso?.takeIf { it.isNotBlank() }
            ?: Locale.getDefault().country).uppercase(Locale.ROOT)
        return country !in LEFT_TRAFFIC
    }

    private val LEFT_TRAFFIC = setOf(
        "AG", "AI", "AU", "BB", "BD", "BM", "BN", "BS", "BT", "BW", "CY", "DM", "FJ", "FK", "GB", "GD",
        "GG", "GY", "HK", "ID", "IE", "IM", "IN", "JE", "JM", "JP", "KE", "KN", "KY", "LC", "LK", "LS",
        "MO", "MT", "MU", "MV", "MW", "MY", "MZ", "NA", "NP", "NZ", "PG", "PK", "SB", "SC", "SG", "SR",
        "SZ", "TC", "TH", "TL", "TO", "TT", "TZ", "UG", "VC", "VG", "VI", "WS", "ZA", "ZM", "ZW",
    )

    /** [blocked], watched: recomposes when the car starts or stops, or an unlock comes or goes. */
    @Composable
    fun rememberBlocked(tier: Tier, restriction: DrivingState.Restriction? = null): Boolean {
        val state by DrivingState.state.collectAsState()
        val unlock by unlockFlow.collectAsState()
        return blocked(state, unlock, tier, restriction)
    }
}

/** Takes the phone notification's I'm parked tap. Android has the phone unlocked before it fires. */
class ParkedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DrivingLock.ACTION_UNLOCK) DrivingLock.phoneConfirmed()
    }
}

/**
 * Covers a screen the driving lock holds back. The screen keeps running underneath, so nothing
 * is lost. [onBack] adds a button back to the app grid.
 */
@Composable
fun DrivingLockCover(
    tier: DrivingLock.Tier,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.drive_lock_title),
    onBack: (() -> Unit)? = null,
) {
    val passengerUnlock by CarSettings.passengerUnlock.collectAsState()
    val experimental by CarSettings.experimentalFeaturesEnabled.collectAsState()
    val canUnlock = passengerUnlock && experimental && tier == DrivingLock.Tier.PASSENGER
    val unsure = DrivingState.state.collectAsState().value.canConfirmParked
    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            // Swallows taps, so nothing underneath can be reached.
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 560.dp).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (unsure) stringResource(R.string.drive_lock_unsure) else title,
                style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
            )
            Text(
                when {
                    unsure -> parkedQuestion()
                    tier == DrivingLock.Tier.VIDEO -> stringResource(R.string.drive_lock_body_video)
                    else -> stringResource(R.string.drive_lock_body)
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 12.dp)) {
                if (onBack != null) {
                    GsButton(onBack, Modifier.height(56.dp), tone = GsTone.Tonal) {
                        Text(stringResource(R.string.drive_lock_back), style = MaterialTheme.typography.titleMedium)
                    }
                }
                if (unsure) ParkedButton()
                if (canUnlock) {
                    GsButton({ DrivingLock.ask() }, Modifier.height(56.dp), tone = GsTone.Outline) {
                        Text(stringResource(R.string.drive_lock_passenger), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

/** What the cover says when nothing tells whether the car moves: what to tap, or what would fix it. */
@Composable
private fun parkedQuestion(): String {
    val context = LocalContext.current
    val waiting by DrivingLock.waitingForPhone.collectAsState()
    return when {
        waiting -> stringResource(R.string.drive_lock_tap_phone)
        !DrivingLock.phoneCanAsk(context) -> stringResource(R.string.drive_lock_no_notifications)
        !app.seb3thehacker.gearslip.notify.CarMotion.permitted(context) -> stringResource(R.string.drive_lock_no_location)
        else -> stringResource(R.string.drive_lock_no_speed)
    }
}

/** Sends the question to the phone. Gone while the phone asks. */
@Composable
private fun ParkedButton() {
    val waiting by DrivingLock.waitingForPhone.collectAsState()
    if (waiting) return
    GsButton(DrivingLock::askPhone, Modifier.height(56.dp), tone = GsTone.Outline) {
        Text(stringResource(R.string.drive_lock_im_parked), style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * Asks the passenger to hold a button on their side of the screen: easy from the passenger seat,
 * awkward from behind the wheel.
 */
@Composable
fun PassengerPromptHost() {
    val open by DrivingLock.prompt.collectAsState()
    if (open) PassengerPrompt(DrivingLock::closePrompt)
}

@Composable
private fun PassengerPrompt(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val onRight = remember { DrivingLock.passengerOnRight(context) }
    val blocked = DrivingLock.rememberBlocked(DrivingLock.Tier.PASSENGER)
    val dismiss by rememberUpdatedState(onDismiss)
    // Unlocked, or the car stopped: the prompt has done its job.
    LaunchedEffect(blocked) {
        if (!blocked) dismiss()
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(remember { MutableInteractionSource() }, indication = null) { onDismiss() },
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .align(if (onRight) Alignment.CenterEnd else Alignment.CenterStart)
                .fillMaxHeight(0.8f)
                .widthIn(max = 420.dp)
                .padding(16.dp)
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Column(
                Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.drive_lock_prompt_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Text(stringResource(R.string.drive_lock_prompt_body), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                HoldButton(stringResource(R.string.drive_lock_hold), DrivingLock::passengerHeld)
                GsButton(onDismiss, Modifier.height(56.dp), tone = GsTone.Tonal) {
                    Text(stringResource(R.string.drive_lock_cancel), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/** A button that fills as it's held, and fires once full. Letting go early empties it. */
@Composable
private fun HoldButton(label: String, onDone: () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onDone)
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val start = SystemClock.elapsedRealtime()
                    val fill = scope.launch {
                        while (progress < 1f) {
                            progress = ((SystemClock.elapsedRealtime() - start) / DrivingLock.HOLD_MS.toFloat()).coerceAtMost(1f)
                            delay(16)
                        }
                        done()
                    }
                    tryAwaitRelease()
                    if (progress < 1f) {
                        fill.cancel()
                        progress = 0f
                    }
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .fillMaxWidth(progress)
                .background(MaterialTheme.colorScheme.primary),
        )
        Text(
            label,
            style = MaterialTheme.typography.titleLarge,
            color = if (progress > 0.5f) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

/** Stands where the keyboard would: typing is off while the car moves. */
@Composable
fun KeyboardLockedBar(modifier: Modifier = Modifier, onDismiss: (() -> Unit)? = null) {
    val passengerUnlock by CarSettings.passengerUnlock.collectAsState()
    val experimental by CarSettings.experimentalFeaturesEnabled.collectAsState()
    val unsure = DrivingState.state.collectAsState().value.canConfirmParked
    val waiting by DrivingLock.waitingForPhone.collectAsState()
    val context = LocalContext.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(
                    when {
                        unsure && waiting -> R.string.drive_lock_tap_phone
                        unsure && !DrivingLock.phoneCanAsk(context) -> R.string.drive_lock_no_notifications
                        unsure -> R.string.drive_lock_unsure
                        else -> R.string.drive_lock_keyboard
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (unsure) ParkedButton()
            if (passengerUnlock && experimental) {
                GsButton({ DrivingLock.ask() }, Modifier.height(56.dp), tone = GsTone.Outline) {
                    Text(stringResource(R.string.drive_lock_passenger), style = MaterialTheme.typography.titleMedium)
                }
            }
            if (onDismiss != null) {
                GsButton(onDismiss, Modifier.height(56.dp), tone = GsTone.Tonal) {
                    Text(stringResource(R.string.drive_lock_close), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/**
 * An app screen with the driving lock over it while moving. The app keeps running underneath,
 * so it's where it was once the car parks.
 */
@Composable
fun DrivingLockedApp(id: String, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val navigator = LocalCarNavigator.current
    val tier = remember(id) { DrivingLock.tierFor(context, id) }
    Box(Modifier.fillMaxSize()) {
        content()
        if (tier != null && DrivingLock.rememberBlocked(tier, DrivingState.Restriction.VIDEO)) {
            DrivingLockCover(tier, onBack = {
                navigator.home()
                navigator.apps()
            })
        }
    }
}
