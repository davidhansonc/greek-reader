package app.greekreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.greekreader.data.AiClient
import app.greekreader.data.AiSettings
import app.greekreader.data.KeysBackup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    ai: AiSettings,
    backup: KeysBackup,
    bookmarkSyncError: String?,
    correctionCount: Int,
    onCorrections: () -> Unit,
    onBack: () -> Unit,
) {
    var key by remember { mutableStateOf(ai.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(ai.model) }
    var status by remember { mutableStateOf<String?>(null) }
    var ghToken by remember { mutableStateOf(ai.githubToken) }
    var showToken by remember { mutableStateOf(false) }
    var ghRepo by remember { mutableStateOf(ai.githubRepo) }
    var ghStatus by remember { mutableStateOf<String?>(null) }
    var backupName by remember { mutableStateOf<String?>(null) }
    var backupStatus by remember { mutableStateOf<Pair<String, Boolean>?>(null) }   // message, is error
    val scope = rememberCoroutineScope()

    fun save() {
        val changed = ai.apiKey != key || ai.model != model || ai.githubToken != ghToken || ai.githubRepo != ghRepo
        ai.apiKey = key
        ai.model = model
        ai.githubToken = ghToken
        ai.githubRepo = ghRepo
        if (changed) backup.updateLater()       // keep the backup file in step
    }
    fun reload() {
        key = ai.apiKey; model = ai.model; ghToken = ai.githubToken; ghRepo = ai.githubRepo
    }
    LaunchedEffect(Unit) { backupName = withContext(Dispatchers.IO) { backup.fileName() } }

    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u ->
        if (u == null) return@rememberLauncherForActivityResult
        save()
        scope.launch {
            backup.saveTo(u)
                .onSuccess { name -> backupName = name; backupStatus = "Saved to $name. It will be kept up to date." to false }
                .onFailure { backupStatus = (it.message ?: "Couldn't write the file.") to true }
        }
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u == null) return@rememberLauncherForActivityResult
        scope.launch {
            backup.restoreFrom(u)
                .onSuccess { msg ->
                    reload()
                    backup.updateLater()
                    backupName = withContext(Dispatchers.IO) { backup.fileName() }
                    backupStatus = msg to false
                }
                .onFailure { backupStatus = (it.message ?: "Couldn't read the file.") to true }
        }
    }
    // Also save when leaving by the system back gesture.
    DisposableEffect(Unit) { onDispose { save() } }

    ScreenScaffold(title = "Settings", onBack = { save(); onBack() }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("AI help (Translate, Parse, Define, Explain, AI search)", style = MaterialTheme.typography.titleMedium)
            Text(
                "Select text in the reader to translate, parse, define or explain it with Claude, or ask questions " +
                    "about an author's works with AI search. " +
                    "This uses your own Anthropic API key and is billed to your account. " +
                    "Create a key in the Claude Console at platform.claude.com.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = key,
                onValueChange = { key = it.trim(); status = null },
                label = { Text("Anthropic API key") },
                placeholder = { Text("sk-ant-…") },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                trailingIcon = {
                    TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "The key is stored only on this device, in the app's private storage, and is not included in Android's " +
                    "backups. To keep it through an uninstall, use the backup file below.",
                style = MaterialTheme.typography.bodySmall,
            )

            Text("Model", style = MaterialTheme.typography.titleSmall)
            AiSettings.MODELS.forEach { (id, label) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = model == id, onClick = { model = id; status = null }, role = Role.RadioButton)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = model == id, onClick = null)
                    Text(label, Modifier.padding(start = 12.dp))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { save(); status = "Saved." }) { Text("Save") }
                OutlinedButton(
                    enabled = key.isNotBlank(),
                    onClick = {
                        save()
                        status = "Testing…"
                        scope.launch {
                            status = try {
                                AiClient(key, model).test()
                                "Key works with $model."
                            } catch (e: Exception) {
                                e.message ?: e.toString()
                            }
                        }
                    },
                ) { Text("Test key") }
                if (key.isNotBlank()) {
                    TextButton(onClick = { key = ""; save(); status = "Key removed." }) { Text("Remove") }
                }
            }
            status?.let { Text(it) }

            HorizontalDivider()
            Text(
                "When you use these actions, the selected text, the passage around it and the work's title are " +
                    "sent to Anthropic. AI search sends your question, the list of the author's works, and the passages " +
                    "Claude searches for and reads. Nothing else from the app is sent.",
                style = MaterialTheme.typography.bodySmall,
            )

            HorizontalDivider()
            Text("GitHub", style = MaterialTheme.typography.titleMedium)
            Text(
                "With a token, your bookmarks are also saved to bookmarks.json in this repo (each change is a " +
                    "commit marked [skip ci], so no APK build), and a new install gets them back. Use a fine-grained " +
                    "token for this one repo with Contents: read and write.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = ghToken,
                onValueChange = { ghToken = it.trim(); ghStatus = null },
                label = { Text("GitHub token") },
                placeholder = { Text("github_pat_…") },
                singleLine = true,
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                trailingIcon = {
                    TextButton(onClick = { showToken = !showToken }) { Text(if (showToken) "Hide" else "Show") }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = ghRepo,
                onValueChange = { ghRepo = it.trim(); ghStatus = null },
                label = { Text("Repository (owner/name)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { save(); ghStatus = "Saved." }) { Text("Save") }
                if (ghToken.isNotBlank()) {
                    TextButton(onClick = { ghToken = ""; save(); ghStatus = "Token removed." }) { Text("Remove") }
                }
            }
            ghStatus?.let { Text(it) }
            if (ghToken.isNotBlank() && bookmarkSyncError != null) {
                Text("Bookmarks sync: $bookmarkSyncError", color = MaterialTheme.colorScheme.error)
            }

            HorizontalDivider()
            Text("Backup file", style = MaterialTheme.typography.titleMedium)
            Text(
                "The API key and GitHub token are erased if the app is uninstalled. Save them to a file on the phone " +
                    "(e.g. Documents) and restore from it after reinstalling. Installing a new APK over the old one " +
                    "keeps them anyway. Restore also reads the Greek Bible app's backup file.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                backupName?.let { "Kept up to date in: $it" } ?: "No backup file yet.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { backupStatus = null; saveFile.launch(KeysBackup.SUGGESTED_NAME) }) {
                    Text("Save backup file…")
                }
                OutlinedButton(onClick = { backupStatus = null; openFile.launch(arrayOf("application/json", "text/plain", "*/*")) }) {
                    Text("Restore…")
                }
            }
            if (backupName != null) {
                TextButton(onClick = {
                    backup.forget(); backupName = null
                    backupStatus = "The file is kept, but no longer updated." to false
                }) { Text("Stop updating the file") }
            }
            backupStatus?.let { (msg, bad) ->
                Text(msg, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
            Text(
                "The file holds the key and token in plain text: keep it on the phone, not in a shared or synced folder.",
                style = MaterialTheme.typography.bodySmall,
            )

            HorizontalDivider()
            Text("Text corrections", style = MaterialTheme.typography.titleMedium)
            Text(
                "Select wrong text in the reader and choose Fix. Your fixes show on top of the library text. " +
                    "Export them to add to the project's corrections file.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(onClick = onCorrections) {
                Text(if (correctionCount == 0) "View corrections" else "View corrections ($correctionCount)")
            }
        }
    }
}
