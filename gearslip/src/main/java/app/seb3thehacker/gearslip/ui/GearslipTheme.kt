package app.seb3thehacker.gearslip.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.seb3thehacker.gearslip.car.theme.withTintedSurfaces

/**
 * Material You: the palette comes from the wallpaper (minSdk 35, so dynamic color always exists),
 * with the same surfaces as the car screen, so the two look like one app.
 */
@Composable
fun GearslipTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = gearslipDark()
    // The car's Dark mode setting, so the phone and the car screen stay one look.
    val darkStyle by app.seb3thehacker.gearslip.car.CarSettings.darkStyle.collectAsState()
    val scheme = (if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).withTintedSurfaces(dark, darkStyle)
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Whether the phone app is dark: the car's App theme setting, so Light means light everywhere. */
@Composable
fun gearslipDark(): Boolean {
    val theme by app.seb3thehacker.gearslip.car.CarSettings.appTheme.collectAsState()
    val darkOutside by app.seb3thehacker.gearslip.car.CarEnvironment.darkOutside.collectAsState()
    // The car UI's clock may not be running, so keep the sun up to date from here too.
    val auto = theme == app.seb3thehacker.gearslip.car.AppTheme.AUTO
    androidx.compose.runtime.LaunchedEffect(auto) {
        while (auto) {
            app.seb3thehacker.gearslip.car.CarEnvironment.refresh()
            kotlinx.coroutines.delay(60_000)
        }
    }
    return when (theme) {
        app.seb3thehacker.gearslip.car.AppTheme.PHONE -> isSystemInDarkTheme()
        app.seb3thehacker.gearslip.car.AppTheme.AUTO -> darkOutside
        app.seb3thehacker.gearslip.car.AppTheme.LIGHT -> false
        app.seb3thehacker.gearslip.car.AppTheme.DARK -> true
    }
}

/*
 * Material has no warning colour, and a warning (music missing, say) isn't an error, so these
 * amber tones are the one place the app defines it. Warning cards read them from here.
 */
internal fun warningContainer(dark: Boolean) = if (dark) Color(0xFF4A3B00) else Color(0xFFFFE08A)

internal fun onWarningContainer(dark: Boolean) = if (dark) Color(0xFFFFE08A) else Color(0xFF3A2E00)
