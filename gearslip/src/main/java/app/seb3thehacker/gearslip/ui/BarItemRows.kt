package app.seb3thehacker.gearslip.ui

import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.car.BarItem
import app.seb3thehacker.gearslip.car.BarItems
import app.seb3thehacker.gearslip.car.CarSettings
import app.seb3thehacker.gearslip.car.NavBarPosition

/** Whether other apps may put cards in the nav bar, then everything it can show, ranked and switched. */
@Composable
internal fun BarItemRows() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { BarItems.load(context) }
    val cardsOn by BarItems.cardsOn.collectAsState()
    val items by BarItems.items.collectAsState()

    SettingsRow(
        stringResource(R.string.car_app_cards),
        Modifier.toggleable(cardsOn, role = Role.Switch) { BarItems.setCardsOn(context, it) },
        subtitle = stringResource(R.string.car_app_cards_note),
        trailing = { Switch(checked = cardsOn, onCheckedChange = null) },
    )
    SettingsDivider()
    SettingsRow(stringResource(R.string.bar_items), subtitle = stringResource(R.string.bar_items_note))
    // An uninstalled app keeps its place in case it comes back, but not its row.
    val names = remember(items) { items.associate { item -> item.key to BarItems.packageOf(item.key)?.let { appName(context, it) } } }
    val shown = items.filter {
        when (it.key) {
            BarItems.TURN, BarItems.MUSIC -> true
            BarItems.CONTACTS -> false
            BarItems.OTHERS -> cardsOn
            else -> cardsOn && names[it.key] != null
        }
    }
    shown.forEachIndexed { i, item ->
        BarItemRow(item, names[item.key], above = shown.getOrNull(i - 1), below = shown.getOrNull(i + 1))
    }
    // Always beside the clock, so it has a switch and no arrows.
    items.find { it.key == BarItems.CONTACTS }?.let { BarItemRow(it, null, above = null, below = null, ranked = false) }
}

@Composable
private fun BarItemRow(item: BarItem, appName: String?, above: BarItem?, below: BarItem?, ranked: Boolean = true) {
    val context = LocalContext.current
    val position by CarSettings.navBarPosition.collectAsState()
    val title = when (item.key) {
        BarItems.TURN -> stringResource(R.string.bar_item_turn)
        BarItems.MUSIC -> stringResource(R.string.bar_item_music)
        BarItems.OTHERS -> stringResource(R.string.bar_item_others)
        BarItems.CONTACTS -> stringResource(R.string.bar_item_contacts)
        else -> appName.orEmpty()
    }
    val note = when (item.key) {
        BarItems.MUSIC -> stringResource(if (position == NavBarPosition.BOTTOM) R.string.bar_item_music_note else R.string.bar_item_music_note_side)
        BarItems.OTHERS -> stringResource(R.string.bar_item_others_note)
        BarItems.CONTACTS -> stringResource(R.string.bar_item_contacts_note)
        else -> null
    }
    SettingsRow(
        title,
        subtitle = note,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ranked) {
                    IconButton({ above?.let { BarItems.swap(context, item.key, it.key) } }, enabled = above != null) {
                        Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.bar_item_up, title))
                    }
                    IconButton({ below?.let { BarItems.swap(context, item.key, it.key) } }, enabled = below != null) {
                        Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.bar_item_down, title))
                    }
                }
                Switch(
                    checked = item.on,
                    onCheckedChange = { BarItems.setOn(context, item.key, it) },
                    modifier = Modifier.semantics { contentDescription = title },
                )
            }
        },
    )
}

/** The name on [packageName]'s icon, or null when it isn't installed. */
private fun appName(context: Context, packageName: String): String? = runCatching {
    val packages = context.packageManager
    packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0)).toString()
}.getOrNull()
