package app.greekreader.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.greekreader.LibraryViewModel
import app.greekreader.data.Library

/** Reader route; ref/para/q/whole are set when opened from a search result. */
private const val READER = "reader/{bookId}?ref={ref}&para={para}&q={q}&whole={whole}"
/** Search within one author; work/book preselect the scope (-1 = none). */
private const val SEARCH = "search/{authorId}?work={work}&book={book}"

private fun searchRoute(authorId: Long, workId: Long? = null, bookId: Long? = null) =
    "search/$authorId?work=${workId ?: -1}&book=${bookId ?: -1}"

/**
 * Authors -> Works -> Books -> Reader. Works with a single book skip the Books list.
 * Search (one author's works, one work, or one book) opens from the Works, Books and Reader screens.
 */
@Composable
fun AppNav(library: Library, vm: LibraryViewModel) {
    val nav = rememberNavController()
    val idArg = { name: String -> listOf(navArgument(name) { type = NavType.LongType }) }

    NavHost(nav, startDestination = "authors") {
        composable("authors") {
            AuthorsScreen(
                library = library,
                prefs = vm.prefs,
                onAuthor = { nav.navigate("works/$it") },
                onContinue = { nav.navigate("reader/$it") },
                bookmarks = vm.bookmarks,
                onBookmark = { id, ref, para -> nav.navigate("reader/$id?ref=${Uri.encode(ref)}&para=$para") },
                onAbout = { nav.navigate("about") },
                onSettings = { nav.navigate("settings") },
            )
        }
        composable("works/{authorId}", idArg("authorId")) { entry ->
            val authorId = entry.arguments!!.getLong("authorId")
            WorksScreen(
                library = library,
                authorId = authorId,
                onBack = { nav.popBackStack() },
                onSearch = { nav.navigate(searchRoute(authorId)) },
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
                onSearch = { work -> nav.navigate(searchRoute(work.authorId, work.id)) },
            )
        }
        composable(
            SEARCH,
            listOf(
                navArgument("authorId") { type = NavType.LongType },
                navArgument("work") { type = NavType.LongType; defaultValue = -1L },
                navArgument("book") { type = NavType.LongType; defaultValue = -1L },
            ),
        ) { entry ->
            val args = entry.arguments!!
            SearchScreen(
                library = library,
                ai = vm.ai,
                authorId = args.getLong("authorId"),
                workId = args.getLong("work").takeIf { it >= 0 },
                bookId = args.getLong("book").takeIf { it >= 0 },
                onBack = { nav.popBackStack() },
                onOpen = { hit, q, whole ->
                    nav.navigate(
                        "reader/${hit.bookId}?ref=${Uri.encode(hit.ref)}&para=${hit.para}" +
                            "&q=${Uri.encode(q)}&whole=$whole",
                    )
                },
                onOpenPassage = { id, ref, para -> nav.navigate("reader/$id?ref=${Uri.encode(ref)}&para=$para") },
            )
        }
        composable(
            READER,
            listOf(
                navArgument("bookId") { type = NavType.LongType },
                navArgument("ref") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("para") { type = NavType.IntType; defaultValue = 0 },
                navArgument("q") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("whole") { type = NavType.BoolType; defaultValue = false },
            ),
        ) { entry ->
            val args = entry.arguments!!
            ReaderScreen(
                library = library,
                prefs = vm.prefs,
                ai = vm.ai,
                corrections = vm.corrections,
                bookmarks = vm.bookmarks,
                bookId = args.getLong("bookId"),
                jumpRef = args.getString("ref"),
                jumpPara = args.getInt("para"),
                highlight = args.getString("q"),
                highlightWholeWords = args.getBoolean("whole"),
                onBack = { nav.popBackStack() },
                onOpenSettings = { nav.navigate("settings") },
                onSearch = { work, bookId ->
                    nav.navigate(searchRoute(work.authorId, work.id, bookId.takeIf { work.bookCount > 1 }))
                },
                onGoToBook = { id ->
                    // Replace the current reader rather than stacking books.
                    nav.navigate("reader/$id") {
                        popUpTo(READER) { inclusive = true }
                    }
                },
            )
        }
        composable("settings") {
            // A token may have been added or restored: try the bookmarks sync now.
            DisposableEffect(Unit) { onDispose { vm.bookmarks.syncSoon() } }
            SettingsScreen(
                ai = vm.ai,
                backup = vm.keysBackup,
                bookmarkSyncError = vm.bookmarks.syncError,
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
