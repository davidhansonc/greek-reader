package app.greekreader.platform

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.navigation.NavHostController
import app.greekreader.data.AiAction
import app.greekreader.ui.ReaderTextToolbar

// What the phone and the Mac do differently. The Mac app (desktop/) has its own copy of this file,
// desktop/src/main/kotlin/app/greekreader/platform/Platform.kt, with the same declarations.

/** Android's serif is Noto Serif, which covers polytonic Greek. */
val platformGreekFont: FontFamily = FontFamily.Serif

/** Material You colours from the wallpaper (Android 12+), or null for the app's own. */
@Composable
fun systemColors(dark: Boolean): ColorScheme? =
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
        val c = LocalContext.current
        if (dark) dynamicDarkColorScheme(c) else dynamicLightColorScheme(c)
    } else null

/** A short message at the bottom of the screen (a Toast). */
@Composable
fun rememberNotice(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) { { msg: String -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() } }
}

/** A passage opened from another app's link: Back returns to that app. */
@Composable
fun rememberLeaveToCaller(): () -> Unit {
    val context = LocalContext.current
    return remember(context) { { (context as? Activity)?.moveTaskToBack(true); Unit } }
}

@Composable
fun PlatformBackHandler(onBack: () -> Unit) = BackHandler { onBack() }

/** The Mac app's menu (Back, Forward ...) drives navigation through this; nothing to do on the phone. */
@Composable
fun NavHooks(nav: NavHostController) = Unit

/** Open a web page in the browser. */
@Composable
fun rememberOpenUrl(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { url: String -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }; Unit }
    }
}

/** Open an ancientmaps:// link in the Ancient Maps app, or say it isn't installed. Null where there is no such app (the Mac). */
@Composable
fun rememberOpenMap(): ((String) -> Unit)? {
    val context = LocalContext.current
    return remember(context) {
        { url: String ->
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(context, "Ancient Maps isn't installed", Toast.LENGTH_LONG).show()
            }
            Unit
        }
    }
}

/** The system's "Save as" screen; [onPicked] gets the file chosen, or null. Call the result with a suggested name. */
@Composable
fun rememberSaveFile(mime: String, onPicked: (Uri?) -> Unit): (String) -> Unit {
    val l = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime), onPicked)
    return { name -> l.launch(name) }
}

/** The system's "Open" screen for a text or JSON file. */
@Composable
fun rememberOpenFile(onPicked: (Uri?) -> Unit): () -> Unit {
    val l = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onPicked)
    return { l.launch(arrayOf("application/json", "text/plain", "*/*")) }
}

/** "Save as", then write [text] there; [onDone] gets an error message, or null when it worked (not called on cancel). */
@Composable
fun rememberSaveTextFile(mime: String, onDone: (String?) -> Unit): (name: String, text: String) -> Unit {
    val context = LocalContext.current
    val done = rememberUpdatedState(onDone)
    val pending = remember { arrayOf("") }
    val l = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = pending[0]
        try {
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            done.value(null)
        } catch (e: Exception) {
            done.value(e.message ?: e.toString())
        }
    }
    return { name, text -> pending[0] = text; l.launch(name) }
}

/** Send text to another app (Share). The Mac copies it to the clipboard instead. */
@Composable
fun rememberShareText(): (subject: String, text: String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { subject: String, text: String ->
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(send, "Export corrections"))
        }
    }
}

/** What the Share button is called. */
const val SHARE_LABEL = "Share"

/**
 * The reader's selectable text, with Lexicon / Translate / Parse / Define / Explain / Fix offered for a
 * selection: on the phone in the floating selection menu (SelectionToolbar.kt).
 */
@Composable
fun ReaderSelection(
    onAiAction: (AiAction, String) -> Unit,
    onFix: (String) -> Unit,
    onLexicon: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val ai = rememberUpdatedState(onAiAction)
    val fix = rememberUpdatedState(onFix)
    val lex = rememberUpdatedState(onLexicon)
    val toolbar = remember(view) {
        ReaderTextToolbar(
            view,
            onAiAction = { a, t -> ai.value(a, t) },
            onFix = { fix.value(it) },
            onLexicon = { lex.value(it) },
        )
    }
    CompositionLocalProvider(LocalTextToolbar provides toolbar) { SelectionContainer { content() } }
}

/** Where the keys backup file is kept, in words for Settings. */
const val DEVICE = "phone"

/** The reader's top bar keeps one button (Reference) and puts the rest in a ⋮ menu: a phone's bar is narrow. */
const val COMPACT_TOP_BAR = true
