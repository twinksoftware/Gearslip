package app.seb3thehacker.gearslip.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.assistant.*
import app.seb3thehacker.gearslip.car.CarAssistant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun HomeAssistantSettingsRow() {
    val config by AssistantSettings.config.collectAsState()
    var open by remember { mutableStateOf(false) }
    SettingsRow(stringResource(R.string.ha_assistant), Modifier.clickable { open = true },
        subtitle = stringResource(modeLabel(config.mode)))
    if (open) HomeAssistantDialog(config) { open = false }
}

private fun modeLabel(mode: AssistantMode) = when (mode) {
    AssistantMode.BUILT_IN -> R.string.ha_builtin
    AssistantMode.HOME_ASSISTANT -> R.string.ha_home_assistant
    AssistantMode.HYBRID -> R.string.ha_hybrid
}

private fun voiceLabel(voice: AssistantVoice) = when (voice) {
    AssistantVoice.ANDROID -> R.string.ha_android_tts
    AssistantVoice.HOME_ASSISTANT -> R.string.ha_remote_tts
    AssistantVoice.TEXT_ONLY -> R.string.ha_text_only
}

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
private fun HomeAssistantDialog(initial: AssistantConfig, dismiss: () -> Unit) {
    var config by remember { mutableStateOf(initial) }
    // Empty means keep the existing credential. It is never read into Compose state.
    var token by remember { mutableStateOf("") }
    var clearToken by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var agents by remember { mutableStateOf(emptyList<HomeAssistantBackend.Choice>()) }
    var pipelines by remember { mutableStateOf(emptyList<HomeAssistantBackend.Choice>()) }
    val scope = rememberCoroutineScope()
    val window = LocalContext.current.activity()?.window
    DisposableEffect(window) {
        val alreadySecure = window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_SECURE) != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (!alreadySecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    val savedMessage = stringResource(R.string.ha_saved)
    val connectedMessage = stringResource(R.string.ha_connected)
    val failedMessage = stringResource(R.string.ha_save_failed)
    val clearedMessage = stringResource(R.string.ha_history_cleared)
    fun save(test: Boolean) {
        busy = true
        status = ""
        scope.launch {
            try {
                if (config.mode != AssistantMode.BUILT_IN || test) HomeAssistantBackend.validateUrl(config.url)
                AssistantSettings.save(config.copy(url = config.url.trim(), agent = config.agent.trim(), language = config.language.trim(), pipeline = config.pipeline.trim()),
                    if (clearToken) "" else token.takeIf { it.isNotBlank() })
                token = ""; clearToken = false
                if (test) {
                    val found = withContext(Dispatchers.IO) { HomeAssistantBackend(AssistantSettings.config.value, AssistantSettings.token()).discover() }
                    agents = found.agents; pipelines = found.pipelines
                    status = connectedMessage
                } else status = savedMessage
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: AssistantFailure) { status = e.message.orEmpty()
            } catch (_: Exception) { status = failedMessage
            } finally { busy = false }
        }
    }
    AlertDialog(
        properties = androidx.compose.ui.window.DialogProperties(securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn),
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(stringResource(R.string.ha_assistant)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SelectSetting(stringResource(R.string.ha_backend), AssistantMode.entries.map { it to stringResource(modeLabel(it)) }, config.mode) { config = config.copy(mode = it) }
                Text(stringResource(R.string.ha_mode_note), style = MaterialTheme.typography.bodySmall)
                if (config.mode != AssistantMode.BUILT_IN) {
                    Field(R.string.ha_url, config.url, busy, KeyboardType.Uri) { config = config.copy(url = it) }
                    OutlinedTextField(token, { token = it; clearToken = false }, enabled = !busy,
                        label = { Text(stringResource(R.string.ha_token)) },
                        supportingText = { Text(stringResource(R.string.ha_token_note)) },
                        visualTransformation = PasswordVisualTransformation(), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                    Row { Checkbox(clearToken, { clearToken = it }, enabled = !busy); Text(stringResource(R.string.ha_remove_token)) }
                    Text(stringResource(R.string.ha_transport_note), style = MaterialTheme.typography.bodySmall)
                    SelectSetting(stringResource(R.string.ha_voice), AssistantVoice.entries.map { it to stringResource(voiceLabel(it)) }, config.voice) { config = config.copy(voice = it) }
                    if (config.voice == AssistantVoice.HOME_ASSISTANT) {
                        Text(stringResource(R.string.ha_pipeline_note), style = MaterialTheme.typography.bodySmall)
                        if (pipelines.isNotEmpty()) SelectSetting(stringResource(R.string.ha_pipeline), pipelines.map { it.id to it.name }, config.pipeline) { config = config.copy(pipeline = it) }
                        Field(R.string.ha_pipeline_id, config.pipeline, busy) { config = config.copy(pipeline = it) }
                    } else {
                        if (agents.isNotEmpty()) SelectSetting(stringResource(R.string.ha_agent), agents.map { it.id to it.name }, config.agent) { config = config.copy(agent = it) }
                        Field(R.string.ha_agent_id, config.agent, busy) { config = config.copy(agent = it) }
                        Field(R.string.ha_language, config.language, busy) { config = config.copy(language = it) }
                    }
                    Field(R.string.ha_prefix, config.prefix, busy) { config = config.copy(prefix = it) }
                    SwitchSetting(R.string.ha_memory, config.memory, !busy) { config = config.copy(memory = it) }
                    SelectSetting(stringResource(R.string.ha_expiry), listOf(1, 5, 10, 30, 60).map { it to "$it min" }, config.sessionMinutes) { config = config.copy(sessionMinutes = it) }
                    SwitchSetting(R.string.ha_followup, config.followUp, !busy) { config = config.copy(followUp = it) }
                    Text(stringResource(R.string.ha_followup_note), style = MaterialTheme.typography.bodySmall)
                    TextButton({ save(true) }, enabled = !busy) { Text(stringResource(R.string.ha_test)) }
                    TextButton({ CarAssistant.cancel(); AssistantSession.reset(); status = clearedMessage }, enabled = !busy) { Text(stringResource(R.string.ha_clear)) }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton({ save(false) }, enabled = !busy) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(dismiss, enabled = !busy) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun Field(label: Int, value: String, busy: Boolean, keyboard: KeyboardType = KeyboardType.Text, change: (String) -> Unit) {
    OutlinedTextField(value, change, enabled = !busy, label = { Text(stringResource(label)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard), modifier = Modifier.fillMaxWidth())
}

@Composable
private fun SwitchSetting(label: Int, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label), Modifier.weight(1f)); Switch(checked, change, enabled = enabled)
    }
}

@Composable
private fun <T> SelectSetting(label: String, choices: List<Pair<T, String>>, selected: T, change: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton({ expanded = true }) { Text("$label: ${choices.firstOrNull { it.first == selected }?.second ?: selected}") }
        DropdownMenu(expanded, { expanded = false }) {
            choices.forEach { (value, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { change(value); expanded = false }) }
        }
    }
}
