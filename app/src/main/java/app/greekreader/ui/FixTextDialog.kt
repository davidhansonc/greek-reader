package app.greekreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.greekreader.data.CorrectionKind
import app.greekreader.data.Passage

/** What the reader picked to fix: a selection inside one passage of the library text. */
data class FixTarget(
    val passage: Passage,       // unpatched, as stored in greek.db
    val selection: String,
    val offsets: List<Int>,     // every place the selection occurs in the passage
    val citation: String,       // e.g. "1.5"
)

/** Edit a selection. Asks which occurrence when the selection appears more than once in the passage. */
@Composable
fun FixTextDialog(
    target: FixTarget,
    onDismiss: () -> Unit,
    onSave: (corrected: String, occurrence: Int, kind: CorrectionKind, note: String) -> Unit,
) {
    var corrected by remember { mutableStateOf(target.selection) }
    var occurrence by remember { mutableIntStateOf(0) }
    var kind by remember { mutableStateOf(CorrectionKind.TYPO) }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Fix text · ${target.citation}") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Library text", style = MaterialTheme.typography.labelMedium)
                Text(target.selection, fontFamily = GreekFont, fontSize = 20.sp)

                if (target.offsets.size > 1) {
                    Text(
                        "This appears ${target.offsets.size} times in ${target.citation}. Which one?",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    target.offsets.forEachIndexed { i, at ->
                        Choice(selected = occurrence == i, onClick = { occurrence = i }) {
                            Text(snippet(target.passage.text, at, target.selection.length), fontFamily = GreekFont)
                        }
                    }
                }

                OutlinedTextField(
                    value = corrected,
                    onValueChange = { corrected = it },
                    label = { Text("Corrected") },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = GreekFont, fontSize = 20.sp),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("Kind", style = MaterialTheme.typography.labelMedium)
                CorrectionKind.entries.forEach { k ->
                    Choice(selected = kind == k, onClick = { kind = k }) {
                        Column {
                            Text(k.label)
                            Text(k.hint, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    placeholder = { Text("e.g. checked against OCT") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = corrected.trim() != target.selection,
                onClick = { onSave(corrected.trim(), occurrence, kind, note) },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Choice(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 8.dp)) { content() }
    }
}

/** "…words before [selection] words after…" with the selection in bold. */
private fun snippet(text: String, at: Int, len: Int) = buildAnnotatedString {
    val from = (at - 20).coerceAtLeast(0)
    val to = (at + len + 20).coerceAtMost(text.length)
    if (from > 0) append("…")
    append(text.substring(from, at))
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(at, at + len)) }
    append(text.substring(at + len, to))
    if (to < text.length) append("…")
}
