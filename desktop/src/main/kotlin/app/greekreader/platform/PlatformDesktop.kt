package app.greekreader.platform

import android.net.Uri
import androidx.compose.foundation.ContextMenuDataProvider
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.LocalTextContextMenu
import androidx.compose.foundation.text.TextContextMenu
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.navigation.NavHostController
import app.greekreader.data.AiAction
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI

// The Mac's side of app/src/main/java/app/greekreader/platform/Platform.kt: same declarations.

/** What Main.kt and these helpers share: the window, its navigation and its message bar. */
object DesktopUi {
    var window: ComposeWindow? = null
    var nav: NavHostController? by mutableStateOf(null)
    val snack = SnackbarHostState()
    /** Set while a reader is open: opens the Lexicon for a word (used by the screenshot run, Smoke.kt). */
    var openLexicon: ((String) -> Unit)? = null
}

/**
 * Noto Serif, bundled (resources/fonts, SIL Open Font License), as on Android: the Mac's own serif fonts
 * misplace accents written as separate combining marks.
 */
val platformGreekFont: FontFamily = FontFamily(
    Font("fonts/NotoSerif-Regular.ttf", FontWeight.Normal, FontStyle.Normal),
    Font("fonts/NotoSerif-Bold.ttf", FontWeight.Bold, FontStyle.Normal),
    Font("fonts/NotoSerif-Italic.ttf", FontWeight.Normal, FontStyle.Italic),
    Font("fonts/NotoSerif-BoldItalic.ttf", FontWeight.Bold, FontStyle.Italic),
)

@Composable
fun systemColors(dark: Boolean): ColorScheme? = null

@Composable
fun rememberNotice(): (String) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        { msg: String ->
            scope.launch {
                DesktopUi.snack.currentSnackbarData?.dismiss()
                DesktopUi.snack.showSnackbar(msg, duration = SnackbarDuration.Long)
            }
            Unit
        }
    }
}

/** On the Mac the Greek Bible stays open beside this window, so Back just goes back. */
@Composable
fun rememberLeaveToCaller(): () -> Unit = remember { {} }

/** No system back gesture on the Mac: Go → Back (⌘[) in the menu bar does it. */
@Composable
fun PlatformBackHandler(onBack: () -> Unit) = Unit

@Composable
fun NavHooks(nav: NavHostController) {
    DisposableEffect(nav) {
        DesktopUi.nav = nav
        onDispose { if (DesktopUi.nav === nav) DesktopUi.nav = null }
    }
}

@Composable
fun rememberOpenUrl(): (String) -> Unit = remember {
    { url: String -> runCatching { Desktop.getDesktop().browse(URI(url)) }; Unit }
}

/** Ancient Maps has no Mac app, so the map buttons are left out here. */
@Composable
fun rememberOpenMap(): ((String) -> Unit)? = null

private fun pick(mode: Int, name: String?): File? {
    val d = FileDialog(DesktopUi.window, if (mode == FileDialog.SAVE) "Save" else "Open", mode)
    if (name != null) d.file = name
    d.isVisible = true                      // modal: returns once the user has chosen
    val f = d.file ?: return null
    return File(d.directory, f)
}

@Composable
fun rememberSaveFile(mime: String, onPicked: (Uri?) -> Unit): (String) -> Unit {
    val cb by rememberUpdatedState(onPicked)
    return { name -> cb(pick(FileDialog.SAVE, name)?.let(Uri::fromFile)) }
}

@Composable
fun rememberOpenFile(onPicked: (Uri?) -> Unit): () -> Unit {
    val cb by rememberUpdatedState(onPicked)
    return { cb(pick(FileDialog.LOAD, null)?.let(Uri::fromFile)) }
}

@Composable
fun rememberSaveTextFile(mime: String, onDone: (String?) -> Unit): (name: String, text: String) -> Unit {
    val cb by rememberUpdatedState(onDone)
    return { name, text ->
        pick(FileDialog.SAVE, name)?.let { f ->
            cb(runCatching { f.writeText(text) }.exceptionOrNull()?.let { it.message ?: it.toString() })
        }
    }
}

/** No share sheet: the text goes to the clipboard. */
@Composable
fun rememberShareText(): (subject: String, text: String) -> Unit = remember {
    { _: String, text: String -> Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
}

const val SHARE_LABEL = "Copy"

/**
 * The reader's selectable text. Right-click (or Control-click, or a two-finger click) on a selection
 * offers Lexicon / Translate / Parse / Define / Explain / Fix besides Copy.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReaderSelection(
    onAiAction: (AiAction, String) -> Unit,
    onFix: (String) -> Unit,
    onLexicon: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    val ai by rememberUpdatedState(onAiAction)
    val fix by rememberUpdatedState(onFix)
    val lex by rememberUpdatedState(onLexicon)
    DisposableEffect(Unit) {
        DesktopUi.openLexicon = { lex(it) }
        onDispose { DesktopUi.openLexicon = null }
    }
    val menu = remember {
        object : TextContextMenu {
            @Composable
            override fun Area(
                textManager: TextContextMenu.TextManager,
                state: ContextMenuState,
                content: @Composable () -> Unit,
            ) {
                ContextMenuDataProvider({
                    val text = textManager.selectedText.text.replace(Regex("\\s+"), " ").trim()
                    if (text.isEmpty()) emptyList()
                    else buildList {
                        add(ContextMenuItem("Lexicon") { lex(text) })
                        AiAction.entries.forEach { a -> add(ContextMenuItem(a.label) { ai(a, text) }) }
                        add(ContextMenuItem("Fix") { fix(text) })
                    }
                }) {
                    TextContextMenu.Default.Area(textManager, state, content)
                }
            }
        }
    }
    CompositionLocalProvider(LocalTextContextMenu provides menu) { SelectionContainer { content() } }
}

const val DEVICE = "Mac"

/** A Mac window has room: the reader's top bar shows all its buttons (no ⋮ menu). */
const val COMPACT_TOP_BAR = false
