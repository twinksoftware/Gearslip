package app.seb3thehacker.gearslip.host

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import app.seb3thehacker.gearslip.AppSettings
import app.seb3thehacker.gearslip.car.CarSettings

/**
 * Whether the car's map app can keep its GPS with the phone locked. Gearslip's own "Allow all the
 * time" isn't enough: Android asks each app for its own location, and a map app allowed it only
 * while in use loses its fix soon after the phone locks, so the car's map stops moving (issue #131).
 */
object MapAppLocation {

    enum class Problem {
        /** The app asks for location all the time, but has it only while in use, or not at all. */
        NOT_ALL_THE_TIME,

        /** All the time, but approximate: the car's map puts you a few streets off. */
        APPROXIMATE,
    }

    /** What the app asks for in its manifest, and what it was granted. */
    data class Grants(
        val asksBackground: Boolean,
        val asksFine: Boolean,
        val background: Boolean,
        val fine: Boolean,
    )

    class Found(val packageName: String, val label: String, val problem: Problem)

    /**
     * Null when the app's location is fine, or when there's nothing to fix: an app that doesn't
     * ask for background location has no "Allow all the time" choice in its settings at all.
     */
    fun problem(grants: Grants): Problem? = when {
        !grants.asksBackground -> null
        !grants.background -> Problem.NOT_ALL_THE_TIME
        grants.asksFine && !grants.fine -> Problem.APPROXIMATE
        else -> null
    }

    /** The car's map app and what's wrong with its location, or null. Reads PackageManager, so call it off the main thread. */
    fun check(context: Context): Found? {
        val app = carMap(context) ?: return null
        val pkg = app.component.packageName
        if (AppSettings.getString(context, KEY_NOT_NOW, "") == pkg) return null
        val problem = grants(context, pkg)?.let(::problem) ?: return null
        return Found(pkg, app.label, problem)
    }

    /** "Not now": this app's card stays away until the car uses a different map app. */
    fun notNow(context: Context, packageName: String) = AppSettings.putString(context, KEY_NOT_NOW, packageName)

    /** The map app the car opens, picked the way CarServices.autostart picks it: the last one used, or else the first. */
    private fun carMap(context: Context): TemplateApp? {
        val apps = CarAppCatalog.installed(context)
            .filter { it.isNavigation && !KnownApps.isBroken(context, it.component.packageName) }
        val last = CarSettings.lastNav.value?.let(ComponentName::unflattenFromString)
        return apps.firstOrNull { it.component == last } ?: apps.firstOrNull()
    }

    private fun grants(context: Context, packageName: String): Grants? {
        val manager = context.packageManager
        val asked = runCatching {
            @Suppress("DEPRECATION")
            manager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
        }.getOrNull()?.toSet() ?: return null
        fun granted(permission: String) = manager.checkPermission(permission, packageName) == PackageManager.PERMISSION_GRANTED
        return Grants(
            asksBackground = Manifest.permission.ACCESS_BACKGROUND_LOCATION in asked,
            asksFine = Manifest.permission.ACCESS_FINE_LOCATION in asked,
            background = granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            fine = granted(Manifest.permission.ACCESS_FINE_LOCATION),
        )
    }

    private const val KEY_NOT_NOW = "map_location_not_now"
}
