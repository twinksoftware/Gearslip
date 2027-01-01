package app.seb3thehacker.gearslip.ui

import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.AppSettings
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.CertProvider
import app.seb3thehacker.gearslip.stats.UsageStats

private enum class Screen { HOME, LOGS, CAR_PREVIEW, CERT_SETUP, SETUP_GUIDE, USAGE_NOTES, HELP, RECOMMENDED_APPS, CAR_GROUP, SAVED_PLACES, MAKE_APP }

/** Three screens and a back stack of depth one: no navigation library needed. */
@Composable
fun GearslipApp(onDisconnect: () -> Unit, onRequestCallScreening: () -> Unit) {
    val context = LocalContext.current
    val needsCertSetup = remember {
        !AppSettings.hasSkippedCertSetup(context) && !CertProvider.hasAnyCert(context)
    }
    val needsSetupGuide = remember { !AppSettings.hasSeenPermissionsSetup(context) }
    // Where launch goes: setup until it's done, then Home.
    val start = remember {
        when {
            // One setup page; its certificate step opens the certificate screen and comes back.
            needsCertSetup || needsSetupGuide -> Screen.SETUP_GUIDE
            // Set up before usage notes existed: ask once, on the setup guide's own page.
            !UsageStats.asked(context) -> Screen.USAGE_NOTES
            else -> Screen.HOME
        }
    }
    var screen by rememberSaveable { mutableStateOf(start) }
    // Outside [screen], so neither back nor a restored screen gets past the terms.
    var agreed by remember { mutableStateOf(AppSettings.hasAgreedToTerms(context)) }
    // Recommended apps and Connection help open from Home and from Settings; back returns to whichever.
    var backTo by rememberSaveable { mutableStateOf(Screen.HOME) }
    // Which of the car's setting groups Home opened.
    var carGroup by rememberSaveable { mutableStateOf(CarGroup.SCREEN) }
    BackHandler(enabled = agreed && screen != Screen.HOME) {
        screen = when (screen) {
            // The same place their own back arrows go: Home or Settings, whichever opened them.
            Screen.HELP, Screen.LOGS, Screen.CAR_PREVIEW, Screen.RECOMMENDED_APPS -> backTo
            Screen.CERT_SETUP -> if (AppSettings.hasSeenPermissionsSetup(context)) Screen.HOME else Screen.SETUP_GUIDE
            else -> Screen.HOME
        }
    }

    // The guide asks for this now, but anyone who finished it before that never saw the page.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    // Reads the certificate once in the background, so Settings has it ready when opened.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { CertSummary.read(context) } }
    }
    LaunchedEffect(agreed) {
        if (agreed && !needsSetupGuide &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // On a debug build, Home's yellow header runs up behind the status bar, whose icons then go dark.
    val debugHeader = BuildConfig.DEV_BUILD && agreed && screen == Screen.HOME
    val view = LocalView.current
    val darkTheme = gearslipDark()
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = debugHeader || !darkTheme
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // The theme's background, not transparent: the activity handles light/dark switches itself,
        // so the window behind keeps the colour it started with. After a switch to dark, that
        // showed here as a light strip under white status bar icons.
        Spacer(
            Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .background(if (debugHeader) DebugYellow else MaterialTheme.colorScheme.background),
        )

        // In landscape, keep clear of the camera cutout and a side navigation bar.
        Column(
            Modifier
                .weight(1f)
                .consumeWindowInsets(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            androidx.compose.runtime.CompositionLocalProvider(LocalOpenCertSetup provides { screen = Screen.CERT_SETUP }) {
                if (!agreed) TermsScreen(onAgree = { agreed = true }) else when (screen) {
                    Screen.HOME -> HomeScreen(
                        onOpenHelp = { backTo = Screen.HOME; screen = Screen.HELP },
                        onOpenUsageNotes = { carGroup = CarGroup.USAGE; screen = Screen.CAR_GROUP },
                        onOpenCarPreview = { backTo = Screen.HOME; screen = Screen.CAR_PREVIEW },
                        onOpenLogs = { backTo = Screen.HOME; screen = Screen.LOGS },
                        onDisconnect = onDisconnect,
                        onOpenRecommendedApps = { backTo = Screen.HOME; screen = Screen.RECOMMENDED_APPS },
                        onReplaySetup = { screen = Screen.SETUP_GUIDE },
                        onOpenMakeApp = { screen = Screen.MAKE_APP },
                        onOpenCarGroup = {
                            if (it == CarGroup.PLACES) {
                                screen = Screen.SAVED_PLACES
                            } else {
                                carGroup = it; screen = Screen.CAR_GROUP
                            }
                        },
                    )
                    Screen.CAR_GROUP -> CarGroupScreen(
                        carGroup,
                        onBack = { screen = Screen.HOME },
                        onOpenRecommendedApps = { backTo = Screen.CAR_GROUP; screen = Screen.RECOMMENDED_APPS },
                        onReplayTutorial = { screen = Screen.SETUP_GUIDE },
                    )
                    Screen.LOGS -> LogsScreen(onBack = { screen = backTo })
                    Screen.RECOMMENDED_APPS -> RecommendedAppsScreen(onBack = { screen = backTo })
                    Screen.MAKE_APP -> MakeAppScreen(onBack = { screen = Screen.HOME })
                    Screen.SAVED_PLACES -> SavedPlacesScreen(onBack = { screen = Screen.HOME })
                    Screen.CAR_PREVIEW -> CarPreviewScreen(onBack = { screen = backTo })
                    Screen.HELP -> HelpScreen(
                        onBack = { screen = backTo },
                        onRequestCallScreening = onRequestCallScreening,
                    )
                    Screen.CERT_SETUP -> CertSetupScreen(
                        onDone = {
                            screen = if (AppSettings.hasSeenPermissionsSetup(context)) Screen.HOME else Screen.SETUP_GUIDE
                        },
                    )
                    Screen.SETUP_GUIDE -> SetupChecklistScreen(
                        onOpenCertSetup = { screen = Screen.CERT_SETUP },
                        onRequestCallScreening = onRequestCallScreening,
                        onDone = { screen = Screen.HOME },
                    )
                    Screen.USAGE_NOTES -> SetupGuideScreen(
                        onRequestCallScreening = onRequestCallScreening,
                        onDone = { screen = Screen.HOME },
                        onlyUsageNotes = true,
                    )
                }
            }
        }
        // A car keyboard is open: offer the phone's own, for a passenger. In the car preview it is
        // the only keyboard, since the preview draws none of its own.
        PhoneTypingBar()
    }
}
