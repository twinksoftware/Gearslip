package app.seb3thehacker.gearslip.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.R

/** Opens certificate setup, from anywhere that finds Android Auto has no certificate to use. */
internal val LocalOpenCertSetup = staticCompositionLocalOf<() -> Unit> { {} }

/** Asked before Android Auto goes ahead with no certificate. */
@Composable
internal fun NeedCertDialog(onDismiss: () -> Unit, dismissLabel: Int = R.string.cancel, onSkip: () -> Unit = onDismiss) {
    val openSetup = LocalOpenCertSetup.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cert_needed_title)) },
        text = { Text(stringResource(R.string.certsetup_skip_note)) },
        confirmButton = { TextButton(onClick = { onDismiss(); openSetup() }) { Text(stringResource(R.string.cert_needed_set_up)) } },
        dismissButton = { TextButton(onClick = onSkip) { Text(stringResource(dismissLabel)) } },
    )
}
