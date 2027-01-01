package app.seb3thehacker.gearslip.car

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * -1 for a turn to the left, 1 to the right, 0 for anything that isn't a real turn: straight on,
 * a slight turn, keeping to one side at a fork, a merge, a roundabout, or arriving. Read from the
 * same angle the turn card's arrow uses; only a turn of 90 degrees or more counts.
 */
internal fun turnSide(type: Int?): Int {
    val angle = turnAngle(type ?: return 0) ?: return 0
    return when {
        angle <= -90f -> -1
        angle >= 90f -> 1
        else -> 0
    }
}

/** Which side glows and how brightly, 0 to 1: brighter in steps as the turn comes closer. */
private fun turnCue(): Pair<Int, Float>? {
    val turn = NavTurn.current(routeOnly = true) ?: return null
    if (turn.rerouting) return null
    val side = turnSide(turn.step.maneuver?.type)
    if (side == 0) return null
    val meters = turn.distance?.let(NavTurn::toMeters)
    val strength = when {
        (turn.seconds != null && turn.seconds <= NOW_SECONDS) || (meters != null && meters <= NOW_METERS) -> 0.7f
        meters != null && meters <= NEAR_METERS -> 0.55f
        meters != null && meters <= SOON_METERS -> 0.4f
        else -> 0f
    }
    return side to strength
}

/**
 * The edge of the car screen on the turn's side glows as the turn comes up, so the corner of the
 * eye knows which way without reading the card. Steady, never flashing: it steps brighter at
 * 400 m, 200 m and the turn itself, fading between steps, and the screen only changes during
 * those fades, so it costs the video next to nothing.
 */
@Composable
internal fun TurnGlowOverlay() {
    val on by CarSettings.turnGlow.collectAsState()
    val experimental by CarSettings.experimentalFeaturesEnabled.collectAsState()
    if (!on || !experimental) return
    val cue by produceState<Pair<Int, Float>?>(null) {
        while (true) {
            value = runCatching { turnCue() }.getOrNull()
            delay(POLL_MS)
        }
    }
    val strength by animateFloatAsState(cue?.second ?: 0f, tween(FADE_MS), label = "turn glow")
    // Kept through the fade out, so a glow that ends doesn't jump to the other side as it goes.
    val side = remember { mutableIntStateOf(1) }
    cue?.first?.let { side.intValue = it }
    if (strength <= 0.01f) return
    val color = MaterialTheme.colorScheme.primary
    Box(
        Modifier.fillMaxSize().drawBehind {
            val width = GLOW_WIDTH.toPx()
            val left = side.intValue < 0
            val x = if (left) 0f else size.width - width
            val lit = color.copy(alpha = strength)
            drawRect(
                Brush.horizontalGradient(
                    // Solid along the edge before it fades, so it reads from the corner of the eye.
                    *if (left) arrayOf(0f to lit, SOLID to lit, 1f to Color.Transparent)
                    else arrayOf(0f to Color.Transparent, 1f - SOLID to lit, 1f to lit),
                    startX = x,
                    endX = x + width,
                ),
                topLeft = Offset(x, 0f),
                size = Size(width, size.height),
            )
        },
    )
}

private val GLOW_WIDTH = 72.dp
private const val SOLID = 0.15f
private const val POLL_MS = 500L
private const val FADE_MS = 600
private const val SOON_METERS = 400
private const val NEAR_METERS = 200
private const val NOW_METERS = 80
private const val NOW_SECONDS = 10L
