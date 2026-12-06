package app.greekreader.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.greekreader.data.DictEntries
import app.greekreader.data.Library
import app.greekreader.data.Logeion
import app.greekreader.data.ReadingPrefs
import app.greekreader.platform.rememberOpenUrl
import javafx.application.Platform
import javafx.concurrent.Worker
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.web.WebView
import netscape.javascript.JSObject
import org.json.JSONArray
import javax.swing.SwingUtilities

// The Mac's Lexicon (the phone's is app/src/main/java/app/greekreader/ui/LexiconSheet.kt): a panel at the
// right of the reader instead of a bottom sheet, and JavaFX's WebView showing the entries with the same
// lexicon.js. The lookups are shared (Lexicon.kt).

/** Room for the reader's title bar above the panel. */
private val TOP_BAR = 64.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LexiconSheet(
    state: LexState,
    library: Library,
    prefs: ReadingPrefs,
    onChange: (LexState) -> Unit,
    onCite: (work: String, ref: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val l = rememberLexLookup(state, library, onChange)
    val lookup = l.lookup
    val word = state.word
    val openUrl = rememberOpenUrl()

    BoxWithConstraints(Modifier.fillMaxSize().padding(top = TOP_BAR)) {
        val w = (maxWidth * 0.45f).coerceIn(360.dp, 600.dp).coerceAtMost(maxWidth)
        Surface(
            Modifier.align(Alignment.CenterEnd).width(w).fillMaxHeight(),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 2.dp,
            shadowElevation = 8.dp,
        ) {
            Column(
                Modifier.fillMaxSize().padding(start = 16.dp, end = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "LEXICON",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close the Lexicon") }
                }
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

                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when (lookup) {
                        Lookup.Busy -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                        is Lookup.Failed -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(lookup.message, color = MaterialTheme.colorScheme.error)
                            OutlinedButton(onClick = l.retry) { Text("Try again") }
                        }
                        is Lookup.NotFound -> Text(
                            if (lookup.word.isEmpty()) "Select a Greek word to look it up."
                            else "Logeion has no entry for ${lookup.word}. Try Open in Logeion, which also parses forms.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        is Lookup.Found -> Column {
                            val wanted = state.dict ?: prefs.lexDict
                            val cur = lookup.dicts.firstOrNull { it.dict == wanted } ?: lookup.dicts.first()
                            val index = lookup.dicts.indexOf(cur)
                            ScrollableTabRow(
                                selectedTabIndex = index,
                                edgePadding = 0.dp,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                lookup.dicts.forEachIndexed { i, d ->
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
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                onCite = { wk, r, y -> onChange(state.copy(dict = cur.dict, y = y)); onCite(wk, r) },
                            )
                        }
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
                        onClick = { openUrl(Logeion.SITE + Uri.encode(site ?: "")) },
                    ) { Text("Open in Logeion ↗") }
                    Text(
                        "Logeion, University of Chicago",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            }
        }
    }
}

/** The page the entries are shown in: as on the phone (LexiconSheet.kt), lexicon.js does the work. */
fun lexiconPage(fg: Color, bg: Color, muted: Color, accent: Color, line: Color): String {
    fun hex(c: Color) = String.format("#%06X", 0xFFFFFF and c.toArgb())
    fun asset(name: String) = LexWeb::class.java.classLoader.getResourceAsStream(name)!!.bufferedReader().use { it.readText() }
    val js = asset("lexicon/lexicon.js")
    val works = asset("lexicon/lsj_works.json")
    return """<!DOCTYPE html><html><head><meta charset="utf-8">
<style>
:root{--fg:${hex(fg)};--bg:${hex(bg)};--muted:${hex(muted)};--accent:${hex(accent)};--line:${hex(line)}}
html,body{margin:0;background:var(--bg);color:var(--fg)}
body{font:17px/1.5 "Times New Roman","Noto Serif",serif;padding:.2em .6em 2em .1em;overflow-wrap:break-word}
.lx-entry+.lx-entry{border-top:1px solid var(--line);margin-top:.8em;padding-top:.8em}
.lx-entry ul,.lx-entry ol{padding-left:1.1em;margin:.2em 0}
.lx-entry li{margin:.15em 0}
.lx-entry p{margin:.25em 0}
.lx-entry .lx-bullet{font-weight:700;margin-right:.25em}
a{color:inherit;text-decoration:none;cursor:default}
a.lxcl{color:var(--accent);text-decoration:underline;cursor:pointer}
a.lxref{color:var(--accent);text-decoration:underline;cursor:pointer}
.lx-msg{color:var(--muted);font-family:sans-serif}
</style></head><body><div id="b"></div>
<script>window.LSJ_WORKS=$works;</script>
<script>$js</script>
<script>
document.addEventListener("click",function(e){
  var a=e.target.closest?e.target.closest("a"):null; if(!a) return;
  e.preventDefault();
  var h=a.getAttribute("href")||"";
  if(h.indexOf("greekreader:")===0&&window.app) window.app.open(h,String(Lex.y()));
},true);
</script></body></html>"""
}

/**
 * A JavaFX WebView in a Swing panel. Everything on the WebView happens on JavaFX's thread; [ready] counts
 * the pages loaded (a Compose state). [onLink] gets a clicked greekreader:// link and the scroll position.
 */
class LexWeb(private val onLink: (url: String, y: Int) -> Unit) {
    val panel: JFXPanel = JFXPanel().also { Platform.setImplicitExit(false) }
    var ready by mutableIntStateOf(0)
        private set
    private var web: WebView? = null
    private val bridge = Bridge()             // held here: JavaFX keeps only a weak reference

    inner class Bridge {
        fun open(url: String, y: String) {
            SwingUtilities.invokeLater { onLink(url, y.toIntOrNull() ?: 0) }
        }
    }

    fun load(html: String, background: Color) = Platform.runLater {
        val v = web ?: WebView().also { v ->
            web = v
            v.isContextMenuEnabled = false
            v.engine.loadWorker.stateProperty().addListener { _, _, s ->
                if (s == Worker.State.SUCCEEDED) {
                    (v.engine.executeScript("window") as JSObject).setMember("app", bridge)
                    ready++
                }
            }
            val bg = javafx.scene.paint.Color.rgb(
                (background.red * 255).toInt(), (background.green * 255).toInt(), (background.blue * 255).toInt(),
            )
            v.pageFill = bg
            panel.scene = Scene(v, bg)
        }
        v.engine.loadContent(html)
    }

    /** Lex.show(entries, classical, y), as on the phone. */
    fun show(entries: DictEntries, classical: Boolean, y: Int) {
        val json = JSONArray(entries.html).toString()
        Platform.runLater { web?.engine?.executeScript("Lex.show($json, $classical, $y)") }
    }

    fun dispose() = Platform.runLater { web?.engine?.load(null) }
}

@Composable
private fun EntryView(
    entries: DictEntries,
    y: Int,
    modifier: Modifier,
    onCite: (work: String, ref: String, y: Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val cite by rememberUpdatedState(onCite)
    val web = remember {
        LexWeb { url, yy ->
            val u = Uri.parse(url)
            val w = u.getQueryParameter("w")
            if (u.scheme == "greekreader" && u.host == "cite" && w != null) cite(w, u.getQueryParameter("r").orEmpty(), yy)
        }
    }
    val page = remember(colors) {
        lexiconPage(colors.onSurface, colors.surfaceContainerLow, colors.onSurfaceVariant, colors.primary, colors.outlineVariant)
    }
    LaunchedEffect(page) { web.load(page, colors.surfaceContainerLow) }
    SwingPanel(background = colors.surfaceContainerLow, factory = { web.panel }, modifier = modifier)

    // Show the entries once the page is ready, and again whenever the dictionary or headword changes.
    // The saved scroll position applies to the first showing only (coming back from a citation).
    var shown by remember { mutableStateOf<DictEntries?>(null) }
    var shownIn by remember { mutableIntStateOf(0) }
    LaunchedEffect(web.ready, entries) {
        if (web.ready == 0 || (shown === entries && shownIn == web.ready)) return@LaunchedEffect
        val first = shown == null
        shown = entries
        shownIn = web.ready
        web.show(entries, entries.dict in CLASSICAL, if (first) y else 0)
    }
    DisposableEffect(web) { onDispose { web.dispose() } }
}
