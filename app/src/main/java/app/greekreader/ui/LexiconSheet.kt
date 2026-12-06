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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import org.json.JSONArray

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
    val (lookup, retry) = rememberLexLookup(state, library, onChange).let { it.lookup to it.retry }
    val word = state.word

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
                    OutlinedButton(onClick = retry) { Text("Try again") }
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
