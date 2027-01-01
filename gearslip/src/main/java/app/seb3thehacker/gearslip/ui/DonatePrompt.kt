package app.seb3thehacker.gearslip.ui

import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.R
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.seb3thehacker.gearslip.GearslipLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/**
 * The donation ask on Home, shown once ever, after a drive that worked. It waits until Gearslip is
 * part of the driver's routine: [ASK_AFTER_DAYS] different days with a real drive, spread over at
 * least [ASK_AFTER_SPAN_DAYS] days. After that, the links stay in Settings, under About.
 */
object DonatePrompt {

    private const val PREFS = "donate_prompt"
    /** When the ask was answered. Earlier builds saved it too, so whoever saw theirs isn't asked again. */
    private const val KEY_LAST = "last_shown"
    private const val KEY_DONATED = "donated"
    private const val KEY_DAYS = "drive_days"
    private const val KEY_FIRST_DAY = "first_day"
    private const val KEY_LAST_DAY = "last_day"
    private const val KEY_READY = "ready"
    /** Earlier builds counted every connection and asked after three; a waiting ask of theirs is dropped. */
    private val OLD_KEYS = listOf("drives", "waiting")

    private const val ASK_AFTER_DAYS = 10
    private const val ASK_AFTER_SPAN_DAYS = 21L
    /** Shorter ones are mostly tests in the driveway, or the car reconnecting. */
    private const val REAL_DRIVE_SECONDS = 10 * 60L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private var loaded = false
    private val flow = MutableStateFlow(false)

    /** True while the ask is waiting for the driver to open Home. */
    fun pending(context: Context): StateFlow<Boolean> {
        if (!loaded) {
            loaded = true
            flow.value = prefs(context).getBoolean(KEY_READY, false)
        }
        return flow
    }

    /** A drive ended cleanly after [seconds] on the car's screen. Asks if it's time. */
    fun onDriveWorked(context: Context, seconds: Long) {
        val p = prefs(context)
        if (seconds < REAL_DRIVE_SECONDS || p.getBoolean(KEY_DONATED, false) || p.getLong(KEY_LAST, 0L) > 0) return
        val today = LocalDate.now()
        val first = p.getString(KEY_FIRST_DAY, null)?.let(LocalDate::parse) ?: today
        val days = p.getInt(KEY_DAYS, 0) + if (p.getString(KEY_LAST_DAY, null) == today.toString()) 0 else 1
        val due = isTime(days, first, today)
        p.edit().apply {
            OLD_KEYS.forEach { remove(it) }
            putInt(KEY_DAYS, days)
            putString(KEY_FIRST_DAY, first.toString())
            putString(KEY_LAST_DAY, today.toString())
            if (due) putBoolean(KEY_READY, true)
        }.apply()
        if (due) {
            loaded = true
            flow.value = true
        }
    }

    /** Whether [days] days with a real drive, the first on [first], are enough to ask [today]. */
    internal fun isTime(days: Int, first: LocalDate, today: LocalDate): Boolean =
        days >= ASK_AFTER_DAYS && !today.isBefore(first.plusDays(ASK_AFTER_SPAN_DAYS))

    /** The driver closed the ask; [donated] if they picked a way to give. */
    fun answer(context: Context, donated: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_READY, false)
            .putLong(KEY_LAST, System.currentTimeMillis())
            .apply { if (donated) putBoolean(KEY_DONATED, true) }
            .apply()
        loaded = true
        flow.value = false
        GearslipLog.i(if (donated) "donate prompt: opened a donation link" else "donate prompt: not now")
    }
}

/** Shows the donation ask over Home when one is waiting and the car isn't connected. */
@Composable
internal fun DonateDialog(live: Boolean) {
    val context = LocalContext.current
    val waiting by remember { DonatePrompt.pending(context) }.collectAsStateWithLifecycle()
    var monero by remember { mutableStateOf(false) }
    if (!waiting || live) return
    if (monero) {
        MoneroDialog { DonatePrompt.answer(context, donated = true) }
        return
    }
    fun give(url: String) {
        DonatePrompt.answer(context, donated = true)
        GearslipLinks.open(context, url)
    }
    AlertDialog(
        onDismissRequest = { DonatePrompt.answer(context, donated = false) },
        icon = { Icon(Icons.Filled.Favorite, contentDescription = null) },
        title = { Text(stringResource(R.string.donate_title)) },
        text = {
            Text(
                stringResource(R.string.donate_body),
            )
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { give(GearslipLinks.BUY_ME_A_COFFEE) }, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.donate_bmac))
                }
                if (GearslipLinks.PAYMENT_LINK.isNotEmpty()) {
                    OutlinedButton(onClick = { give(GearslipLinks.PAYMENT_LINK) }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.donate_card))
                    }
                }
                OutlinedButton(onClick = { monero = true }, Modifier.fillMaxWidth()) {
                    Text("Monero")
                }
                TextButton(onClick = { DonatePrompt.answer(context, donated = false) }, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.worked_not_now))
                }
            }
        },
    )
}
