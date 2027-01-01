package app.seb3thehacker.gearslip.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.R
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap

/** A free app that runs on Gearslip's car screen, and where to get it. */
private class RecommendedApp(
    val name: String,
    val packageName: String,
    val url: String,
    @param:StringRes val about: Int,
    @param:DrawableRes val icon: Int,
)

private val recommended = listOf(
    R.string.recommended_maps to listOf(
        RecommendedApp("Vela Maps", "app.vela", "https://github.com/PimpinPumpkin/Vela", R.string.recommended_about_vela, R.drawable.app_icon_vela),
        RecommendedApp("Organic Maps", "app.organicmaps", "https://github.com/organicmaps/organicmaps", R.string.recommended_about_organic, R.drawable.app_icon_organicmaps),
    ),
    R.string.recommended_music to listOf(
        RecommendedApp("ViVi Music", "com.vivi.vivimusic", "https://github.com/vivizzz007/vivi-music", R.string.recommended_about_ytm, R.drawable.app_icon_vivimusic),
        RecommendedApp("Metrolist", "com.metrolist.music", "https://github.com/MetrolistGroup/Metrolist", R.string.recommended_about_ytm, R.drawable.app_icon_metrolist),
    ),
    R.string.recommended_podcasts to listOf(
        RecommendedApp("AntennaPod", "de.danoeh.antennapod", "https://github.com/AntennaPod/AntennaPod", R.string.recommended_about_antennapod, R.drawable.app_icon_antennapod),
    ),
    R.string.recommended_other to listOf(
        RecommendedApp("RF Sentinel", "com.rfsentinel.app", "https://github.com/CIS-C0/RFSentinel", R.string.recommended_about_rfsentinel, R.drawable.app_icon_rfsentinel),
    ),
)

/** Our own apps that aren't out yet: only debug builds list them. */
private val UNRELEASED = setOf(
    "app.seb3thehacker.cheezer",
    "app.seb3thehacker.cheezer.debug",
    "app.seb3thehacker.gearslip.sample",
)

/** Opened from Settings, and from Home's card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecommendedAppsScreen(onBack: () -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.recommended_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                stringResource(R.string.recommended_intro),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            RecommendedAppsList()
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The same green as the launcher's "works" check. */
/**
 * The page a Works with Gearslip badge link opens, as in
 * `https://twinksoftware.github.io/gearslip/works-with/?app=com.example`. Null for any other link,
 * or one without a valid package name.
 */
@Composable
internal fun rememberLinkedApp(uri: android.net.Uri?): PageApp? {
    val context = LocalContext.current
    val resources = LocalResources.current
    return remember(uri) {
        val pkg = uri?.takeIf { WorksWith.isBadgeLink(it) }?.getQueryParameter("app")
            ?.takeIf { WorksWith.PACKAGE.matches(it) } ?: return@remember null
        val listed = recommended.flatMap { (_, apps) -> apps }.firstOrNull { it.packageName == pkg }
        val label = runCatching { context.packageManager.getApplicationInfo(pkg, 0).loadLabel(context.packageManager).toString() }.getOrNull()
        PageApp(label ?: listed?.name ?: pkg, pkg, listed?.url, listed?.let { resources.getString(it.about) })
    }
}

internal val INSTALLED_GREEN = Color(0xFF43A047)

/**
 * The apps by section, each with a GitHub button; tapping the rest of a row opens the app's page.
 * Installed ones say so in green. Installed apps that declare the Works with Gearslip flag come
 * first, under their own heading, unless the list already has them.
 */
@Composable
internal fun RecommendedAppsList(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var page by remember { mutableStateOf<PageApp?>(null) }
    val declared = remember {
        val listed = recommended.flatMap { (_, apps) -> apps.map { it.packageName } }.toSet()
        WorksWith.installed(context).filter {
            it.packageName !in listed && (BuildConfig.DEV_BUILD || it.packageName !in UNRELEASED)
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (declared.isNotEmpty()) {
            Section(stringResource(R.string.works_with_gearslip)) {
                for (app in declared) {
                    AppRow(app.label, app.packageName, app.about, onPage = { page = PageApp(app.label, app.packageName, null, app.about) }, onGitHub = null)
                }
            }
        }
        for ((section, apps) in recommended) {
            Section(stringResource(section)) {
                for (app in apps) {
                    val text = stringResource(app.about)
                    AppRow(app.name, app.packageName, text, onPage = { page = PageApp(app.name, app.packageName, app.url, text) }, onGitHub = { openPage(context, app.url) })
                }
            }
        }
    }
    page?.let { AppPage(it, onDismiss = { page = null }) }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        content()
    }
}

@Composable
private fun AppRow(name: String, packageName: String, about: String?, onPage: () -> Unit, onGitHub: (() -> Unit)?) {
    val context = LocalContext.current
    val icon = remember(packageName) { installedIcon(context, packageName) }
    val declares = remember(packageName) { WorksWith.declares(context, packageName) }
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onPage), verticalAlignment = Alignment.CenterVertically) {
        AppCircle(name, icon, bundledIcon(packageName), MaterialTheme.colorScheme.surfaceContainerHigh)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            // Colours set outright: the setup guide draws this on its own background, with no
            // Surface to hand down a content colour, and unset text came out dark on dark.
            Text(name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (about != null) Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (declares) WorksWithMark(Modifier.padding(top = 4.dp))
            if (icon != null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = INSTALLED_GREEN, modifier = Modifier.size(16.dp))
                    Text(
                        stringResource(R.string.recommended_installed),
                        style = MaterialTheme.typography.labelLarge,
                        color = INSTALLED_GREEN,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
        if (onGitHub != null) {
            // Every row's button reads "GitHub"; TalkBack hears which app it opens.
            val description = stringResource(R.string.recommended_github_for, name)
            OutlinedButton(onClick = onGitHub, modifier = Modifier.semantics { contentDescription = description }) {
                Text(stringResource(R.string.github))
            }
        }
    }
}

/** The icon Gearslip carries for a listed app, to show while the app isn't installed; null for any other app. */
@DrawableRes
internal fun bundledIcon(packageName: String): Int? =
    recommended.firstNotNullOfOrNull { (_, apps) -> apps.firstOrNull { it.packageName == packageName }?.icon }

/** The app's own icon when it's installed, then the one in the list, otherwise its first letter on [ground]. */
@Composable
private fun AppCircle(name: String, icon: Drawable?, @DrawableRes bundled: Int?, ground: Color) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(ground), contentAlignment = Alignment.Center) {
        if (icon != null) {
            Image(icon.toBitmap(96, 96).asImageBitmap(), contentDescription = null, Modifier.fillMaxSize())
        } else if (bundled != null) {
            Image(painterResource(bundled), contentDescription = null, Modifier.fillMaxSize())
        } else {
            Text(name.take(1), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Whether Home still points to the recommended apps: until the driver hides it. */
private object AppsCard {
    private const val PREFS = "recommended_apps"
    private const val KEY_HIDDEN = "home_card_hidden"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hidden(context: Context) = prefs(context).getBoolean(KEY_HIDDEN, false)

    fun hide(context: Context) = prefs(context).edit().putBoolean(KEY_HIDDEN, true).apply()
}

/** Home's pointer to the recommended apps, so setup doesn't need a page for them. */
@Composable
internal fun RecommendedAppsCard(onOpen: () -> Unit) {
    val context = LocalContext.current
    var shown by remember { mutableStateOf(!AppsCard.hidden(context)) }
    if (!shown) return
    Spacer(Modifier.height(16.dp))
    SettingsCard {
        Column(Modifier.clickable(onClick = onOpen)) {
            SettingsRow(
                stringResource(R.string.home_apps_title),
                subtitle = stringResource(R.string.home_apps_sub),
                icon = Icons.Filled.ThumbUp,
                trailing = {
                    TextButton(onClick = { AppsCard.hide(context); shown = false }) { Text(stringResource(R.string.home_intro_hide)) }
                },
            )
            Row(Modifier.padding(start = 56.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (app in recommended.flatMap { it.second }.take(5)) {
                    val icon = remember(app.packageName) { installedIcon(context, app.packageName) }
                    AppCircle(app.name, icon, app.icon, MaterialTheme.colorScheme.surfaceContainerHighest)
                }
            }
        }
    }
}

private fun installedIcon(context: Context, packageName: String): Drawable? =
    runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()

internal fun openPage(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
