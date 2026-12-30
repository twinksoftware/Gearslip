package app.seb3thehacker.gearslip.ui

import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.R
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.AppSettings
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.CertDownloader
import app.seb3thehacker.gearslip.CertProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Where the certificate comes from: the aasdk project's download, a link, a file, or one made
 * here. The app ships none. Skipping leaves a throwaway self-signed one, which a car rejects.
 */
@Composable
fun CertSetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    var downloadState by remember { mutableStateOf<DownloadState>(DownloadState.Idle) }
    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var linkDialog by remember { mutableStateOf<LinkRequest?>(null) }
    var generating by remember { mutableStateOf(false) }
    var generateError by remember { mutableStateOf<String?>(null) }
    // Only with nothing loaded: a car rejects a generated one, so it never stands in for another.
    val canGenerate = remember { !CertProvider.hasAnyCert(context) }
    // What to say once a link, a file or Generate has put a certificate in.
    var added by remember { mutableStateOf<Int?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingUri = uri
    }

    // What is loaded already, so the screen doesn't read as if there were nothing.
    val loaded by produceState<CertProvider.Kind?>(null) {
        value = withContext(Dispatchers.Default) { runCatching { CertProvider.loadSupplied(context)?.kind }.getOrNull() }
    }
    // Without the download, the other ways are the only ones, so they start open.
    var otherWays by rememberSaveable { mutableStateOf(BuildConfig.FDROID) }

    val installed = added != null || downloadState is DownloadState.Success

    fun download() {
        downloadState = DownloadState.Loading
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { CertProvider.downloadAndImport(context) }
            }
            downloadState = result.fold(
                onSuccess = { DownloadState.Success(it.certificate.subjectX500Principal.name) },
                onFailure = {
                    DownloadState.Error(
                        if (it is CertDownloader.Unreachable) resources.getString(R.string.cert_unreachable)
                        else it.message ?: "Unknown error",
                    )
                },
            )
        }
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                stringResource(R.string.certsetup_title),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(8.dp))
            if (!installed) {
                val status = if (canGenerate) R.string.certsetup_none else when (loaded) {
                    CertProvider.Kind.DOWNLOADED -> R.string.certsetup_loaded_aasdk
                    CertProvider.Kind.IMPORTED -> R.string.certsetup_loaded_imported
                    CertProvider.Kind.ADB_STAGED -> R.string.certsetup_loaded_adb
                    CertProvider.Kind.GENERATED -> R.string.certsetup_loaded_generated
                    else -> null
                }
                if (status != null) {
                    Text(
                        stringResource(status),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }
            Text(
                if (installed) {
                    stringResource(R.string.certsetup_ready)
                } else {
                    stringResource(R.string.certsetup_own)
                },
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(32.dp))

            if (installed) {
                Text(
                    stringResource(added ?: R.string.certsetup_installed),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                // A downloaded certificate works in most cars, not all: say where to go when it doesn't.
                if (added == null) {
                    Text(
                        stringResource(R.string.certsetup_installed_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Spacer(Modifier.height(20.dp))
                Button(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.certsetup_continue))
                }
                Spacer(Modifier.height(40.dp))
                return@Column
            }

            Text(
                stringResource(R.string.certsetup_works),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))

            if (!BuildConfig.FDROID) {
                when (downloadState) {
                    is DownloadState.Idle -> {
                        Button(
                            onClick = ::download,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                        ) {
                            Text(stringResource(R.string.cert_download))
                        }
                        Text(
                            stringResource(R.string.certsetup_aasdk_sub),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }

                    is DownloadState.Loading -> {
                        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp), contentAlignment = Alignment.Center) {
                            DownloadingRow {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text(stringResource(R.string.cert_downloading), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }

                    is DownloadState.Success -> Unit // handled above via `installed`

                    is DownloadState.Error -> {
                        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    stringResource(R.string.certsetup_failed),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Text(
                                    (downloadState as DownloadState.Error).message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Button(onClick = ::download, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.certsetup_retry))
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                TextButton(onClick = { otherWays = !otherWays }) {
                    Text(stringResource(R.string.certsetup_other_ways))
                    Icon(if (otherWays) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null)
                }
            }
            if (otherWays) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { linkDialog = LinkRequest() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text(stringResource(R.string.cert_link_add)) }
                Text(
                    stringResource(R.string.cert_link_add_sub),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(16.dp))

                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text(stringResource(R.string.cert_import)) }
                Text(
                    stringResource(if (BuildConfig.FDROID) R.string.certsetup_import_plain else R.string.certsetup_import_sub),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(16.dp))

                if (canGenerate) {
                    OutlinedButton(
                        onClick = {
                            generating = true
                            generateError = null
                            scope.launch {
                                val result = withContext(Dispatchers.Default) { runCatching { CertProvider.generate(context) } }
                                generating = false
                                result.onSuccess { added = R.string.cert_generated }
                                    .onFailure { generateError = resources.getString(R.string.cert_generate_failed, it.message.orEmpty()) }
                            }
                        },
                        enabled = !generating,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) { Text(stringResource(if (generating) R.string.cert_generating else R.string.cert_generate)) }
                    Text(
                        generateError ?: stringResource(R.string.cert_generate_sub),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        color = if (generateError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }
            Spacer(Modifier.height(16.dp))

            OutlinedButton(
                onClick = {
                    if (canGenerate) AppSettings.setSkippedCertSetup(context)
                    onDone()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                Text(stringResource(if (canGenerate) R.string.certsetup_skip else R.string.certsetup_keep))
            }
            if (canGenerate) {
                Text(
                    stringResource(R.string.certsetup_skip_note),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            Spacer(Modifier.height(40.dp))
        }
    }

    linkDialog?.let { request ->
        LinkDialog(request, onDismiss = { linkDialog = null }) {
            linkDialog = null
            added = R.string.cert_imported
        }
    }

    pendingUri?.let { uri ->
        PasswordDialog(
            onDismiss = { pendingUri = null },
            onConfirm = { password, reportError ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { CertProvider.importFrom(context, uri, password) }
                    }
                    result.onSuccess {
                        pendingUri = null
                        added = R.string.cert_imported
                    }.onFailure {
                        reportError(resources.getString(R.string.cert_import_failed))
                    }
                }
            },
        )
    }
}

/** A tight horizontal row for the inline stringResource(R.string.cert_downloading) spinner state. */
@Composable
private fun DownloadingRow(content: @Composable RowScope.() -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

private sealed class DownloadState {
    data object Idle : DownloadState()
    data object Loading : DownloadState()
    data class Success(val subjectName: String) : DownloadState()
    data class Error(val message: String) : DownloadState()
}

@Composable
private fun PasswordDialog(onDismiss: () -> Unit, onConfirm: (String, (String) -> Unit) -> Unit) {
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cert_password_title)) },
        text = {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it; error = null },
                singleLine = true,
                label = { Text(stringResource(R.string.cert_password)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                isError = error != null,
                supportingText = { Text(error ?: stringResource(R.string.cert_password_hint)) },
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(password) { error = it } }) { Text(stringResource(R.string.cert_import_button)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
