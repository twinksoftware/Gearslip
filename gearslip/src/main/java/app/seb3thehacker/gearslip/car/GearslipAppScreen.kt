package app.seb3thehacker.gearslip.car

import android.content.ComponentName
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.car.theme.GsButton
import app.seb3thehacker.gearslip.car.theme.GsColors
import app.seb3thehacker.gearslip.car.theme.GsIconBox
import app.seb3thehacker.gearslip.car.theme.GsTone
import app.seb3thehacker.gearslip.host.GearslipAppSession
import app.seb3thehacker.gearslip.host.GearslipScreen

/** A Gearslip app's id on the launcher and the trail: this prefix and its service's component. */
internal const val GEARSLIP_APP_PREFIX = "gsapp:"

/**
 * An app that speaks the Gearslip app protocol, drawn from the screens it describes. The app is
 * bound while this is on screen and let go when the driver leaves, as docs/BUILDING_APPS.md says.
 */
@Composable
fun GearslipAppScreen(component: ComponentName, label: String) {
    val context = LocalContext.current
    val navigator = LocalCarNavigator.current
    // A fresh session each time the screen opens; [GearslipAppSession.stop] can't be undone.
    val session = remember(component) { GearslipAppSession(context, component) }
    DisposableEffect(session) {
        session.start()
        onDispose { session.stop() }
    }
    val state by session.state.collectAsState()
    val screen by session.screen.collectAsState()
    val asked by session.textRequest.collectAsState()
    LaunchedEffect(state) { if (state == GearslipAppSession.State.Finished) navigator.back() }

    // The field being typed into: one the app asked for, or an input row the driver tapped.
    var typing by remember { mutableStateOf<GearslipAppSession.TextRequest?>(null) }
    LaunchedEffect(asked) { asked?.let { typing = it } }
    fun closeKeyboard() {
        typing = null
        session.closeKeyboard()
    }
    // A tapped field's keyboard goes when the app moves to a screen without that field. One the
    // app asked for through requestTextInput stays until the driver closes it.
    LaunchedEffect(screen) {
        val field = typing ?: return@LaunchedEffect
        if (field != asked && screen?.items?.none { it.input && it.id == field.fieldId } == true) closeKeyboard()
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).padding(start = 24.dp, end = 24.dp, top = 16.dp)) {
            val shown = screen
            ScreenHeader(shown?.title?.ifEmpty { null } ?: label) {
                if (shown != null && shown.type != GearslipScreen.Type.PANE && shown.type != GearslipScreen.Type.MESSAGE) {
                    shown.actions.forEach { AppAction(it, compact = true) { session.action(it.id) } }
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxSize()) {
                when {
                    state is GearslipAppSession.State.Failed ->
                        Problem((state as GearslipAppSession.State.Failed).reason, label)
                    shown == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    else -> AppContent(shown, session::action) { item ->
                        typing = GearslipAppSession.TextRequest(item.id, item.title, item.value)
                    }
                }
            }
        }
        typing?.let { field ->
            var text by remember(field) { mutableStateOf(field.text) }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchField(text, field.prompt, Modifier.weight(1f), onClear = {
                    text = ""
                    session.textInput(field.fieldId, "")
                }, searchIcon = false)
            }
            CarKeyboard(
                text = text,
                onTextChange = {
                    text = it.take(GearslipScreen.MAX_VALUE)
                    session.textInput(field.fieldId, text)
                },
                onSubmit = ::closeKeyboard,
                submitIcon = false,
                submitImage = Icons.Filled.Check,
                onDismiss = ::closeKeyboard,
            )
        }
    }
}

@Composable
private fun AppContent(
    screen: GearslipScreen,
    onAction: (String) -> Unit,
    onInput: (GearslipScreen.Item) -> Unit,
) {
    fun tap(item: GearslipScreen.Item) = if (item.input) onInput(item) else onAction(item.id)
    when (screen.type) {
        GearslipScreen.Type.LIST -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
            items(screen.items, key = { it.id }) { item ->
                AppRow(item, item.value) { tap(item) }
            }
        }
        GearslipScreen.Type.GRID -> LazyVerticalGrid(
            columns = GridCells.Adaptive(120.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(screen.items, key = { it.id }) { item -> AppTile(item) { tap(item) } }
        }
        GearslipScreen.Type.PANE -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) {
                screen.items.forEach { item -> AppRow(item, item.value, large = true) { tap(item) } }
            }
            if (screen.actions.isNotEmpty()) {
                Column(Modifier.widthIn(min = 160.dp, max = 240.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    screen.actions.forEach { AppAction(it, Modifier.fillMaxWidth()) { onAction(it.id) } }
                }
            }
        }
        GearslipScreen.Type.MESSAGE -> Column(
            Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) {
            Text(screen.text, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, maxLines = 6, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                screen.actions.forEach { AppAction(it) { onAction(it.id) } }
            }
        }
    }
}

/** One row, drawn like a templated app's list row. An input row shows its text, or its subtitle as a hint. */
@Composable
private fun AppRow(item: GearslipScreen.Item, value: String?, large: Boolean = false, onClick: () -> Unit) {
    val clickable = item.enabled
    Row(
        Modifier
            .fillMaxWidth()
            .let { if (clickable) it.clickable(onClick = onClick) else it.alpha(0.5f) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item.icon?.vector()?.let {
            Icon(it, contentDescription = null, Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(item.title, style = ChromeType.title, maxLines = if (large) 2 else 1, overflow = TextOverflow.Ellipsis)
            val second = if (item.input) value?.ifEmpty { null } ?: item.subtitle else item.subtitle
            if (second.isNotEmpty()) {
                Text(
                    second,
                    style = ChromeType.body,
                    color = if (item.input && !value.isNullOrEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (large) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AppTile(item: GearslipScreen.Item, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    GsIconBox(
        onClick = onClick,
        modifier = Modifier.height(120.dp),
        colors = GsColors(scheme.surfaceVariant, scheme.onSurfaceVariant),
        enabled = item.enabled,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(
            Modifier.fillMaxSize().padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            item.icon?.vector()?.let {
                Icon(it, contentDescription = null, Modifier.size(44.dp))
                Spacer(Modifier.height(8.dp))
            }
            Text(item.title, style = ChromeType.label, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.subtitle.isNotEmpty()) {
                Text(item.subtitle, style = ChromeType.label, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** An app's action: filled when it's the primary one. [compact] is the header's size. */
@Composable
private fun AppAction(action: GearslipScreen.Action, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    GsButton(
        onClick = onClick,
        modifier = modifier,
        tone = if (action.primary) GsTone.Primary else GsTone.Neutral,
        contentPadding = if (compact) PaddingValues(horizontal = 16.dp, vertical = 8.dp) else PaddingValues(horizontal = 24.dp, vertical = 14.dp),
    ) {
        action.icon?.vector()?.let {
            Icon(it, contentDescription = null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(action.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Why the app isn't on screen, with a way back. */
@Composable
private fun Problem(reason: GearslipAppSession.Reason, label: String) {
    val navigator = LocalCarNavigator.current
    val text = when (reason) {
        GearslipAppSession.Reason.NO_SERVICE -> stringResource(R.string.gsapp_no_service, label)
        GearslipAppSession.Reason.NEWER_VERSION -> stringResource(R.string.gsapp_newer, label)
        GearslipAppSession.Reason.CRASHED -> stringResource(R.string.gsapp_crashed, label)
        GearslipAppSession.Reason.NOT_ANSWERING -> stringResource(R.string.gsapp_not_answering, label)
        GearslipAppSession.Reason.BAD_SCREEN -> stringResource(R.string.gsapp_bad_screen, label)
    }
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        Icon(Icons.Filled.Warning, contentDescription = null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        GsButton(onClick = navigator::back, tone = GsTone.Neutral) { Text(stringResource(R.string.back)) }
    }
}

private fun GearslipScreen.Glyph.vector(): ImageVector = when (this) {
    GearslipScreen.Glyph.PLAY -> Icons.Filled.PlayArrow
    GearslipScreen.Glyph.PAUSE -> MediaIcons.Pause
    GearslipScreen.Glyph.NEXT -> MediaIcons.Next
    GearslipScreen.Glyph.PREVIOUS -> MediaIcons.Previous
    GearslipScreen.Glyph.SEARCH -> Icons.Filled.Search
    GearslipScreen.Glyph.SETTINGS -> Icons.Filled.Settings
    GearslipScreen.Glyph.HOME -> Icons.Filled.Home
    GearslipScreen.Glyph.APPS -> MediaIcons.Apps
    GearslipScreen.Glyph.NOTIFICATIONS -> Icons.Filled.Notifications
    GearslipScreen.Glyph.INFO -> Icons.Filled.Info
    GearslipScreen.Glyph.SHARE -> Icons.Filled.Share
    GearslipScreen.Glyph.PLACE -> Icons.Filled.Place
    GearslipScreen.Glyph.FAVORITE -> Icons.Filled.Favorite
    GearslipScreen.Glyph.ADD -> Icons.Filled.Add
    GearslipScreen.Glyph.REMOVE -> MediaIcons.Remove
    GearslipScreen.Glyph.REFRESH -> Icons.Filled.Refresh
    GearslipScreen.Glyph.CHECK -> Icons.Filled.Check
    GearslipScreen.Glyph.ERROR -> Icons.Filled.Warning
}
