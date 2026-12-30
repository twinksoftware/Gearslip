package app.seb3thehacker.gearslip.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.R

private const val APP_GUIDE = "${GearslipLinks.SOURCE}/blob/main/docs/BUILDING_APPS.md"
private const val SDK = "https://github.com/twinksoftware/gearslip-sdk"
private const val TEMPLATE = "https://github.com/twinksoftware/gearslip-app-template"

/** In English and not a string resource: it is for the agent, not the reader. */
private val AGENT_PROMPT = """You are helping me build an Android app for the car screen of Gearslip.

Read these first:
- $APP_GUIDE (section "Gearslip apps")
- $SDK (README)

Start from the template: $TEMPLATE

Rules:
- Add the SDK from JitPack (com.github.twinksoftware:gearslip-sdk). Use the latest version in its README.
- Extend GearslipAppService and describe each screen as a list, grid, pane, or message. Show at most 12 items, 4 in a pane, and 2 buttons.
- Use only the built-in icon names. A screen can't draw anything custom or show images.
- Declare the service in the manifest with the BIND_APP permission and version 1.
- Add the Works with Gearslip badge to the README.

Start by asking me what the app should do in the car, then build one screen and show me the code."""

/** How to write a Gearslip app: the steps, the badges, the links and a prompt for an AI agent. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MakeAppScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var showPrompt by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.make_app_title)) },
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
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Text(stringResource(R.string.make_app_intro), style = MaterialTheme.typography.bodyLarge)
            SettingsCard {
                SettingsRow(stringResource(R.string.make_app_sdk_title), subtitle = stringResource(R.string.make_app_sdk_body))
                SettingsDivider()
                SettingsRow(stringResource(R.string.make_app_screen_title), subtitle = stringResource(R.string.make_app_screen_body))
                SettingsDivider()
                SettingsRow(stringResource(R.string.make_app_badge_title), subtitle = stringResource(R.string.make_app_badge_body))
                Badge(R.drawable.works_with_badge_wide, 180.dp, 54.dp, R.string.make_app_badge_wide_note)
                Badge(R.drawable.works_with_badge_flat, 140.dp, 20.dp, R.string.make_app_badge_flat_note)
                Spacer(Modifier.height(16.dp))
            }
            SettingsSection(stringResource(R.string.make_app_links)) {
                LinkRow(R.string.make_app_guide, APP_GUIDE)
                SettingsDivider()
                LinkRow(R.string.make_app_sdk_link, SDK)
                SettingsDivider()
                LinkRow(R.string.make_app_template, TEMPLATE)
            }
            SettingsSection(stringResource(R.string.make_app_agent)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { copyPrompt(context) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) { Text(stringResource(R.string.make_app_prompt_copy)) }
                    FilledTonalButton(
                        onClick = { showPrompt = !showPrompt },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) { Text(stringResource(if (showPrompt) R.string.make_app_prompt_hide else R.string.make_app_prompt_show)) }
                    if (showPrompt) {
                        SelectionContainer {
                            Text(AGENT_PROMPT, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
            Spacer(Modifier.height(0.dp))
        }
    }
}

@Composable
private fun Badge(@DrawableRes image: Int, width: Dp, height: Dp, @StringRes note: Int) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Image(painterResource(image), stringResource(R.string.make_app_badge_description), Modifier.size(width, height))
        Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LinkRow(@StringRes title: Int, url: String) {
    val context = LocalContext.current
    SettingsRow(
        stringResource(title),
        Modifier.clickable { GearslipLinks.open(context, url) },
        trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
    )
}

private fun copyPrompt(context: Context) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Gearslip app prompt", AGENT_PROMPT))
    // Android 13 and later say so themselves.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.make_app_prompt_copied, Toast.LENGTH_SHORT).show()
    }
}
