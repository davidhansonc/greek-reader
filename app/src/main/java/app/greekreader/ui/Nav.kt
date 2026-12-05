package app.greekreader.ui

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.greekreader.LibraryViewModel
import app.greekreader.data.Library

/** Authors -> Works -> Books -> Reader. Works with a single book skip the Books list. */
@Composable
fun AppNav(library: Library, vm: LibraryViewModel) {
    val nav = rememberNavController()
    val idArg = { name: String -> listOf(navArgument(name) { type = NavType.LongType }) }
    val context = LocalContext.current

    // A citation from another app (the Greek Bible's lexicon): find the passage, start the reader there.
    val cite = vm.pendingCite
    LaunchedEffect(cite) {
        val c = cite ?: return@LaunchedEffect
        vm.pendingCite = null
        val t = withContext(Dispatchers.IO) { library.resolveCitation(c.work, c.ref) }
        if (t == null) {
            Toast.makeText(context, "Not in the library: ${c.work} ${c.ref}", Toast.LENGTH_LONG).show()
            return@LaunchedEffect
        }
        vm.prefs.savePosition(t.workUrn, t.bookRef, t.ref, t.para)
        nav.navigate("link/${t.bookId}")
        if (!t.exact) Toast.makeText(context, "Couldn't find ${c.ref}; opened at the start", Toast.LENGTH_LONG).show()
    }

    NavHost(nav, startDestination = "authors") {
        composable("authors") {
            AuthorsScreen(
                library = library,
                prefs = vm.prefs,
                onAuthor = { nav.navigate("works/$it") },
                onContinue = { nav.navigate("reader/$it") },
                onAbout = { nav.navigate("about") },
                onSettings = { nav.navigate("settings") },
            )
        }
        composable("works/{authorId}", idArg("authorId")) { entry ->
            WorksScreen(
                library = library,
                authorId = entry.arguments!!.getLong("authorId"),
                onBack = { nav.popBackStack() },
                onWork = { work ->
                    if (work.bookCount == 1) nav.navigate("reader/${work.firstBookId}")
                    else nav.navigate("books/${work.id}")
                },
            )
        }
        composable("books/{workId}", idArg("workId")) { entry ->
            BooksScreen(
                library = library,
                workId = entry.arguments!!.getLong("workId"),
                onBack = { nav.popBackStack() },
                onBook = { nav.navigate("reader/$it") },
            )
        }
        composable("reader/{bookId}", idArg("bookId")) { entry ->
            ReaderScreen(
                library = library,
                prefs = vm.prefs,
                ai = vm.ai,
                corrections = vm.corrections,
                bookId = entry.arguments!!.getLong("bookId"),
                onBack = { nav.popBackStack() },
                onOpenSettings = { nav.navigate("settings") },
                onGoToBook = { id ->
                    // Replace the current reader rather than stacking books.
                    nav.navigate("reader/$id") {
                        popUpTo("reader/{bookId}") { inclusive = true }
                    }
                },
            )
        }
        // Opened from another app: Back leaves the passage and returns to that app.
        composable("link/{bookId}", idArg("bookId")) { entry ->
            val leave = {
                nav.popBackStack()
                (context as? Activity)?.moveTaskToBack(true)
                Unit
            }
            BackHandler { leave() }
            ReaderScreen(
                library = library,
                prefs = vm.prefs,
                ai = vm.ai,
                corrections = vm.corrections,
                bookId = entry.arguments!!.getLong("bookId"),
                onBack = leave,
                onOpenSettings = { nav.navigate("settings") },
                onGoToBook = { id ->
                    nav.navigate("link/$id") { popUpTo("link/{bookId}") { inclusive = true } }
                },
            )
        }
        composable("settings") {
            SettingsScreen(
                ai = vm.ai,
                correctionCount = vm.corrections.all.size,
                onCorrections = { nav.navigate("corrections") },
                onBack = { nav.popBackStack() },
            )
        }
        composable("corrections") {
            CorrectionsScreen(library = library, store = vm.corrections, onBack = { nav.popBackStack() })
        }
        composable("about") {
            AboutScreen(library = library, vm = vm, onBack = { nav.popBackStack() })
        }
    }
}
