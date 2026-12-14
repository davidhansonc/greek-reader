package app.greekreader.ui

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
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
import app.greekreader.data.AiSettings
import app.greekreader.data.DictEntries
import app.greekreader.data.Library
import app.greekreader.data.Logeion
import app.greekreader.data.ReadingPrefs
import androidx.compose.ui.text.style.TextAlign
import app.greekreader.platform.rememberOpenMap
import org.json.JSONArray

/**
 * The Reference panel (the reading screen's book icon, or "Lexicon" in the selection menu): a word's parsing and
 * every form of its headword (Parsing tab), its Logeion entries (one tab per dictionary), or for an English word
 * the Greek words with that meaning. It sits over the bottom of the text without blocking it: tapping a word in the
 * text looks that word up. Drag the handle to resize (far down closes); Back closes. Citations in the entries,
 * classical and biblical, open the passage in this app ([onCite]); Back returns here with the entry open.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LexiconSheet(
    state: LexState,
    library: Library,
    prefs: ReadingPrefs,
    onChange: (LexState) -> Unit,
    onCite: (work: String, ref: String) -> Unit,
    onDismiss: () -> Unit,
    ai: AiSettings? = null,
) {
    val context = LocalContext.current
    val openMap = rememberOpenMap()
    val l = rememberLexLookup(state, library, onChange)
    val lookup = l.lookup
    val word = state.word
    val colors = MaterialTheme.colorScheme
    BackHandler(onBack = onDismiss)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val full = maxHeight
        var share by remember { mutableFloatStateOf(prefs.lexHeight.coerceIn(0.3f, 1f)) }
        val density = LocalDensity.current
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(full * share),
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            color = colors.surfaceContainerLow,
            tonalElevation = 2.dp,
            shadowElevation = 12.dp,
        ) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // The handle and title line: drag to resize.
                Column(
                    Modifier.fillMaxWidth().draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { dy ->
                            share = (share - with(density) { dy.toDp() } / full).coerceIn(0.15f, 1f)
                        },
                        onDragStopped = {
                            if (share < 0.25f) { share = prefs.lexHeight; onDismiss() }
                            else { if (share > 0.9f) share = 1f; prefs.lexHeight = share }
                        },
                    ),
                ) {
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), Alignment.Center) {
                        Box(Modifier.width(40.dp).height(4.dp).background(colors.outlineVariant, RoundedCornerShape(2.dp)))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "REFERENCE",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                    }
                }
                ReferenceInput(state, onChange)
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
                }
                ReferenceBody(
                    state = state, lookup = lookup, retry = l.retry, library = library, prefs = prefs, onChange = onChange, ai = ai,
                    modifier = Modifier.fillMaxWidth().weight(1f), tabColor = colors.surfaceContainerLow,
                ) { entries, mod ->
                    EntryView(
                        entries = entries,
                        y = state.y,
                        modifier = mod,
                        onCite = { w, r, y -> onChange(state.copy(dict = entries.dict, y = y)); onCite(w, r) },
                    )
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
                    // A place name looked up here (its headword, e.g. Ἔφεσος), found in Ancient Maps.
                    val place = word ?: state.selection.trim().takeIf { it.isNotEmpty() }
                    if (openMap != null) {
                        TextButton(enabled = place != null, onClick = { openMap(AncientMaps.place(place ?: "")) }) {
                            Text("Map ↗")
                        }
                    }
                    Text(
                        "Logeion; parsing: Morpheus (Perseus)",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                    )
                }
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
