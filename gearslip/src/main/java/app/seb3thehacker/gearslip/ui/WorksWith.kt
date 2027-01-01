package app.seb3thehacker.gearslip.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import app.seb3thehacker.gearslip.car.AssistantApps
import app.seb3thehacker.gearslip.host.GearslipAppCatalog

/**
 * Apps that say they work with Gearslip, by a line in their manifest's `<application>`:
 *
 * ```xml
 * <meta-data android:name="app.seb3thehacker.gearslip.works_with" android:value="true" />
 * <meta-data android:name="app.seb3thehacker.gearslip.about" android:resource="@string/gearslip_about" />
 * ```
 *
 * The second line is optional: one sentence for the app's page in Gearslip. Gearslip already sees
 * every app with a launcher icon (the manifest's MAIN/LAUNCHER query), so reading these needs
 * nothing more.
 *
 * Apps built on the Gearslip apps SDK count without the flag: they already run inside Gearslip.
 */
object WorksWith {

    const val FLAG = "app.seb3thehacker.gearslip.works_with"
    const val ABOUT = "app.seb3thehacker.gearslip.about"

    /** Where badge links point; the manifest's App Link filter matches the same. */
    const val LINK_HOST = "twinksoftware.github.io"
    const val LINK_PATH = "/gearslip/works-with"

    val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    fun isBadgeLink(uri: android.net.Uri): Boolean =
        uri.scheme == "https" && uri.host == LINK_HOST && uri.path?.startsWith(LINK_PATH) == true

    class Declared(val packageName: String, val label: String, val about: String?)

    private fun meta(manager: PackageManager, pkg: String): Bundle? =
        runCatching { manager.getApplicationInfo(pkg, PackageManager.GET_META_DATA).metaData }.getOrNull()

    private fun flagged(manager: PackageManager, pkg: String): Boolean = meta(manager, pkg)?.getBoolean(FLAG) == true

    /** Packages with a screen or an assistant that Gearslip would use. */
    private fun sdkApps(context: Context): Set<String> =
        (GearslipAppCatalog.installed(context) + AssistantApps.installed(context)).map { it.component.packageName }.toSet()

    fun declares(context: Context, pkg: String): Boolean =
        flagged(context.packageManager, pkg) || pkg in sdkApps(context)

    /** The app's own sentence about itself, from a string resource or written in place. */
    fun about(manager: PackageManager, pkg: String): String? {
        val meta = meta(manager, pkg) ?: return null
        val res = meta.getInt(ABOUT)
        if (res != 0) return runCatching { manager.getResourcesForApplication(pkg).getString(res) }.getOrNull()
        return meta.getString(ABOUT)?.takeIf { it.isNotBlank() }
    }

    /** Every installed app that declares the flag or is a Gearslip app, by name. */
    fun installed(context: Context): List<Declared> {
        val manager = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val flaggedApps = manager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName }
            .filter { flagged(manager, it) }
        return (flaggedApps + sdkApps(context))
            .distinct()
            .filter { it != context.packageName }
            .map { pkg ->
                val label = runCatching { manager.getApplicationInfo(pkg, 0).loadLabel(manager).toString() }.getOrDefault(pkg)
                Declared(pkg, label, about(manager, pkg))
            }
            .sortedBy { it.label.lowercase() }
    }
}
