package app.greekreader.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.greekreader.data.AiAction
import app.greekreader.data.AiClient
import app.greekreader.data.AiRequest
import app.greekreader.data.AiSettings
import app.greekreader.data.DictEntries
import app.greekreader.data.EnglishHit
import app.greekreader.data.Library
import app.greekreader.data.Parsing
import app.greekreader.data.ReadingPrefs
import app.greekreader.data.WordParse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The Reference panel's parts shared by the phone (LexiconSheet.kt) and the Mac (desktop ui/LexiconPanel.kt):
// the word box, the tabs (Parsing first, then Logeion's dictionaries), the Parsing tab, English results.

/** The tab name of the parsing view (the dictionaries' tabs are named by Logeion). */
const val PARSING_TAB = "Parsing"

/** Open book, the Greek Bible app's Reference icon (the reading screen's top bar). */
val bookVector: ImageVector by lazy {
    ImageVector.Builder(name = "Book", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineJoin = StrokeJoin.Round, strokeLineCap = StrokeCap.Round) {
            moveTo(12f, 6.5f)
            curveTo(10f, 5f, 7f, 4.5f, 3.5f, 5f)
            verticalLineToRelative(13.5f)
            curveTo(7f, 18f, 10f, 18.5f, 12f, 20f)
            curveTo(14f, 18.5f, 17f, 18f, 20.5f, 18.5f)
            verticalLineTo(5f)
            curveTo(17f, 4.5f, 14f, 5f, 12f, 6.5f)
            close()
            moveTo(12f, 6.5f)
            verticalLineTo(20f)
        }
    }.build()
}

/** The word box: Greek (parsing + dictionaries) or English (Greek words with that meaning). */
@Composable
fun ReferenceInput(state: LexState, onChange: (LexState) -> Unit) {
    var text by remember(state.selection) {
        mutableStateOf(if (Parsing.isEnglish(state.selection)) state.selection.trim() else Parsing.greekWords(state.selection).joinToString(" "))
    }
    fun go() { if (text.isNotBlank()) onChange(LexState(text.trim())) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            placeholder = { Text("Greek or English word") },
            textStyle = MaterialTheme.typography.titleMedium.copy(fontFamily = GreekFont),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { go() }),
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { go() }) { Text("Look up") }
    }
}

/**
 * Tabs and their content: Parsing, then each dictionary Logeion has for the open headword (or one tab saying
 * where Logeion is). [entryView] shows a dictionary's entries (a web view, different on phone and Mac).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReferenceBody(
    state: LexState,
    lookup: Lookup,
    retry: () -> Unit,
    library: Library,
    prefs: ReadingPrefs,
    onChange: (LexState) -> Unit,
    modifier: Modifier,
    tabColor: Color,
    ai: AiSettings? = null,
    entryView: @Composable (DictEntries, Modifier) -> Unit,
) {
    if (Parsing.isEnglish(state.selection)) {
        EnglishView(state.selection, library, modifier, ai) { lemma -> onChange(LexState(lemma, dict = PARSING_TAB)) }
        return
    }
    if (state.selection.isBlank()) {
        Box(modifier) {
            Text("Tap a word in the text to see its parsing and dictionary entries, or type a Greek or English word above.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val dicts = (lookup as? Lookup.Found)?.dicts.orEmpty()
    val status = when (lookup) {                         // a tab for Logeion while it has no dictionaries to show
        Lookup.Busy -> "Logeion…"
        is Lookup.Failed, is Lookup.NotFound -> "Logeion"
        is Lookup.Found -> null
    }
    val names = listOf(PARSING_TAB) + dicts.map { it.dict } + listOfNotNull(status)
    val wanted = state.dict ?: prefs.lexDict ?: PARSING_TAB
    val cur: DictEntries? = if (wanted == PARSING_TAB) null else dicts.firstOrNull { it.dict == wanted } ?: dicts.firstOrNull()
    val index = when {
        wanted == PARSING_TAB -> 0
        cur != null -> 1 + dicts.indexOf(cur)
        else -> names.size - 1                           // the Logeion status tab
    }
    Column(modifier) {
        ScrollableTabRow(selectedTabIndex = index, edgePadding = 0.dp, containerColor = tabColor) {
            names.forEachIndexed { i, d ->
                Tab(
                    selected = i == index,
                    onClick = {
                        if (d == status) { onChange(state.copy(dict = "\u0000logeion", y = 0)); return@Tab }
                        prefs.lexDict = d
                        onChange(state.copy(dict = d, y = 0))
                    },
                    text = { Text(d.removeSuffix(" 2024")) },
                )
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                index == 0 -> ParsingView(state, library, Modifier.fillMaxSize(),
                    onLemma = { l -> onChange(state.copy(word = l, heads = (state.heads ?: emptyList()).let { if (l in it) it else it + l }, y = 0)) },
                    onForm = { f -> onChange(LexState(f, dict = PARSING_TAB)) })
                cur != null -> entryView(cur, Modifier.fillMaxSize())
                lookup is Lookup.Busy -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                lookup is Lookup.Failed -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(lookup.message, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = retry) { Text("Try again") }
                }
                else -> Text(
                    "Logeion has no entry for ${state.word ?: ""}. The Parsing tab has its forms.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The Parsing tab: the looked-up word(s)' analyses, then every form of the open headword in the library. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ParsingView(state: LexState, library: Library, modifier: Modifier, onLemma: (String) -> Unit, onForm: (String) -> Unit) {
    var parses by remember(state.selection) { mutableStateOf<List<WordParse>?>(null) }
    var sections by remember(state.word) { mutableStateOf<List<Parsing.Section>?>(null) }
    LaunchedEffect(state.selection) {
        parses = withContext(Dispatchers.IO) { Parsing.greekWords(state.selection).map { library.parse(it) } }
    }
    LaunchedEffect(state.word) {
        val w = state.word ?: return@LaunchedEffect
        sections = withContext(Dispatchers.IO) { Parsing.paradigm(library.lemmaForms(w), w) }
    }
    val colors = MaterialTheme.colorScheme
    val mine = parses.orEmpty().map { it.found }.toSet()
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Spacer(Modifier.height(4.dp))
        if (!library.hasParses) {
            Text("This library has no parsing yet. Update the library (Settings) to get it.", color = colors.onSurfaceVariant)
            return@Column
        }
        val ps = parses
        if (ps == null) { CircularProgressIndicator(); return@Column }
        for (p in ps) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(p.word, fontFamily = GreekFont, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                if (p.how == "spelling") Text("as ${p.found}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (p.n > 0) Text("${p.n}× in the library", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (p.hits.isEmpty()) Text("No parsing found for this form.", color = colors.onSurfaceVariant)
            p.hits.groupBy { it.lemma }.forEach { (lemma, hs) ->
                val on = lemma == state.word
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (on) colors.primary.copy(alpha = 0.08f) else Color.Transparent,
                    modifier = Modifier.fillMaxWidth()
                        .border(1.dp, if (on) colors.primary else colors.outlineVariant, RoundedCornerShape(10.dp))
                        .clickable { if (!on) onLemma(lemma) },
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(lemma, fontFamily = GreekFont, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = colors.primary)
                        hs.forEach { h ->
                            Row {
                                Text(Parsing.describe(h.code), modifier = Modifier.weight(1f))
                                if (h.dial.isNotEmpty()) Text(h.dial, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            }
        }
        val w = state.word
        if (w != null) {
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text("ALL FORMS OF ", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Text(w, fontFamily = GreekFont, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = colors.primary)
                Text("  in the library", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            val ss = sections
            when {
                ss == null -> CircularProgressIndicator()
                ss.isEmpty() -> Text("No forms of $w in the parsing data.", color = colors.onSurfaceVariant)
                else -> ss.forEach { s ->
                    Text(s.title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                    s.list?.let { FormList(it, mine, onForm) }
                    s.tables.forEach { t -> FormTable(t, mine, onForm) }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormList(forms: List<String>, mine: Set<String>, onForm: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        forms.forEachIndexed { i, f -> FormText(f + if (i < forms.size - 1) "," else "", f in mine) { onForm(f) } }
    }
}

@Composable
private fun FormText(label: String, mine: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(5.dp),
        color = if (mine) colors.primary else Color.Transparent,
        contentColor = if (mine) colors.onPrimary else colors.onSurface,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(label, fontFamily = GreekFont, fontSize = 17.sp, modifier = Modifier.padding(horizontal = 3.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormTable(t: Parsing.Table, mine: Set<String>, onForm: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.width(48.dp))
            t.cols.forEach { c ->
                Text(c, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
            }
        }
        t.rows.forEach { (head, cells) ->
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(head, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = Modifier.width(48.dp).padding(top = 3.dp))
                cells.forEach { forms ->
                    Box(Modifier.weight(1f)) {
                        if (forms.isEmpty()) Text("–", color = colors.onSurfaceVariant)
                        else FlowRow { forms.forEachIndexed { i, f -> FormText(f + if (i < forms.size - 1) "," else "", f in mine) { onForm(f) } } }
                    }
                }
            }
        }
    }
}

/**
 * English: an AI Translate button (English -> Koine Greek; tap a word to look it up); then the Greek words LSJ
 * renders with its words, best first; tap one to look it up.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EnglishView(query: String, library: Library, modifier: Modifier, ai: AiSettings? = null, onPick: (String) -> Unit) {
    var hits by remember(query) { mutableStateOf<List<EnglishHit>?>(null) }
    LaunchedEffect(query) { hits = withContext(Dispatchers.IO) { library.english(query) } }
    var greek by remember(query) { mutableStateOf<Result<String>?>(null) }
    var asked by remember(query) { mutableStateOf(false) }
    if (asked && ai != null && ai.hasKey) LaunchedEffect(query) {
        greek = runCatching { AiClient(ai.apiKey, ai.model).run(AiRequest(AiAction.Translate, query.trim(), "", "")) }
    }
    val colors = MaterialTheme.colorScheme
    Column(modifier.verticalScroll(rememberScrollState())) {
        if (ai != null) {
            OutlinedButton(onClick = { asked = true }, enabled = !asked, modifier = Modifier.padding(vertical = 6.dp)) { Text("Translate") }
            val g = greek
            if (asked) {
                when {
                    !ai.hasKey -> Text("Add your Anthropic API key in Settings to use the AI tools.", color = colors.onSurfaceVariant)
                    g == null -> CircularProgressIndicator()
                    g.isFailure -> Text(g.exceptionOrNull()?.message ?: "Translation failed.", color = colors.error)
                    else -> FlowRow {
                        g.getOrThrow().split(Regex("\\s+")).filter { it.isNotBlank() }.forEach { tok ->
                            val w = Regex("[\\p{IsGreek}\\p{M}᾽᾿’ʼ']+").find(tok)?.value?.takeIf { s -> s.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.GREEK } }
                            Text(tok + " ", fontFamily = GreekFont, fontSize = 19.sp,
                                color = if (w != null) colors.primary else colors.onSurface,
                                modifier = if (w != null) Modifier.clickable { onPick(w) } else Modifier)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            HorizontalDivider(color = colors.outlineVariant)
        }
        Text("GREEK FOR “${query.trim()}”", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 6.dp))
        val h = hits
        when {
            !library.hasEnglish -> Text("This library has no English index yet. Update the library (Settings) to get it.", color = colors.onSurfaceVariant)
            h == null -> CircularProgressIndicator()
            h.isEmpty() -> Text("No Greek words found for “${query.trim()}”.", color = colors.onSurfaceVariant)
            else -> h.forEach { x ->
                Column(Modifier.fillMaxWidth().clickable { onPick(x.lemma) }.padding(vertical = 7.dp)) {
                    Text(x.lemma, fontFamily = GreekFont, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = colors.primary)
                    Text(x.gloss, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider(color = colors.outlineVariant)
            }
        }
        Text("Meanings from LSJ (Perseus, CC BY-SA)", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp, bottom = 24.dp))
    }
}
