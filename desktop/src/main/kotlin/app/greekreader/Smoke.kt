package app.greekreader

import android.database.sqlite.SQLiteDatabase
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import app.greekreader.platform.DesktopUi
import app.greekreader.ui.GreekReaderTheme
import app.greekreader.ui.lexiconPage
import androidx.compose.ui.graphics.Color
import javafx.application.Platform
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.web.WebView
import javafx.concurrent.Worker
import kotlinx.coroutines.delay
import java.awt.Rectangle
import java.awt.Robot
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.sql.DriverManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * GR_SMOKE=1: the launch test in .github/workflows/mac.yml. Checks the parts the packaged app depends on
 * that a compile can't: SQLite, HTTPS, JavaFX's WebView with lexicon.js, and a Compose window.
 * Prints "SMOKE OK" and exits 0, or "SMOKE FAIL: ..." and exits 2.
 */
fun smoke() {
    fun fail(what: String, e: Throwable? = null): Nothing {
        println("SMOKE FAIL: $what ${e ?: ""}")
        e?.printStackTrace()
        exitProcess(2)
    }
    // SQLite through the stand-in
    try {
        val f = File.createTempFile("smoke", ".db")
        DriverManager.getConnection("jdbc:sqlite:${f.path}").use { c ->
            c.createStatement().use { it.executeUpdate("CREATE TABLE t(id INTEGER, s TEXT); INSERT INTO t VALUES (5, 'ἀνήρ')") }
        }
        val db = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY)
        val s = db.rawQuery("SELECT s FROM t WHERE id = ?", arrayOf("5")).use { if (it.moveToNext()) it.getString(0) else null }
        db.close()
        if (s != "ἀνήρ") fail("sqlite read $s")
        println("sqlite ok")
    } catch (e: Throwable) { fail("sqlite", e) }

    // HTTPS (the library download, Logeion, Anthropic, GitHub)
    try {
        val c = URL("https://anastrophe.uchicago.edu/logeion-api/detail?type=normal&w=%CE%BB%CF%8C%CE%B3%CE%BF%CF%82")
            .openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        println("https ok: HTTP ${c.responseCode}")
        c.disconnect()
    } catch (e: Throwable) { fail("https", e) }

    // JavaFX WebView running lexicon.js: a classical and a biblical citation must become links
    try {
        JFXPanel()
        Platform.setImplicitExit(false)
        val done = CountDownLatch(1)
        var result = ""
        val page = lexiconPage(Color.Black, Color.White, Color.Gray, Color.Blue, Color.LightGray)
        val entry = "<div><b>ψυχή</b>, <span style=\"font-variant:small-caps\">Pl.</span> <i>Lg.</i> 880e; Ev.Jo. 10.11.</div>"
        Platform.runLater {
            val v = WebView()
            Scene(v)
            v.engine.loadWorker.stateProperty().addListener { _, _, st ->
                if (st == Worker.State.SUCCEEDED) {
                    v.engine.executeScript("Lex.show(${org.json.JSONArray(listOf(entry))}, true, 0)")
                    result = v.engine.executeScript(
                        "[].map.call(document.querySelectorAll('a.lxcl,a.lxref'),function(a){return a.getAttribute('href')}).join(' ')",
                    ).toString()
                    done.countDown()
                } else if (st == Worker.State.FAILED) { result = "page failed"; done.countDown() }
            }
            v.engine.loadContent(page)
        }
        if (!done.await(60, TimeUnit.SECONDS)) fail("webview timeout")
        println("webview links: $result")
        if ("tlg0059.tlg034" !in result || "tlg0031.tlg004" !in result) fail("lexicon.js links: $result")
    } catch (e: Throwable) { fail("webview", e) }

    // A Compose window
    application {
        Window(onCloseRequest = ::exitApplication, title = "Greek Reader smoke") {
            GreekReaderTheme { Text("Ἐν ἀρχῇ ἦν ὁ λόγος") }
            LaunchedEffect(Unit) {
                delay(1500)
                println("SMOKE OK")
                exitProcess(0)
            }
        }
    }
}

/**
 * GR_SHOT=<folder>: pictures of the real app for checking the layout (mac.yml, with a library in
 * GREEK_READER_DATA): a passage opened by a greekreader:// link, then the Lexicon on a word in it, then (with
 * english.db there too) the English panel beside the Iliad and Thucydides, wide and narrow.
 */
fun screenshots(vm: LibraryViewModel, dir: File) = Thread {
    fun shot(name: String) {
        var r: Rectangle? = null
        SwingUtilities.invokeAndWait { r = DesktopUi.window?.bounds }
        val img = Robot().createScreenCapture(r ?: return)
        ImageIO.write(img, "png", File(dir, "$name.png"))
        println("shot $name")
    }
    try {
        dir.mkdirs()
        repeat(60) { if (vm.state is LibraryState.Ready) return@repeat; Thread.sleep(1000) }
        Thread.sleep(3000)
        shot("1-authors")
        SwingUtilities.invokeLater { vm.openLink(android.net.Uri.parse("greekreader://cite?w=tlg0059.tlg034&r=880e")) }
        Thread.sleep(5000)
        shot("2-link-plato-laws-880e")
        SwingUtilities.invokeLater { DesktopUi.openLexicon?.invoke("ψυχή") }
        Thread.sleep(12000)
        shot("3-lexicon")
        if (vm.translations != null) {
            // The English panel (with english.db in GREEK_READER_DATA): it opens with the reader once it was open.
            vm.prefs.englishOpen = true
            SwingUtilities.invokeLater { vm.openLink(android.net.Uri.parse("greekreader://cite?w=tlg0012.tlg001&r=1.37")) }
            Thread.sleep(5000)
            shot("4-english-iliad-1.37")
            SwingUtilities.invokeLater { vm.openLink(android.net.Uri.parse("greekreader://cite?w=tlg0003.tlg001&r=1.22.1")) }
            Thread.sleep(5000)
            shot("5-english-thucydides-1.22")
            // A narrow window: the phone's layout, the English over the bottom of the text.
            SwingUtilities.invokeAndWait { DesktopUi.window?.setSize(520, 900) }
            Thread.sleep(3000)
            shot("6-english-narrow")
            vm.prefs.englishOpen = false
        }
    } catch (e: Throwable) {
        e.printStackTrace()
    } finally {
        println("SHOTS DONE")
        exitProcess(0)
    }
}.apply { isDaemon = true; start() }
