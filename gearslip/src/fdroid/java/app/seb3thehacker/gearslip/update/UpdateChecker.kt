package app.seb3thehacker.gearslip.update

import android.content.Context

/** F-Droid updates this build, so Gearslip never checks for or installs a new version itself. */
object UpdateChecker {
    fun modeChosen(context: Context): Boolean = true

    fun onAppOpened(context: Context) = Unit

    fun onDriveEnded(context: Context) = Unit

    fun onCarConnected(context: Context) = Unit
}
