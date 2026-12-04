package app.seb3thehacker.gearslip.car

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import java.util.concurrent.ConcurrentHashMap

/**
 * The colour an app's icon is drawn on, read from the most common solid colour in the icon (round icons have see-through corners): the nav bar button and the
 * app's screen wear it so each app looks like its own icon. Null for an icon with no solid
 * background (mostly see-through edges), which keeps the theme's colours.
 */
internal object AppBackdrop {
    private val cache = ConcurrentHashMap<Int, Color>()
    private val none = Color.Unspecified

    fun of(icon: ImageBitmap?): Color? {
        icon ?: return null
        val key = System.identityHashCode(icon)
        val hit = cache.getOrPut(key) { sample(icon) ?: none }
        return hit.takeIf { it != none }
    }

    /** The icon of an installed app, for screens that only know a package name. */
    fun ofPackage(context: android.content.Context, pkg: String?): Color? {
        pkg ?: return null
        val key = pkg.hashCode() xor 0x5bd1e995
        val hit = cache.getOrPut(key) {
            runCatching {
                sample(context.packageManager.getApplicationIcon(pkg).toBitmap(48, 48).asImageBitmap())
            }.getOrNull() ?: none
        }
        return hit.takeIf { it != none }
    }

    private fun sample(icon: ImageBitmap): Color? {
        // Nearest-neighbour, so scaling never blends the icon's colours with its neighbours.
        val small = Bitmap.createScaledBitmap(icon.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false), SIDE, SIDE, false)
        val sums = HashMap<Int, LongArray>()
        var solid = 0
        for (x in 0 until SIDE) for (y in 0 until SIDE) {
            val p = small.getPixel(x, y)
            if ((p ushr 24) < 250) continue
            solid++
            // Buckets near-identical shades so a soft gradient has one winner, but the answer is the
            // bucket's real average, not the bucket's rounded colour, so it matches the icon exactly.
            val a = sums.getOrPut((p and 0xE0E0E0)) { LongArray(4) }
            a[0]++; a[1] += (p shr 16) and 0xFF; a[2] += (p shr 8) and 0xFF; a[3] += p and 0xFF
        }
        if (solid * 5 < SIDE * SIDE) return null
        val best = sums.values.maxByOrNull { it[0] } ?: return null
        return Color((best[1] / best[0]).toInt(), (best[2] / best[0]).toInt(), (best[3] / best[0]).toInt())
    }

    private const val SIDE = 32
}

/** [AppBackdrop.of], or null while the App colors setting is off. */
@androidx.compose.runtime.Composable
internal fun rememberBackdrop(icon: ImageBitmap?): Color? {
    val on by CarSettings.appColors.collectAsState()
    return remember(icon, on) { if (on) AppBackdrop.of(icon) else null }
}
