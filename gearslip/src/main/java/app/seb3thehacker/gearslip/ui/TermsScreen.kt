package app.seb3thehacker.gearslip.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.AppSettings
import app.seb3thehacker.gearslip.R

/**
 * The safety note and the no-warranty terms, which the phone app asks everyone to agree to once,
 * before setup or Home. A car still connects without it: someone who only plugs in must not lose
 * the map mid-drive, and the car screen has a warning of its own.
 *
 * The privacy policy is linked to read, not agreed to: reading it isn't consent to anything.
 */
@Composable
internal fun TermsScreen(onAgree: () -> Unit) {
    val context = LocalContext.current
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        Text(
            stringResource(R.string.terms_title), color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val body = MaterialTheme.typography.bodyLarge
                val color = MaterialTheme.colorScheme.onBackground
                Text(stringResource(R.string.guide_safety_body), color = color, style = body)
                Text(stringResource(R.string.terms_driver), color = color, style = body)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(stringResource(R.string.setup_disclaimer), color = color, style = body)
                Text(stringResource(R.string.terms_translation), color = color, style = body)
                Column {
                    TextButton(onClick = { GearslipLinks.open(context, GearslipLinks.LICENSE) }) {
                        Text(stringResource(R.string.terms_license))
                    }
                    TextButton(onClick = { GearslipLinks.open(context, GearslipLinks.PRIVACY) }) {
                        Text(stringResource(R.string.privacy_policy))
                    }
                }
            }
            if (scroll.canScrollBackward) ScrollShadow(Modifier.align(Alignment.TopCenter), fromTop = true)
            if (scroll.canScrollForward) ScrollShadow(Modifier.align(Alignment.BottomCenter), fromTop = false)
        }
        PagerFooter(
            stringResource(R.string.terms_agree),
            onNext = {
                AppSettings.setAgreedToTerms(context)
                onAgree()
            },
            onBack = null,
        )
    }
}
