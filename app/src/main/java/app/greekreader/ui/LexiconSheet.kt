package app.greekreader.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.greekreader.data.DictEntries
import app.greekreader.data.Library
import app.greekreader.data.Logeion
import app.greekreader.data.ReadingPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.text.Normalizer

/**
 * What the Lexicon sheet shows: the selected text, the headwords found in it, the one open,
 * the dictionary tab and the scroll position. Saved with the reader screen, so coming back from
 * a passage cited in an entry shows the entry again, as in the Greek Bible app.
 */
data class LexState(
    val selection: String,
    val heads: List<String>? = null,     // null until the selection's lemmas are looked up
    val word: String? = null,
    val dict: String? = null,
    val y: Int = 0,
) {
    companion object {
        private const val SEP = "\u0001"
        val Saver: Saver<LexState?, String> = Saver(
            save = { s ->
                s?.let {
                    listOf(it.selection, it.heads?.joinToString("\u0002") ?: "\u0003", it.word.orEmpty(),
                        it.dict.orEmpty(), it.y.toString()).joinToString(SEP)
                } ?: ""
            },
            restore = { v ->
                v.split(SEP).takeIf { it.size == 5 }?.let { p ->
                    LexState(
                        selection = p[0],
                        heads = if (p[1] == "\u0003") null else p[1].split("\u0002").filter { it.isNotEmpty() },
                        word = p[2].ifEmpty { null },
                        dict = p[3].ifEmpty { null },
                        y = p[4].toIntOrNull() ?: 0,
                    )
                }
            },
        )
    }
}

private sealed interface Lookup {
    data object Busy : Lookup
    data class Found(val word: String, val dicts: List<DictEntries>) : Lookup
    data class NotFound(val word: String) : Lookup
    data class Failed(val message: String) : Lookup
}

/** Dictionaries whose classical citations (Pl. Lg. 880e) can be linked to the library. */
private val CLASSICAL = setOf("LSJ", "Middle Liddell")

/**
 * "Lexicon" in the reader's selection menu: the selected words' headwords (from greek.db's lemma
 * tables) looked up in Logeion, one tab per dictionary. Citations in the entries, classical and
 * biblical, open the passage in this app ([onCite]); Back returns here with the entry open.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LexiconSheet(
    state: LexState,
    library: Library,
    prefs: ReadingPrefs,
    onChange: (LexState) -> Unit,
    onCite: (work: String, ref: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var lookup by remember(state.selection) { mutableStateOf<Lookup>(Lookup.Busy) }
    var attempt by remember { mutableIntStateOf(0) }

    // 1. The headwords of the selected words.
    LaunchedEffect(state.selection) {
        if (state.heads != null) return@LaunchedEffect
        val heads = withContext(Dispatchers.IO) { headwords(library, state.selection) }
        onChange(state.copy(heads = heads, word = heads.firstOrNull()))
    }

    // 2. The open headword's entries.
    val word = state.word
    LaunchedEffect(word, attempt) {
        if (word == null) {
            if (state.heads?.isEmpty() == true) lookup = Lookup.NotFound("")
            return@LaunchedEffect
        }
        lookup = Lookup.Busy
        lookup = try {
            var found: Lookup = Lookup.NotFound(word)
            for (w in spellings(word, state.selection, first = word == state.heads?.firstOrNull())) {
                val ds = Logeion.entries(w)
                if (ds.isNotEmpty()) { found = Lookup.Found(w, ds); break }
            }
            found
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Lookup.Failed("Could not reach Logeion (${e.message ?: e.javaClass.simpleName}). Check your connection.")
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "LEXICON",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val heads = state.heads
            if (heads != null && heads.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    heads.forEach { h ->
                        FilterChip(
                            selected = h == word,
                            onClick = { if (h != word) onChange(state.copy(word = h, y = 0)) },
                            label = { Text(h, fontFamily = GreekFont, style = MaterialTheme.typography.titleMedium) },
                        )
                    }
                }
            } else if (word != null) {
                Text(word, fontFamily = GreekFont, style = MaterialTheme.typography.titleLarge)
            }

            val height = (LocalConfiguration.current.screenHeightDp * 0.58f).dp
            when (val l = lookup) {
                Lookup.Busy -> Box(Modifier.fillMaxWidth().height(height), Alignment.Center) {
                    CircularProgressIndicator()
                }
                is Lookup.Failed -> Column(
                    Modifier.fillMaxWidth().height(height),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(l.message, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { attempt++ }) { Text("Try again") }
                }
                is Lookup.NotFound -> Box(Modifier.fillMaxWidth().height(height)) {
                    Text(
                        if (l.word.isEmpty()) "Select a Greek word to look it up."
                        else "Logeion has no entry for ${l.word}. Try Open in Logeion, which also parses forms.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is Lookup.Found -> {
                    val wanted = state.dict ?: prefs.lexDict
                    val cur = l.dicts.firstOrNull { it.dict == wanted } ?: l.dicts.first()
                    val index = l.dicts.indexOf(cur)
                    ScrollableTabRow(selectedTabIndex = index, edgePadding = 0.dp) {
                        l.dicts.forEachIndexed { i, d ->
                            Tab(
                                selected = i == index,
                                onClick = {
                                    prefs.lexDict = d.dict
                                    onChange(state.copy(dict = d.dict, y = 0))
                                },
                                text = { Text(d.dict.removeSuffix(" 2024")) },
                            )
                        }
                    }
                    EntryView(
                        entries = cur,
                        y = state.y,
                        modifier = Modifier.fillMaxWidth().height(height),
                        onCite = { w, r, y -> onChange(state.copy(dict = cur.dict, y = y)); onCite(w, r) },
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val site = (lookup as? Lookup.Found)?.word ?: word
                TextButton(
                    enabled = site != null,
                    onClick = {
                        val uri = Uri.parse(Logeion.SITE + Uri.encode(site ?: ""))
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    },
                ) { Text("Open in Logeion ↗") }
                Text(
                    "Logeion, University of Chicago",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** One dictionary's entries in a WebView (assets/lexicon/lexicon.js cleans the HTML and links citations). */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun EntryView(
    entries: DictEntries,
    y: Int,
    modifier: Modifier,
    onCite: (work: String, ref: String, y: Int) -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val page = remember(colors) {
        fun hex(c: Color) = String.format("#%06X", 0xFFFFFF and c.toArgb())
        val assets = context.assets
        val js = assets.open("lexicon/lexicon.js").bufferedReader().use { it.readText() }
        val works = assets.open("lexicon/lsj_works.json").bufferedReader().use { it.readText() }
        """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
:root{--fg:${hex(colors.onSurface)};--bg:${hex(colors.surfaceContainerLow)};--muted:${hex(colors.onSurfaceVariant)};
--accent:${hex(colors.primary)};--line:${hex(colors.outlineVariant)}}
html,body{margin:0;background:var(--bg);color:var(--fg)}
body{font:17px/1.5 "Noto Serif",serif;padding:.2em .1em 2em;overflow-wrap:break-word}
.lx-entry+.lx-entry{border-top:1px solid var(--line);margin-top:.8em;padding-top:.8em}
.lx-entry ul,.lx-entry ol{padding-left:1.1em;margin:.2em 0}
.lx-entry li{margin:.15em 0}
.lx-entry p{margin:.25em 0}
.lx-entry .lx-bullet{font-weight:700;margin-right:.25em}
a{color:inherit;text-decoration:none}
a.lxcl{color:var(--accent);text-decoration:underline dotted;text-decoration-thickness:1.5px;text-underline-offset:2px}
a.lxref{color:var(--accent);text-decoration:underline;text-decoration-thickness:1px;text-underline-offset:2px}
.lx-msg{color:var(--muted);font-family:sans-serif}
</style></head><body><div id="b"></div>
<script>window.LSJ_WORKS=$works;</script>
<script>$js</script></body></html>"""
    }
    var ready by remember { mutableStateOf(false) }
    val cite = remember { arrayOf(onCite) }.also { it[0] = onCite }
    val interop = rememberNestedScrollInteropConnection()
    val web = remember {
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                isNestedScrollingEnabled = true
                setBackgroundColor(colors.surfaceContainerLow.toArgb())
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val u = request.url
                        if (u.scheme == "greekreader" && u.host == "cite") {
                            val w = u.getQueryParameter("w")
                            val r = u.getQueryParameter("r").orEmpty()
                            if (w != null) view.evaluateJavascript("Lex.y()") { v ->
                                cite[0](w, r, v?.trim('"')?.toIntOrNull() ?: 0)
                            }
                        }
                        return true          // nothing else navigates
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        ready = true
                    }
                }
                loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
    }
    AndroidView(modifier = modifier.nestedScroll(interop), factory = { web })

    // Show the entries once the page is ready, and again whenever the dictionary or headword changes.
    // The saved scroll position applies to the first showing only (coming back from a citation).
    var shown by remember { mutableStateOf<DictEntries?>(null) }
    LaunchedEffect(ready, entries) {
        if (!ready || shown === entries) return@LaunchedEffect
        val first = shown == null
        shown = entries
        val json = JSONArray(entries.html).toString()
        web.evaluateJavascript("Lex.show($json, ${entries.dict in CLASSICAL}, ${if (first) y else 0})", null)
    }
    DisposableEffect(web) { onDispose { web.destroy() } }
}

/** The Greek words of a text: runs of letters and combining marks with a Greek letter in them. */
private fun greekWords(text: String): Sequence<String> =
    Regex("[\\p{L}\\p{M}]+").findAll(text).map { it.value }
        .filter { w -> w.any { it in '\u0370'..'\u03FF' || it in '\u1F00'..'\u1FFF' } }

/** Distinct headwords for the Greek words of a selection (at most 8 words), most likely first. */
private fun headwords(library: Library, selection: String): List<String> {
    val words = greekWords(selection).take(8).toList()
    val out = LinkedHashSet<String>()
    for (w in words) {
        val ls = library.lemmas(w)
        if (ls.isEmpty()) { out.add(Normalizer.normalize(w, Normalizer.Form.NFC)); continue }
        // A headword spelled exactly as the selected word (accents and all) goes first: θεὰ -> θεά, not τίθημι.
        val exact = accentKey(w)
        out.addAll(ls.sortedBy { if (accentKey(it) == exact) 0 else 1 })
    }
    return out.toList()
}

/** Lowercase, NFC, grave accent as acute, final sigma as σ: for comparing a form with a headword. */
private fun accentKey(s: String): String =
    Normalizer.normalize(
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace('̀', '́'),
        Normalizer.Form.NFC,
    ).replace('ς', 'σ')

/**
 * Spellings to try in Logeion for a headword: as given, then capitalized (the lemma lists are
 * lowercase, Logeion's proper names are not: ἀχιλλεύς -> Ἀχιλλεύς), and for the first headword
 * the first selected word itself, as in the Greek Bible app.
 */
private fun spellings(word: String, selection: String, first: Boolean): List<String> {
    val out = LinkedHashSet<String>()
    out.add(word)
    val nfd = Normalizer.normalize(word, Normalizer.Form.NFD)
    if (nfd.isNotEmpty() && nfd[0].isLowerCase()) {
        out.add(Normalizer.normalize(nfd[0].uppercaseChar() + nfd.substring(1), Normalizer.Form.NFC))
    }
    if (first) {
        greekWords(selection).firstOrNull()?.let {
            out.add(Normalizer.normalize(it, Normalizer.Form.NFC))
        }
    }
    return out.toList()
}
