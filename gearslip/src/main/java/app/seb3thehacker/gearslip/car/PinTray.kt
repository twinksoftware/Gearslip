package app.seb3thehacker.gearslip.car

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.car.theme.GsThemes
import app.seb3thehacker.gearslip.car.theme.LocalGsTheme

// The tray the pinned apps sit in on the nav bar: a 3D dock in the Tactile theme.

/**
 * The tray behind the pinned apps, [TRAY_DEPTH] deep and centred across the bar: a raised shelf in
 * the Tactile theme, a sunken well in Keycap, a plain tinted strip in Flat. [position] turns it on
 * its side for a side bar, with the shelf's front towards the screen's edge.
 */
@Composable
internal fun Modifier.pinTray(position: NavBarPosition): Modifier {
    val theme = LocalGsTheme.current.id
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() <= 0.5f
    val plain = scheme.surfaceContainerHigh
    val solid = scheme.surfaceContainerHighest
    val background = scheme.background
    return drawBehind {
        val bar = position == NavBarPosition.BOTTOM
        val length = if (bar) size.width else size.height
        val inset = ((if (bar) size.height else size.width) - TRAY_DEPTH.toPx()) / 2
        // A point [along] the bar and [depth] into the tray, counted towards the screen's edge.
        fun at(along: Float, depth: Float): Offset = when (position) {
            NavBarPosition.BOTTOM -> Offset(along, inset + depth)
            NavBarPosition.LEFT -> Offset(size.width - inset - depth, along)
            NavBarPosition.RIGHT -> Offset(inset + depth, along)
        }
        when (theme) {
            GsThemes.Tactile.id -> drawShelf(length, ::at, solid, dark)
            GsThemes.Keycap.id -> {
                fun well(brush: Brush, stroke: Boolean = false) {
                    val a = at(0f, 0f)
                    val b = at(length, TRAY_DEPTH.toPx())
                    val corner = Offset(minOf(a.x, b.x), minOf(a.y, b.y))
                    val area = Size(kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y))
                    val radius = CornerRadius(TRAY_CORNER.toPx())
                    if (stroke) drawRoundRect(brush, corner, area, radius, style = Stroke(1.dp.toPx()))
                    else drawRoundRect(brush, corner, area, radius)
                }
                val floor = lerp(background, Color.Black, if (dark) 0.35f else 0.10f)
                well(Brush.linearGradient(listOf(floor, floor)))
                // The shadow under its upper edge, and the light catching its lower one.
                well(Brush.verticalGradient(0f to Color.Black.copy(alpha = if (dark) 0.55f else 0.22f), 0.25f to Color.Transparent))
                well(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color.White.copy(alpha = if (dark) 0.22f else 0.9f)), stroke = true)
            }
            else -> {
                val a = at(0f, 0f)
                val b = at(length, TRAY_DEPTH.toPx())
                drawRoundRect(
                    plain, Offset(minOf(a.x, b.x), minOf(a.y, b.y)),
                    Size(kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y)), CornerRadius(TRAY_CORNER.toPx()),
                )
            }
        }
    }
}

/** A shelf seen from a little above: its top surface running back, then the lit lip in front. */
private fun DrawScope.drawShelf(length: Float, at: (Float, Float) -> Offset, colour: Color, dark: Boolean) {
    val back = 26.dp.toPx()
    val front = 47.dp.toPx()
    val foot = 53.dp.toPx()
    val slant = 7.dp.toPx()
    fun slab(from: Float, to: Float, fromInset: Float, toInset: Float) = Path().apply {
        val points = listOf(at(fromInset, from), at(length - fromInset, from), at(length - toInset, to), at(toInset, to))
        moveTo(points[0].x, points[0].y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
    val top = if (dark) lerp(colour, Color.White, 0.12f) else lerp(colour, Color.Black, 0.06f)
    // The shadow the whole shelf casts below its lip.
    drawPath(slab(foot, foot + 2.dp.toPx(), 0f, 2.dp.toPx()), Color.Black.copy(alpha = 0.35f))
    drawPath(
        slab(back, front, slant, 0f),
        Brush.linearGradient(listOf(lerp(top, Color.Black, 0.35f), lerp(top, Color.White, 0.10f)), at(length / 2, back), at(length / 2, front)),
    )
    drawPath(
        slab(front, foot, 0f, 0f),
        Brush.linearGradient(listOf(lerp(top, Color.Black, 0.15f), lerp(top, Color.Black, 0.50f)), at(length / 2, front), at(length / 2, foot)),
    )
    drawLine(Color.White.copy(alpha = if (dark) 0.45f else 0.95f), at(0f, front), at(length, front), 1.dp.toPx())
}

internal val TRAY_DEPTH = 52.dp
private val TRAY_CORNER = 16.dp
