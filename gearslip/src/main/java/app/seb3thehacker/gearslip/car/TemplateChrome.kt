package app.seb3thehacker.gearslip.car

import app.seb3thehacker.gearslip.host.refresh
import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.car.theme.*
import android.graphics.Rect
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.car.app.navigation.model.Maneuver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.navigation.model.MapTemplate
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.PlaceListNavigationTemplate
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import app.seb3thehacker.gearslip.host.clockTime
import app.seb3thehacker.gearslip.host.color
import app.seb3thehacker.gearslip.host.image
import app.seb3thehacker.gearslip.host.display
import app.seb3thehacker.gearslip.host.remainingTime
import app.seb3thehacker.gearslip.host.text

/**
 * Draws the template an app handed us, over the surface it is drawing its map into.
 *
 * A templated app never draws its own chrome: it describes a screen in the Car App Library's
 * model types and every host renders those to suit its own screen. This is Gearslip's
 * rendering. It is deliberately laid out for a wide, short car display - controls to the
 * right where a hand reaches from the driver's seat, information to the left.
 *
 * Templates split into two kinds. The six map-backed ones here leave room for the app's own
 * drawing and lay chrome around it; everything else fills the screen and is drawn by
 * [ContentTemplate].
 */
@Composable
fun TemplateChrome(template: Template?, modifier: Modifier = Modifier) {
    when (template) {
        null -> Unit
        is NavigationTemplate -> NavigationChrome(template, modifier)
        is MapWithContentTemplate -> MapWithContentChrome(template, modifier)
        is MapTemplate -> MapChrome(template, modifier)
        is PlaceListNavigationTemplate -> PlaceListNavigationChrome(template, modifier)
        is RoutePreviewNavigationTemplate -> RoutePreviewChrome(template, modifier)
        is PlaceListMapTemplate -> PlaceListMapChrome(template, modifier)
        else -> ContentTemplate(template, modifier)
    }
}

/**
 * How much of the surface Gearslip's chrome covers, so the app can keep what matters clear of
 * it. Expressed as the visible rectangle within a [width] x [height] surface.
 *
 * Navigation's cards are measured where they land ([measured], from [ChromeCover]); an app
 * centres its position marker in this rectangle, so a guess puts the marker under the card.
 * A template that isn't map-backed covers the surface completely, and reporting an empty
 * rectangle is how the app is told to stop bothering.
 */
fun visibleAreaFor(template: Template?, width: Int, height: Int, measured: Rect? = null, cardsAtEnd: Boolean = false): Rect = when (template) {
    is NavigationTemplate -> measured ?: Rect(0, 0, width, height)
    is MapWithContentTemplate, is MapTemplate, is PlaceListNavigationTemplate,
    is RoutePreviewNavigationTemplate, is PlaceListMapTemplate,
    -> measured ?: if (cardsAtEnd) Rect(0, 0, (width * (1 - CARD_COLUMN_FRACTION)).toInt(), height)
    else Rect((width * CARD_COLUMN_FRACTION).toInt(), 0, width, height)
    null -> Rect(0, 0, width, height)
    else -> Rect(0, 0, 0, 0)
}

/** The side of the map a piece of chrome sits against, and so the side it shrinks the visible area from. */
internal enum class CoverEdge { TOP, BOTTOM, START, END }

/**
 * Where the chrome over the map actually landed, in window pixels. The map buttons count even
 * while faded out, or whatever an app draws in a corner (Waze's speedometer) is under them the
 * moment they come back.
 */
internal class ChromeCover {
    private val pieces = mutableStateMapOf<String, Pair<CoverEdge, ComposeRect>>()

    fun put(key: String, edge: CoverEdge, bounds: ComposeRect) {
        val piece = edge to bounds
        if (pieces[key] != piece) pieces[key] = piece
    }

    fun remove(key: String) {
        pieces.remove(key)
    }

    /** What is left of a [width] x [height] surface at [surface] (window pixels), in surface pixels. */
    fun visibleWithin(surface: ComposeRect, width: Int, height: Int, skip: CoverEdge? = null): Rect {
        var left = 0f
        var top = 0f
        var right = width.toFloat()
        var bottom = height.toFloat()
        pieces.values.forEach { (edge, b) ->
            if (edge == skip) return@forEach
            when (edge) {
                CoverEdge.TOP -> top = maxOf(top, b.bottom - surface.top)
                CoverEdge.BOTTOM -> bottom = minOf(bottom, b.top - surface.top)
                CoverEdge.START -> left = maxOf(left, b.right - surface.left)
                CoverEdge.END -> right = minOf(right, b.left - surface.left)
            }
        }
        // Never hand an app nothing to draw in, however the cards end up.
        if (right - left < width / 4f) { left = 0f; right = width.toFloat() }
        if (bottom - top < height / 4f) { top = 0f; bottom = height.toFloat() }
        return Rect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
    }
}

internal val LocalChromeCover = compositionLocalOf<ChromeCover?> { null }

/**
 * The app's cards go to the far edge of the map and its buttons to the near one, set while the
 * player is docked on the left: the player, the map and the cards each keep their own space
 * instead of the cards crowding up against the player.
 */
internal val LocalCardsAtEnd = compositionLocalOf { false }

/**
 * How much of the map's width the docked player floats over, on the side opposite the cards. The
 * map itself runs underneath at full size; the app is told this part is covered, and the chrome
 * keeps clear of it.
 */
internal val LocalSidePanelInset = compositionLocalOf { 0.dp }

/** The edge the app's cards cover, and the one its map buttons do. */
internal val cardEdge @Composable get() = if (LocalCardsAtEnd.current) CoverEdge.END else CoverEdge.START
internal val buttonEdge @Composable get() = if (LocalCardsAtEnd.current) CoverEdge.START else CoverEdge.END

/**
 * The floating nav bar, as far as the app's map is concerned. Its full [height] at once rather
 * than following the slide, so the app is told once instead of every frame.
 */
@Composable
internal fun BottomCover(height: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(height).covers("nav-bar", CoverEdge.BOTTOM))
}

/** Records where this lands, padding included, until it leaves the screen. */
@Composable
internal fun Modifier.covers(key: String, edge: CoverEdge): Modifier {
    val cover = LocalChromeCover.current ?: return this
    DisposableEffect(cover, key) { onDispose { cover.remove(key); CardsCover.remove(key) } }
    return onGloballyPositioned {
        val bounds = it.boundsInWindow()
        cover.put(key, edge, bounds)
        CardsCover.put(key, edge, bounds)
    }
}

/**
 * Where the app's cards sit, kept for the message popup, which is drawn above the app and has no
 * [ChromeCover] of its own. Only the pieces that hold cards count, not the map's buttons or the
 * nav bar, so the popup can sit beside the turn card at whatever width it has landed at.
 */
internal object CardsCover {
    private val cards = setOf("nav-cards", "map-pane", "side-panel")
    private val pieces = androidx.compose.runtime.mutableStateMapOf<String, Pair<CoverEdge, ComposeRect>>()

    fun put(key: String, edge: CoverEdge, bounds: ComposeRect) {
        if (key !in cards) return
        val piece = edge to bounds
        if (pieces[key] != piece) pieces[key] = piece
    }

    fun remove(key: String) {
        pieces.remove(key)
    }

    /** How far the cards reach in from the left edge, in window pixels; 0 with none there. */
    fun startPx(): Float = pieces.values.filter { it.first == CoverEdge.START }.maxOfOrNull { it.second.right } ?: 0f

    /** The left edge of the cards on the right-hand side, or [width] with none there. */
    fun endPx(width: Float): Float = pieces.values.filter { it.first == CoverEdge.END }.minOfOrNull { it.second.left } ?: width
}

// --- navigation ------------------------------------------------------------------------------

@Composable
private fun NavigationChrome(template: NavigationTemplate, modifier: Modifier) {
    val connection = LocalCarAppConnection.current
    val pan by connection.panMode.collectAsState()
    // Pan mode clears the map for looking around: only the buttons stay.
    val routing = (template.navigationInfo as? RoutingInfo)?.takeUnless { pan }
    // An app's message in the turn card's place: an arrival, a route that can't be found.
    val message = (template.navigationInfo as? androidx.car.app.navigation.model.MessageInfo)?.takeUnless { pan }
    val estimate = template.destinationTravelEstimate?.takeUnless { pan }
    NavigationBars(template, routing, estimate, modifier, message)
}

/**
 * The drive's card down the left, map on the right, the map buttons at the right edge. The whole column counts as covered, so the app centres its map in
 * what is left over and the car sits right of the cards rather than under them. Pan mode drops
 * the cards and gives the map the whole width.
 */
@Composable
private fun NavigationBars(
    template: NavigationTemplate,
    routing: RoutingInfo?,
    estimate: TravelEstimate?,
    modifier: Modifier,
    message: androidx.car.app.navigation.model.MessageInfo? = null,
) {
    val connection = LocalCarAppConnection.current
    val pan by connection.panMode.collectAsState()
    val atEnd = LocalCardsAtEnd.current
    val cardEdge = cardEdge
    val buttonEdge = buttonEdge
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxSize()) {
        val column = cardColumnWidth(maxWidth)
        val cards = @Composable {
            if (routing != null || message != null || estimate != null) {
                // The turn at the top and the trip in a card of its own at the bottom, with the
                // map showing between them. The trip is measured first, so the turn card shrinks
                // (dropping parts, see NavigationCard) rather than run into it on a short screen.
                // The turn card is as wide as its words need, between two thirds of the usual
                // width and all of it: a short street name left half of it empty, and the map gets
                // that back. The trip card keeps one width whatever it says, room for the longest
                // drive, so it doesn't jump about as the minutes and the roads change.
                val tripWidth = tripCardWidth().coerceAtMost(column - 24.dp)
                Column(
                    Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max)
                        .widthIn(max = column)
                        .fillMaxHeight().covers("nav-cards", cardEdge).padding(12.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    // The narrower card lines up with the screen's edge, not out over the map.
                    horizontalAlignment = if (atEnd) Alignment.End else Alignment.Start,
                ) {
                    if (routing != null) {
                        NavigationCard(
                            routing,
                            Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max)
                                .widthIn(min = column * 2 / 3 - 24.dp, max = column - 24.dp)
                                .weight(1f, fill = false),
                        )
                    } else if (message != null) {
                        MessageCard(
                            message,
                            Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max)
                                .widthIn(min = column * 2 / 3 - 24.dp, max = column - 24.dp)
                                .weight(1f, fill = false),
                        )
                    }
                    estimate?.let {
                        ChromeSurface(Modifier.width(tripWidth).padding(top = if (routing != null || message != null) 12.dp else 0.dp), seeThrough = true) {
                            TripRow(it, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
        val buttons = @Composable {
            RightEdgeControls(
                if (pan) null else template.actionStrip,
                template.mapActionStrip,
                Modifier.padding(12.dp),
                mapActionsModifier = Modifier.covers("nav-buttons", buttonEdge),
                alignment = if (atEnd) Alignment.Start else Alignment.End,
                // Gearslip's X on the trip card ends the route; the app's own would be a second one.
                hideStop = estimate != null,
            )
        }
        Row(Modifier.fillMaxSize()) {
            if (atEnd) buttons() else cards()
            Spacer(Modifier.weight(1f))
            if (atEnd) cards() else buttons()
        }
    }
}

/**
 * The turn, top to bottom: the manoeuvre big enough to read at a glance, the lanes to be in, and
 * the turn after it. On a short screen parts drop out whole, the lanes' words first, then the
 * next turn, then the lanes; the manoeuvre always stays. The trip has its own card (TripRow).
 */
@Composable
private fun NavigationCard(info: RoutingInfo, modifier: Modifier) {
    val step = info.currentStep?.takeUnless { info.isLoading }
    // The card and the next turn's tab under it are one shape: the tab only as wide as its words,
    // so it reads as part of this turn without widening the card or hiding more of the map.
    val outline = androidx.compose.runtime.remember { CardOutline() }
    val fill = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = cardAlpha())
    val radius = with(androidx.compose.ui.platform.LocalDensity.current) { 16.dp.toPx() }
    Box(
        modifier
            .graphicsLayer {
                shape = TabbedCardShape(outline.body.intValue, outline.tab.intValue, radius)
                clip = true
            }
            .drawBehind { drawRect(fill) }
            // Takes the touches on it, as the trip card's Surface does: a swipe on the turn card
            // fell through to the map and panned it (issue #182).
            .pointerInput(Unit) {},
    ) {
        FitColumn(tabId = NEXT_TURN_ID, outline = outline) {
            if (info.isLoading) {
                Text(
                    stringResource(R.string.nav_finding_route),
                    Modifier.layoutId(0).padding(horizontal = 18.dp, vertical = 16.dp),
                    style = ChromeType.title,
                )
            }
            if (step != null) {
                ManeuverHeader(info, step, Modifier.layoutId(0).fillMaxWidth())
                // Drawn from the lane data whenever there is some, even beside the app's own picture.
                step.lanes.orEmpty().takeIf { it.isNotEmpty() }?.let {
                    LaneBand(it, Modifier.layoutId(2).fillMaxWidth())
                    LaneHintLine(it, Modifier.layoutId(4).fillMaxWidth())
                }
                info.nextStep?.let { NextTurn(it, Modifier.layoutId(NEXT_TURN_ID)) }
            }
        }
    }
}

private const val NEXT_TURN_ID = 3

/**
 * An app's message where the turn card goes (MessageInfo): its picture, its title and its text,
 * in the turn card's colours. Android Auto shows an arrival this way; drawn nowhere, the driver
 * arrived to a bare map.
 */
@Composable
private fun MessageCard(info: androidx.car.app.navigation.model.MessageInfo, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .graphicsLayer {
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
                clip = true
            }
            .background(scheme.primaryContainer.copy(alpha = CARD_SEE_THROUGH))
            .pointerInput(Unit) {},
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides scheme.onPrimaryContainer,
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                info.image?.let {
                    CarGlyph(it, Modifier.size(56.dp))
                    Spacer(Modifier.width(14.dp))
                }
                Column {
                    val title = info.title.text()
                    if (title.isNotEmpty()) {
                        Text(
                            title,
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val text = info.text.text()
                    if (text.isNotEmpty()) {
                        Text(text, style = ChromeType.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** How much of the map's colour the navigation cards cover: the route shows faintly through them. */
private const val CARD_SEE_THROUGH = 0.88f

/** [CARD_SEE_THROUGH], or solid when the driver turned see-through cards off. */
@Composable
internal fun cardAlpha(): Float = if (CarSettings.seeThrough.collectAsState().value) CARD_SEE_THROUGH else 1f

/** Where the card ends and how wide the tab under it is, written by [FitColumn] as it lays out. */
private class CardOutline {
    val body = androidx.compose.runtime.mutableIntStateOf(0)
    val tab = androidx.compose.runtime.mutableIntStateOf(0)
}

/** A rounded card with a narrower rounded tab hanging from its start edge. */
private data class TabbedCardShape(val body: Int, val tab: Int, val radius: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ): androidx.compose.ui.graphics.Outline {
        val r = androidx.compose.ui.geometry.CornerRadius(radius)
        val bodyBottom = if (body in 1 until size.height.toInt()) body.toFloat() else size.height
        val path = androidx.compose.ui.graphics.Path()
        path.addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, bodyBottom, r))
        if (tab > 0 && bodyBottom < size.height) {
            // Square at the top, overlapping the card's rounded corner, so the two join cleanly.
            path.addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    ComposeRect(0f, bodyBottom - radius, tab.toFloat().coerceAtMost(size.width), size.height),
                    bottomLeft = r,
                    bottomRight = r,
                ),
            )
        }
        return androidx.compose.ui.graphics.Outline.Generic(path)
    }
}

/**
 * The manoeuvre on the theme's colour, as compact as Android Auto's: the arrow beside the distance
 * and the road. The arrow already says "turn left", so the road is enough; the app's own words
 * show only when it names no road. Half the height of the old card, so more of the map shows.
 */
@Composable
private fun ManeuverHeader(info: RoutingInfo, step: Step, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier.background(scheme.primaryContainer.copy(alpha = cardAlpha())).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides scheme.onPrimaryContainer,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // As tall as the distance and the road beside it: apps draw thin arrows with room
                // around them, and at 52 dp Vela's arrowhead was hard to make out.
                TurnGlyph(step.maneuver, 72.dp)
                Spacer(Modifier.width(14.dp))
                Column {
                    val distance = info.currentDistance.display()
                    if (distance.isNotEmpty()) {
                        Text(
                            distance,
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                    }
                    val road = step.road.text()
                    val words = road.ifEmpty { step.cue.text() }
                    if (words.isNotEmpty()) {
                        Text(
                            words,
                            style = ChromeType.title,
                            // A road is one line; an app's sentence, with no road to give, may need two.
                            maxLines = if (road.isNotEmpty()) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // An app that sends only its own picture of the lanes gets it shown as it is.
            if (step.lanes.orEmpty().isEmpty()) {
                step.lanesImage?.let { JunctionImage(it, Modifier.heightIn(max = 56.dp)) }
            }
            // Rare, and only where an arrow can't explain the junction: worth the card growing for.
            info.junctionImage?.let { JunctionImage(it) }
        }
    }
}

/**
 * The turn after this one, as Android Auto shows it: "Then", its arrow and the road, on one line
 * when the road fits and wrapping to a second rather than cutting the name short.
 */
@Composable
private fun NextTurn(next: Step, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.nav_then),
            style = ChromeType.body.copy(fontWeight = FontWeight.Bold),
            color = scheme.primary,
            maxLines = 1,
        )
        Spacer(Modifier.width(10.dp))
        // Smaller than the turn's: it only has to say which way, beside the road's name.
        TurnGlyph(next.maneuver, 32.dp)
        val text = next.road.text().ifEmpty { next.cue.text() }
        if (text.isNotEmpty()) {
            Spacer(Modifier.width(10.dp))
            Text(
                text,
                style = ChromeType.body.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The turn's arrow, drawn by Gearslip from the kind of turn the app names: a thick stem and a
 * big head, as Android Auto draws its own. Apps' arrows are often a thin line with a small head
 * (Vela's), which no size or thickening made easy to read at a glance. Roundabouts and anything
 * without a plain direction keep the app's own picture.
 */
@Composable
private fun TurnGlyph(maneuver: androidx.car.app.navigation.model.Maneuver?, size: androidx.compose.ui.unit.Dp) {
    val angle = maneuver?.type?.let(::turnAngle)
    if (angle == null) {
        CarGlyph(maneuver?.icon, Modifier.size(size))
        return
    }
    val color = androidx.compose.material3.LocalContentColor.current
    androidx.compose.foundation.Canvas(Modifier.size(size)) { drawTurnArrow(angle, color) }
}

/** Where the turn goes, in degrees from straight ahead, right positive; ±180 is a U-turn. Null: no plain direction. */
internal fun turnAngle(type: Int): Float? {
    return when (type) {
        Maneuver.TYPE_STRAIGHT, Maneuver.TYPE_DEPART, Maneuver.TYPE_NAME_CHANGE -> 0f
        Maneuver.TYPE_KEEP_LEFT, Maneuver.TYPE_TURN_SLIGHT_LEFT, Maneuver.TYPE_ON_RAMP_SLIGHT_LEFT, Maneuver.TYPE_OFF_RAMP_SLIGHT_LEFT,
        Maneuver.TYPE_FORK_LEFT, Maneuver.TYPE_MERGE_LEFT -> -45f
        Maneuver.TYPE_KEEP_RIGHT, Maneuver.TYPE_TURN_SLIGHT_RIGHT, Maneuver.TYPE_ON_RAMP_SLIGHT_RIGHT, Maneuver.TYPE_OFF_RAMP_SLIGHT_RIGHT,
        Maneuver.TYPE_FORK_RIGHT, Maneuver.TYPE_MERGE_RIGHT -> 45f
        Maneuver.TYPE_TURN_NORMAL_LEFT, Maneuver.TYPE_ON_RAMP_NORMAL_LEFT, Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT -> -90f
        Maneuver.TYPE_TURN_NORMAL_RIGHT, Maneuver.TYPE_ON_RAMP_NORMAL_RIGHT, Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT -> 90f
        Maneuver.TYPE_TURN_SHARP_LEFT, Maneuver.TYPE_ON_RAMP_SHARP_LEFT -> -135f
        Maneuver.TYPE_TURN_SHARP_RIGHT, Maneuver.TYPE_ON_RAMP_SHARP_RIGHT -> 135f
        Maneuver.TYPE_U_TURN_LEFT, Maneuver.TYPE_ON_RAMP_U_TURN_LEFT -> -180f
        Maneuver.TYPE_U_TURN_RIGHT, Maneuver.TYPE_ON_RAMP_U_TURN_RIGHT -> 180f
        else -> null
    }
}

/**
 * The arrow in a unit space with the stem starting at the origin and going up (y negative), then
 * fitted and centred in the box. The head is a filled triangle several times as wide as the stem, so the direction reads first.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTurnArrow(angle: Float, color: Color) {
    val stemWidth = 0.11f
    val headLength = 0.30f
    val headWidth = 0.50f
    val stem = androidx.compose.ui.graphics.Path()
    val points = mutableListOf(Offset(0f, 0f))
    val base: Offset
    val dir: Offset
    stem.moveTo(0f, 0f)
    if (kotlin.math.abs(angle) >= 180f) {
        // Up, over in a half circle to the side it turns to, and back down.
        val side = if (angle < 0) -1f else 1f
        val across = side * 0.42f
        val top = -0.55f
        stem.lineTo(0f, top)
        stem.cubicTo(0f, top - 0.30f, across, top - 0.30f, across, top)
        stem.lineTo(across, -0.30f)
        points += listOf(Offset(0f, top - 0.30f), Offset(across, top - 0.30f))
        base = Offset(across, -0.30f)
        dir = Offset(0f, 1f)
    } else if (angle == 0f) {
        stem.lineTo(0f, -0.62f)
        base = Offset(0f, -0.62f)
        dir = Offset(0f, -1f)
    } else {
        // Up to the junction, then off at the turn's angle; the round join keeps the bend smooth.
        val rad = Math.toRadians(angle.toDouble())
        dir = Offset(kotlin.math.sin(rad).toFloat(), -kotlin.math.cos(rad).toFloat())
        val corner = Offset(0f, -0.42f)
        val arm = 0.30f
        stem.lineTo(corner.x, corner.y)
        base = Offset(corner.x + dir.x * arm, corner.y + dir.y * arm)
        stem.lineTo(base.x, base.y)
        points += corner
    }
    val across = Offset(-dir.y, dir.x)
    val tip = Offset(base.x + dir.x * headLength, base.y + dir.y * headLength)
    val wingA = Offset(base.x + across.x * headWidth / 2, base.y + across.y * headWidth / 2)
    val wingB = Offset(base.x - across.x * headWidth / 2, base.y - across.y * headWidth / 2)
    points += listOf(base, tip, wingA, wingB)
    val head = androidx.compose.ui.graphics.Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(wingA.x, wingA.y)
        lineTo(wingB.x, wingB.y)
        close()
    }

    val pad = stemWidth / 2
    val minX = points.minOf { it.x } - pad
    val maxX = points.maxOf { it.x } + pad
    val minY = points.minOf { it.y } - pad
    val maxY = points.maxOf { it.y } + pad
    val scale = minOf(size.width / (maxX - minX), size.height / (maxY - minY)) * 0.92f
    val offsetX = (size.width - (maxX - minX) * scale) / 2 - minX * scale
    val offsetY = (size.height - (maxY - minY) * scale) / 2 - minY * scale
    drawContext.transform.translate(offsetX, offsetY)
    drawContext.transform.scale(scale, scale, Offset.Zero)
    drawPath(
        stem, color,
        style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = stemWidth,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
            join = androidx.compose.ui.graphics.StrokeJoin.Round,
        ),
    )
    drawPath(head, color)
    drawContext.transform.scale(1 / scale, 1 / scale, Offset.Zero)
    drawContext.transform.translate(-offsetX, -offsetY)
}

/**
 * A column that leaves whole parts out when they don't all fit, rather than cutting the last one
 * in half. Each part's layoutId is its rank: the lowest is kept first and always shown, then each
 * next one if there's still room for it. What's kept stays in its written order.
 */
@Composable
private fun FitColumn(
    modifier: Modifier = Modifier,
    tabId: Int? = null,
    outline: CardOutline? = null,
    content: @Composable () -> Unit,
) {
    androidx.compose.ui.layout.Layout(content, modifier) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)
        val ranks = measurables.map { it.layoutId as? Int ?: 0 }
        // The tab is only as wide as its words need, up to the card's width. Capped at 80% to look
        // like a tab, it cut the next road to "Longf…" on a card sized for a short street.
        val bounded = constraints.hasBoundedWidth
        val tabMax = constraints.maxWidth
        val parts = measurables.mapIndexed { i, m ->
            m.measure(if (ranks[i] == tabId) loose.copy(minWidth = 0, maxWidth = tabMax) else loose)
        }
        val kept = BooleanArray(parts.size)
        var room = if (constraints.hasBoundedHeight) constraints.maxHeight else Int.MAX_VALUE
        parts.indices.sortedBy { ranks[it] }.forEachIndexed { order, i ->
            if (order == 0 || parts[i].height <= room) {
                kept[i] = true
                room -= parts[i].height
            }
        }
        val width = (parts.maxOfOrNull { it.width } ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = parts.indices.filter { kept[it] }.sumOf { parts[it].height }
        if (outline != null && bounded) {
            val tab = parts.indices.firstOrNull { kept[it] && ranks[it] == tabId }
            outline.tab.intValue = tab?.let { parts[it].width } ?: 0
            outline.body.intValue = height - (tab?.let { parts[it].height } ?: 0)
        }
        layout(width, height.coerceAtLeast(constraints.minHeight)) {
            var y = 0
            parts.forEachIndexed { i, part ->
                if (kept[i]) {
                    part.place(0, y)
                    y += part.height
                }
            }
        }
    }
}

/** The zoomed-in intersection an app draws for a junction too complex for an arrow to explain. */
@Composable
private fun JunctionImage(icon: CarIcon, modifier: Modifier = Modifier) {
    val bitmap = icon.image(LocalContext.current) ?: return
    Image(
        bitmap,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier.fillMaxWidth().heightIn(max = 120.dp),
    )
}

/**
 * The trip along the bottom of the card: time left, coloured as the app colours it (by traffic,
 * in Vela), then the arrival and the distance, each with what it is under it. Gearslip's stop
 * button always sits at the end, in the same place in every app, as Google Maps keeps its X on
 * Android Auto's arrival bar; an app's own stop may show too. It ends navigation the way going
 * Home does: the connection stays up and the app decides its own next screen.
 */
@Composable
private fun TripRow(estimate: TravelEstimate, modifier: Modifier) {
    val connection = LocalCarAppConnection.current
    val scheme = MaterialTheme.colorScheme
    val time = remainingTime(estimate.remainingTimeSeconds)
    val distance = estimate.remainingDistance.display()
    val arrival = estimate.arrivalTimeAtDestination.clockTime(LocalContext.current)
    val trip = estimate.tripText.text()
    if (time.isEmpty() && distance.isEmpty() && arrival.isEmpty() && trip.isEmpty()) return
    val dark = scheme.surface.luminanceIsDark()
    Column(modifier.padding(start = 18.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)) {
        Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            // The time leads, large and coloured, with the arrival and the distance together on
            // one line under it. One line takes the width of one figure, so a narrow column
            // shrinks it less than three side by side did.
            Column(Modifier.weight(1f)) {
                TripFigure(time, null, estimate.remainingTimeColor.color(dark, scheme.onSurface), ChromeType.headline, Modifier)
                TripFigure(listOf(arrival, distance).filter { it.isNotEmpty() }.joinToString("  ·  "), null, scheme.onSurfaceVariant, ChromeType.body, Modifier, bold = false)
            }
            GsIconButton(
                Icons.Filled.Close,
                stringResource(R.string.nav_stop),
                { connection.stopNavigating() },
                colors = GsColors(scheme.surfaceContainerHighest, scheme.onSurface),
                size = 46.dp,
                iconSize = 24.dp,
                shape = CircleShape,
            )
        }
        if (trip.isNotEmpty()) {
            Text(
                trip,
                Modifier.padding(top = 6.dp),
                style = ChromeType.body,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The trip card's one width: the longest time left ("88 hr 59 min") or arrival line it can
 * show, its padding, and the stop button, whether or not the button shows this time.
 */
@Composable
private fun tripCardWidth(): androidx.compose.ui.unit.Dp {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val headline = ChromeType.headline.copy(fontWeight = FontWeight.Bold)
    val body = ChromeType.body
    return androidx.compose.runtime.remember(headline, body, density) {
        val time = measurer.measure(remainingTime(88 * 3600L + 59 * 60L), headline).size.width
        val line = measurer.measure("12:59 PM  ·  888 km", body).size.width
        with(density) { maxOf(time, line).toDp() } + 18.dp + 12.dp + 12.dp + 46.dp
    }
}

/** One of the trip's figures with its label under it, shrinking to stay on one line in a narrow column. */
@Composable
private fun TripFigure(value: String, label: String?, color: Color, style: androidx.compose.ui.text.TextStyle, modifier: Modifier, bold: Boolean = true) {
    Column(modifier) {
        if (value.isEmpty()) return@Column
        var size by androidx.compose.runtime.remember(value, style) { androidx.compose.runtime.mutableStateOf(style.fontSize) }
        Text(
            value,
            style = style.copy(fontSize = size, fontWeight = if (bold) FontWeight.Bold else style.fontWeight),
            color = color,
            maxLines = 1,
            softWrap = false,
            onTextLayout = { if (it.hasVisualOverflow && size.value > 10f) size *= 0.9f },
        )
        if (label != null) {
            // Shrinks like the figure, so "arrival" stays whole when the player narrows the column.
            val labelStyle = ChromeType.label
            var labelSize by androidx.compose.runtime.remember(label, labelStyle) { androidx.compose.runtime.mutableStateOf(labelStyle.fontSize) }
            Text(
                label,
                style = labelStyle.copy(fontSize = labelSize),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                onTextLayout = { if (it.hasVisualOverflow && labelSize.value > 10f) labelSize *= 0.9f },
            )
        }
    }
}

// --- map with a side pane ----------------------------------------------------------------------

/**
 * The shape every remaining map-backed template shares: the app's map across the whole surface,
 * the template's content in a card floating over its left side, and both action strips stacked at
 * the right edge. The card is as tall as its content, up to the height of the screen, so a
 * handful of buttons no longer claim a whole column of the map. [fullHeight] is for content that
 * needs the room, such as a search field with its keyboard.
 */
@Composable
private fun MapPaneLayout(
    modifier: Modifier,
    actionStrip: androidx.car.app.model.ActionStrip?,
    mapActionStrip: androidx.car.app.model.ActionStrip?,
    fullHeight: Boolean = false,
    pane: @Composable () -> Unit,
) {
    val connection = LocalCarAppConnection.current
    // Pan mode hands the whole screen to the map, leaving only its own controls.
    val pan by connection.panMode.collectAsState()
    val edgeActions = (actionStrip?.actions.orEmpty() + mapActionStrip?.actions.orEmpty()).map { it.identity() }.toSet()
    val atEnd = LocalCardsAtEnd.current
    val cardEdge = cardEdge
    val autoStartHeld = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        if (!pan) {
            ChromeSurface(
                Modifier
                    .align(if (atEnd) Alignment.TopEnd else Alignment.TopStart)
                    .covers("map-pane", cardEdge)
                    .padding(12.dp)
                    .width(cardColumnWidth(maxWidth) - 24.dp)
                    .let { if (fullHeight) it.height(maxHeight - 24.dp) else it.heightIn(max = maxHeight - 24.dp) },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                shadowElevation = 8.dp,
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalMapEdgeActions provides edgeActions,
                    LocalAutoStartPause provides autoStartHeld,
                ) {
                    Box(
                        Modifier.pointerInput(Unit) {
                            // Watches without taking the touch, so the button still gets its tap.
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    if (event.changes.any { it.pressed }) autoStartHeld.value = true
                                }
                            }
                        },
                    ) { pane() }
                }
            }
        }
        RightEdgeControls(
            if (pan) null else actionStrip,
            mapActionStrip,
            Modifier.align(if (atEnd) Alignment.TopStart else Alignment.TopEnd).padding(12.dp),
            // Counted as covering the map, as in navigation, or Waze's speedometer slid under
            // them and off the screen's edge whenever a card was up.
            mapActionsModifier = Modifier.covers("pane-buttons", buttonEdge),
            alignment = if (atEnd) Alignment.Start else Alignment.End,
        )
    }
}

@Composable
private fun MapWithContentChrome(template: MapWithContentTemplate, modifier: Modifier) {
    MapPaneLayout(
        modifier,
        template.actionStrip,
        template.mapController?.mapActionStrip,
        fullHeight = template.contentTemplate.needsFullHeight(),
    ) {
        // A pane floating over the map is a place or a route the app is proposing, so its one
        // action - Start - counts itself down rather than waiting to be pressed; the same pane
        // filling a whole screen elsewhere gets no such push.
        ContentTemplate(template.contentTemplate, Modifier, autoStartPane = true)
    }
}

@Composable
private fun MapChrome(template: MapTemplate, modifier: Modifier) {
    MapPaneLayout(
        modifier,
        template.actionStrip,
        template.mapController?.mapActionStrip,
    ) {
        ChromeSurface(Modifier, shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp)) {
            Column {
                HeaderBar(
                    headerTitle(template.header, ""),
                    template.header?.startHeaderAction,
                    template.header?.endHeaderActions.orEmpty(),
                )
                if (template.pane != null) PaneRows(template.pane, autoStart = true)
                else ItemListColumn(template.itemList)
            }
        }
    }
}

@Composable
private fun PlaceListNavigationChrome(template: PlaceListNavigationTemplate, modifier: Modifier) {
    MapPaneLayout(modifier, template.actionStrip, template.mapActionStrip) {
        ListPane(
            headerTitle(template.header, template.title.text()),
            template.header?.startHeaderAction ?: template.headerAction,
            template.isLoading,
            template.itemList,
            Modifier,
            template.onContentRefreshDelegate,
        )
    }
}

@Composable
private fun PlaceListMapChrome(template: PlaceListMapTemplate, modifier: Modifier) {
    MapPaneLayout(modifier, template.actionStrip, null) {
        ListPane(
            template.title.text(),
            template.headerAction,
            template.isLoading,
            template.itemList,
            Modifier,
            template.onContentRefreshDelegate,
        )
    }
}

/** Route choices down the side, with the app's "start" action pinned under them. */
@Composable
private fun RoutePreviewChrome(template: RoutePreviewNavigationTemplate, modifier: Modifier) {
    MapPaneLayout(modifier, template.actionStrip, template.mapActionStrip) {
        ChromeSurface(Modifier, shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp)) {
            Column {
                HeaderBar(
                    headerTitle(template.header, template.title.text()),
                    template.header?.startHeaderAction ?: template.headerAction,
                    template.header?.endHeaderActions.orEmpty(),
                )
                Box(Modifier.weight(1f, fill = false)) {
                    if (template.isLoading) {
                        Text(stringResource(R.string.nav_finding_routes), Modifier.padding(14.dp), style = ChromeType.title)
                    } else {
                        ItemListColumn(template.itemList)
                    }
                }
                template.navigateAction?.let {
                    AutoStartButton(it, Modifier.padding(12.dp))
                }
            }
        }
    }
}

@Composable
private fun ListPane(
    title: String,
    startAction: androidx.car.app.model.Action?,
    loading: Boolean,
    itemList: androidx.car.app.model.ItemList?,
    modifier: Modifier,
    refresh: androidx.car.app.model.OnContentRefreshDelegate? = null,
) {
    ChromeSurface(modifier, shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp)) {
        Column {
            HeaderBar(title, startAction, onRefresh = refresh?.let { { it.refresh() } })
            if (loading) Text(stringResource(R.string.media_loading), Modifier.padding(14.dp), style = ChromeType.title)
            else ItemListColumn(itemList)
        }
    }
}



/**
 * The width of the cards beside the map, the same for a place card and for navigation so the
 * map doesn't jump sideways when a route starts.
 */
internal fun cardColumnWidth(maxWidth: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.Dp =
    (maxWidth * CARD_COLUMN_FRACTION).coerceIn(280.dp, 440.dp).coerceAtMost(maxWidth)

private const val CARD_COLUMN_FRACTION = 0.4f

/** Search, sign-in and the like are laid out for a whole column, so they keep one. */
private fun Template?.needsFullHeight() =
    this is androidx.car.app.model.SearchTemplate || this is androidx.car.app.model.signin.SignInTemplate ||
        this is androidx.car.app.model.TabTemplate || this is androidx.car.app.model.LongMessageTemplate
