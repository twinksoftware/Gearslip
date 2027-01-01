package app.seb3thehacker.gearslip.car

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.car.theme.GsButton
import app.seb3thehacker.gearslip.car.theme.GsIconButton
import app.seb3thehacker.gearslip.car.theme.GsTone
import app.seb3thehacker.gearslip.notify.CarNotification
import app.seb3thehacker.gearslip.notify.CarNotifications
import kotlinx.coroutines.delay

/*
 * A new message on the car screen: a card at the top right, over the player beside the map on
 * Home, so the road stays in view. It offers two things - hear it, or answer it by voice - and
 * shows [VoiceReply]'s progress once either starts. A bar along its bottom empties as the card
 * runs out of time, whatever it's waiting to do: go away, or send.
 */

/** How long a new message stays up on its own. */
private const val POPUP_MS = 6_000L

private val ACTION_PADDING = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp, vertical = 14.dp)

/** When [this] popup goes away on its own. */
private fun CarNotification.until() = shownAt + POPUP_MS

/**
 * Times the popup out. Each new message in the same chat starts the clock again. A voice reply
 * covers the card while it runs; if the popup's time ran out meanwhile, it goes when the reply ends.
 */
@Composable
internal fun PopupTimer() {
    val popup by CarNotifications.popup.collectAsState()
    val voice by VoiceReply.state.collectAsState()
    val n = popup ?: return
    val busy = voice.phase != VoiceReply.Phase.IDLE
    LaunchedEffect(n.id, n.shownAt, busy) {
        if (busy) return@LaunchedEffect
        delay((n.until() - SystemClock.uptimeMillis()).coerceAtLeast(0L))
        CarNotifications.dismissPopup(n.id)
    }
}

@Composable
internal fun ReadGlyph(modifier: Modifier = Modifier) =
    Icon(ImageVector.vectorResource(R.drawable.volume_up_24), null, modifier)

@Composable
internal fun ReplyGlyph(modifier: Modifier = Modifier) =
    Icon(ImageVector.vectorResource(R.drawable.voice_selection_24), null, modifier)

/** "Alex", or "Alex · 3 new" when a burst of messages from one chat has been merged. */
@Composable
private fun CarNotification.heading(): String {
    val who = title.ifBlank { appLabel }
    return if (burst > 1) pluralStringResource(R.plurals.msg_burst, burst, who, burst) else who
}

/** The card. It shows the voice reply too, wherever that was started from. */
@Composable
fun NotificationPopup(showNew: Boolean, modifier: Modifier = Modifier) {
    val popup by CarNotifications.popup.collectAsState()
    val voice by VoiceReply.state.collectAsState()
    val target = voice.target
    if (voice.phase != VoiceReply.Phase.IDLE && target != null) {
        PopupCard(voice.until, voice.span, modifier, held = voice.held) { VoiceReplyBody(voice, target) }
        return
    }
    val n = popup?.takeIf { showNew } ?: return
    PopupCard(n.until(), POPUP_MS, modifier) { MessageBody(n) }
}

/** Narrower than this, buttons beside the message would squeeze it to nothing. */
private val ONE_ROW_WIDTH = 640.dp

/**
 * Who wrote and what they wrote, with the buttons beside them when the card has the width for
 * both, and on a row of their own underneath when the turn card leaves it only part of the screen.
 */
@Composable
private fun MessageBody(n: CarNotification) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val oneRow = maxWidth >= ONE_ROW_WIDTH
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                NotificationIcon(n, size = 64.dp)
                Column(Modifier.weight(1f)) {
                    // Both in the nav card's title type: the sender stands out by weight and colour,
                    // and the message, which is the thing to read, is no smaller than the name.
                    Text(n.heading(), style = ChromeType.title, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(n.shownText(), style = ChromeType.title.copy(fontWeight = FontWeight.Normal), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (oneRow) MessageActions(n)
                GsIconButton(Icons.Filled.Close, stringResource(R.string.msg_dismiss), { CarNotifications.dismissPopup(n.id) }, size = 52.dp, iconSize = 26.dp)
            }
            if (!oneRow) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { MessageActions(n, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun MessageActions(n: CarNotification, modifier: Modifier = Modifier) {
    GsButton(onClick = { VoiceReply.read(n) }, modifier = modifier, tone = GsTone.Neutral, contentPadding = ACTION_PADDING) {
        ReadGlyph(Modifier.size(26.dp))
        Text(stringResource(R.string.msg_read), Modifier.padding(start = 8.dp), style = ChromeType.body.copy(fontWeight = FontWeight.SemiBold))
    }
    if (n.reply != null) {
        GsButton(onClick = { VoiceReply.reply(n) }, modifier = modifier, contentPadding = ACTION_PADDING) {
            ReplyGlyph(Modifier.size(26.dp))
            Text(stringResource(R.string.crumb_reply), Modifier.padding(start = 8.dp), style = ChromeType.body.copy(fontWeight = FontWeight.SemiBold))
        }
    }
}

/**
 * A message card: [TopCard] around [content]. When [until] is set, a thin line along the bottom
 * edge empties over [span] ms, so the driver sees at a glance how long is left before the card
 * acts. A [held] countdown shows its line standing still.
 */
@Composable
private fun PopupCard(until: Long, span: Long, modifier: Modifier, held: Float = 0f, content: @Composable () -> Unit) {
    TopCard(modifier) {
        Column {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content()
            }
            if (until > 0L && span > 0L) {
                val left by rememberTimeLeft(until, span)
                SlimBar(left)
            } else if (held > 0f) {
                SlimBar(held)
            }
        }
    }
}

/**
 * The frame for anything that drops in at the top of the car screen, messages and map apps'
 * alerts alike: a strip between the app's cards and the far edge, in the same surface and corners
 * as the nav card so the two read as one set.
 */
@Composable
internal fun TopCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    // Beside the app's cards, wherever they landed: the turn card changes width with its road and
    // can sit at either edge, so this follows where they are instead of keeping a fixed gap.
    // Only on Home: the map stays composed under every other screen, with its cards out of sight.
    val onMap = LocalCarNavigator.current.current == CarScreen.Home
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val start = if (onMap) with(density) { CardsCover.startPx().toDp() } else 0.dp
        val end = if (onMap) with(density) { (widthPx - CardsCover.endPx(widthPx)).toDp() } else 0.dp
        // Each side keeps the 12 dp the cards' own padding leaves, so the edges line up.
        ChromeSurface(
            Modifier.fillMaxWidth().padding(start = if (start > 0.dp) start else 12.dp, end = if (end > 0.dp) end else 12.dp, top = 12.dp),
            content = content,
        )
    }
}

/** The countdown: a plain 6 dp line, flat against the card's bottom edge. */
@Composable
internal fun SlimBar(fraction: Float) {
    Box(Modifier.fillMaxWidth().height(6.dp).background(MaterialTheme.colorScheme.secondaryContainer)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
    }
}

/** The share of [span] still to go before [until], updated every frame so the bar moves smoothly. */
@Composable
private fun rememberTimeLeft(until: Long, span: Long) = produceState(fractionLeft(until, span), until, span) {
    // The state outlives a change of deadline, so start from the new one rather than the old value.
    value = fractionLeft(until, span)
    while (value > 0f) {
        withFrameMillis { value = fractionLeft(until, span) }
    }
}

private fun fractionLeft(until: Long, span: Long): Float =
    ((until - SystemClock.uptimeMillis()).toFloat() / span).coerceIn(0f, 1f)

/** Each step of a voice reply, with the buttons that fit it. */
@Composable
private fun VoiceReplyBody(s: VoiceReply.State, n: CarNotification) {
    val navigator = LocalCarNavigator.current
    val who = n.title.ifBlank { n.appLabel }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when (s.phase) {
            VoiceReply.Phase.OFFERING, VoiceReply.Phase.ASKING, VoiceReply.Phase.LISTENING -> ListeningDot()
            VoiceReply.Phase.SENT -> Icon(Icons.Filled.Check, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            else -> NotificationIcon(n, size = 44.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(voiceHeading(s, who), style = ChromeType.title, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            voiceDetail(s, n.shownText())?.let {
                Text(it, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (s.phase == VoiceReply.Phase.CONFIRMING) {
        Text(stringResource(if (s.autoSend) R.string.msg_say_auto else R.string.msg_say_ask), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    if ((s.phase == VoiceReply.Phase.READ || s.phase == VoiceReply.Phase.OFFERING) && n.reply != null) {
        QuickReplies(n)
    }
    Row(Modifier.widthIn(max = 560.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val wide = Modifier.weight(1f)
        when (s.phase) {
            VoiceReply.Phase.READING, VoiceReply.Phase.READ -> {
                GsButton(onClick = VoiceReply::cancel, tone = GsTone.Neutral, modifier = wide) {
                    Text(if (s.phase == VoiceReply.Phase.READING) stringResource(R.string.msg_stop) else stringResource(R.string.close))
                }
                if (n.reply != null) {
                    GsButton(onClick = { VoiceReply.reply(n, readFirst = false) }, modifier = wide) {
                        ReplyGlyph(Modifier.size(20.dp))
                        Text(stringResource(R.string.crumb_reply), Modifier.padding(start = 8.dp))
                    }
                }
            }
            VoiceReply.Phase.OFFERING -> {
                GsButton(onClick = VoiceReply::cancel, tone = GsTone.Neutral, modifier = wide) { Text(stringResource(R.string.msg_no)) }
                GsButton(onClick = { VoiceReply.reply(n, readFirst = false) }, modifier = wide) {
                    ReplyGlyph(Modifier.size(20.dp))
                    Text(stringResource(R.string.crumb_reply), Modifier.padding(start = 8.dp))
                }
            }
            VoiceReply.Phase.ASKING, VoiceReply.Phase.LISTENING ->
                GsButton(onClick = VoiceReply::cancel, tone = GsTone.Neutral, modifier = wide) { Text(stringResource(R.string.cancel)) }
            VoiceReply.Phase.CONFIRMING -> {
                GsButton(onClick = VoiceReply::cancel, tone = GsTone.Neutral, modifier = wide) { Text(stringResource(R.string.cancel)) }
                GsButton(onClick = VoiceReply::change, tone = GsTone.Neutral, modifier = wide) { Text(stringResource(R.string.msg_change)) }
                GsButton(onClick = VoiceReply::sendNow, modifier = wide) { Text(stringResource(if (s.autoSend) R.string.msg_send_now else R.string.msg_send)) }
            }
            VoiceReply.Phase.ERROR -> {
                GsButton(onClick = VoiceReply::cancel, tone = GsTone.Neutral, modifier = wide) { Text(stringResource(R.string.close)) }
                if (n.reply != null) {
                    GsButton(onClick = { VoiceReply.reply(n, readFirst = false) }, tone = GsTone.Tonal, modifier = wide) { Text(stringResource(R.string.update_try_again)) }
                    GsButton(
                        onClick = { VoiceReply.cancel(); navigator.notifications(replyTo = n.key) },
                        tone = GsTone.Neutral, modifier = wide,
                    ) { Text(stringResource(R.string.msg_type)) }
                }
            }
            VoiceReply.Phase.SENT, VoiceReply.Phase.IDLE -> Unit
        }
    }
}

@Composable
private fun voiceHeading(s: VoiceReply.State, who: String): String = when (s.phase) {
    VoiceReply.Phase.READING, VoiceReply.Phase.READ -> who
    VoiceReply.Phase.OFFERING, VoiceReply.Phase.ASKING -> stringResource(R.string.msg_reply_to, who)
    VoiceReply.Phase.LISTENING -> stringResource(R.string.msg_listening)
    VoiceReply.Phase.CONFIRMING -> stringResource(if (s.autoSend) R.string.msg_sending_to else R.string.msg_send_to, who)
    VoiceReply.Phase.SENT -> stringResource(R.string.msg_sent_to, who)
    VoiceReply.Phase.ERROR -> stringResource(R.string.msg_reply_failed)
    VoiceReply.Phase.IDLE -> ""
}

private fun voiceDetail(s: VoiceReply.State, message: String): String? = when (s.phase) {
    VoiceReply.Phase.READING, VoiceReply.Phase.READ -> message
    VoiceReply.Phase.OFFERING -> s.heard.ifBlank { "Do you want to reply? Say yes or no." }
    VoiceReply.Phase.ASKING -> "Get ready to say your reply."
    VoiceReply.Phase.LISTENING -> s.heard.ifBlank { "Say your reply" }
    VoiceReply.Phase.CONFIRMING, VoiceReply.Phase.SENT -> "“${s.heard}”"
    VoiceReply.Phase.ERROR -> s.error
    VoiceReply.Phase.IDLE -> null
}

/** Ready-made answers, one tap each: sent at once, with no voice. */
@Composable
internal fun QuickReplies(n: CarNotification, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VoiceReply.quickReplies().forEach { text ->
            GsButton(onClick = { VoiceReply.quickReply(n, text) }, tone = GsTone.Neutral) {
                Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ListeningDot(modifier: Modifier = Modifier) {
    Box(
        modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        MicGlyph(Modifier.size(24.dp))
    }
}
