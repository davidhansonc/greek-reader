package app.greekreader

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.greekreader.platform.DesktopUi
import app.greekreader.ui.AppNav
import app.greekreader.ui.GreekReaderTheme
import app.greekreader.ui.SetupScreen
import java.awt.Desktop
import java.io.File
import javax.swing.SwingUtilities

/** Where the Mac app keeps greek.db, settings, bookmarks and corrections. */
fun dataDir(): File {
    System.getenv("GREEK_READER_DATA")?.let { return File(it) }
    val home = System.getProperty("user.home")
    val os = System.getProperty("os.name").lowercase()
    return if ("mac" in os) File(home, "Library/Application Support/Greek Reader") else File(home, ".greek-reader")
}

/** A greekreader://cite link from the Greek Bible (macOS hands it over even when the app is not running yet). */
private fun takeLink(vm: LibraryViewModel, link: String) {
    vm.openLink(Uri.parse(link))
    DesktopUi.window?.let { w ->
        if (w.isMinimized) w.isMinimized = false
        w.toFront()
        w.requestFocus()
    }
}

fun main(args: Array<String>) {
    System.setProperty("apple.awt.application.name", "Greek Reader")
    if (System.getenv("GR_SMOKE") != null) return smoke()

    val app = Application(dataDir().apply { mkdirs() })
    val vm = LibraryViewModel(app)
    System.getenv("GR_SHOT")?.let { screenshots(vm, File(it)) }
    args.firstOrNull { it.startsWith("greekreader:") }?.let { vm.openLink(Uri.parse(it)) }
    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_OPEN_URI)) {
        Desktop.getDesktop().setOpenURIHandler { e ->
            val link = e.uri.toString()
            SwingUtilities.invokeLater { takeLink(vm, link) }
        }
    }
    val win = app.getSharedPreferences("window", 0)

    application {
        val state = rememberWindowState(
            size = DpSize(win.getFloat("w", 1000f).dp, win.getFloat("h", 900f).dp),
            position = if (win.contains("x")) WindowPosition(win.getFloat("x", 0f).dp, win.getFloat("y", 0f).dp)
            else WindowPosition(Alignment.Center),
        )
        Window(
            onCloseRequest = {
                win.edit()
                    .putFloat("w", state.size.width.value).putFloat("h", state.size.height.value)
                    .putFloat("x", state.position.x.value).putFloat("y", state.position.y.value)
                    .apply()
                exitApplication()
            },
            title = "Greek Reader",
            state = state,
        ) {
            DesktopUi.window = window
            window.minimumSize = java.awt.Dimension(480, 500)
            MenuBar {
                Menu("Go") {
                    Item("Back", shortcut = KeyShortcut(Key.LeftBracket, meta = true)) {
                        DesktopUi.nav?.let { n -> if (n.previousBackStackEntry != null) n.popBackStack() }
                    }
                    Item("Authors", shortcut = KeyShortcut(Key.H, meta = true, shift = true)) {
                        DesktopUi.nav?.popBackStack("authors", inclusive = false)
                    }
                    Separator()
                    Item("Settings", shortcut = KeyShortcut(Key.Comma, meta = true)) {
                        DesktopUi.nav?.navigate("settings") { launchSingleTop = true }
                    }
                }
            }
            LaunchedEffect(vm.pendingCite) { if (vm.pendingCite != null) window.toFront() }
            GreekReaderTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        when (val s = vm.state) {
                            LibraryState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                                CircularProgressIndicator()
                            }
                            is LibraryState.Missing -> SetupScreen(vm, s.error)
                            is LibraryState.Ready -> key(s.generation) { AppNav(s.library, vm) }
                        }
                        SnackbarHost(DesktopUi.snack, Modifier.align(Alignment.BottomCenter).padding(16.dp))
                    }
                }
            }
        }
    }
}
