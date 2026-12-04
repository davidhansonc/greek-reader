package app.greekreader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Clear
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.greekreader.data.Bookmark
import app.greekreader.data.BookmarkStore
import app.greekreader.data.Library
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.greekreader.data.ReadingPrefs
import app.greekreader.data.Work

@Composable
fun AuthorsScreen(
    library: Library,
    prefs: ReadingPrefs,
    onAuthor: (Long) -> Unit,
    onContinue: (Long) -> Unit,
    bookmarks: BookmarkStore,
    onBookmark: (bookId: Long, ref: String, para: Int) -> Unit,
    onAbout: () -> Unit,
    onSettings: () -> Unit,
) {
    val authors = rememberQuery(library) { library.authors() }
    val lastRead = remember { prefs.lastRead() }
    val continueId = rememberQuery(library, lastRead) {
        lastRead?.let { library.findBook(it.workUrn, it.bookRef) }
    }
    var filter by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var allMarks by rememberSaveable { mutableStateOf(false) }

    fun openMark(b: Bookmark) = scope.launch {
        val id = withContext(Dispatchers.IO) { library.findBook(b.workUrn, b.bookRef) }
        if (id != null) onBookmark(id, b.ref, b.para)
        else { snack.currentSnackbarData?.dismiss(); snack.showSnackbar("That passage isn't in this version of the library.") }
    }
    fun removeMark(b: Bookmark) {
        val i = bookmarks.remove(b)
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            if (snack.showSnackbar("Removed ${b.label}", "Undo", duration = SnackbarDuration.Short) ==
                SnackbarResult.ActionPerformed
            ) bookmarks.add(b, i)
        }
    }

    ScreenScaffold(
        title = "Greek Reader",
        snackbarHost = { SnackbarHost(snack) },
        actions = {
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
            IconButton(onClick = onAbout) { Icon(Icons.Filled.Info, contentDescription = "About") }
        },
    ) { padding ->
        if (authors == null) return@ScreenScaffold Loading(padding)
        val folded = foldForSearch(filter.trim())
        val shown = if (folded.isEmpty()) authors else authors.filter {
            folded in foldForSearch(it.nameEng) || (it.nameGrc != null && folded in foldForSearch(it.nameGrc))
        }
        // The search box sits above the list, not inside it: as a list item it was
        // rebuilt whenever the list above it changed, which dropped focus and the keyboard.
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (filter.isNotEmpty()) {
                        IconButton(onClick = { filter = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                        }
                    }
                },
                placeholder = { Text("Search authors") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding()),
            ) {
                if (continueId != null && lastRead != null && filter.isEmpty()) {
                    item(key = "continue") {
                        Card(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .clickable { onContinue(continueId) },
                        ) {
                            ListItem(
                                overlineContent = { Text("Continue reading") },
                                headlineContent = { Text(lastRead.label, fontFamily = GreekFont) },
                            )
                        }
                    }
                }
                val marks = bookmarks.all
                if (marks.isNotEmpty() && filter.isEmpty()) {
                    item(key = "bm-head") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(bookmarkVector(true), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                "Bookmarks",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 8.dp).weight(1f),
                            )
                            if (marks.size > BOOKMARKS_SHOWN) {
                                TextButton(onClick = { allMarks = !allMarks }) {
                                    Text(if (allMarks) "Show fewer" else "Show all ${marks.size}")
                                }
                            }
                        }
                    }
                    items(
                        if (allMarks) marks else marks.take(BOOKMARKS_SHOWN),
                        key = { "bm|${it.workUrn}|${it.bookRef}|${it.ref}|${it.para}" },
                    ) { b ->
                        ListItem(
                            headlineContent = { Text(b.label, fontFamily = GreekFont) },
                            supportingContent = { if (b.author.isNotEmpty()) Text(b.author, fontFamily = GreekFont) },
                            trailingContent = {
                                IconButton(onClick = { removeMark(b) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove bookmark")
                                }
                            },
                            modifier = Modifier.clickable { openMark(b) },
                        )
                    }
                    item(key = "bm-end") { HorizontalDivider(Modifier.padding(top = 4.dp)) }
                }
                items(shown, key = { it.id }) { a ->
                    ListItem(
                        headlineContent = { Text(a.nameGrc ?: a.nameEng, fontFamily = GreekFont) },
                        supportingContent = {
                            val n = if (a.workCount == 1) "1 work" else "${a.workCount} works"
                            Text(if (a.nameGrc != null) "${a.nameEng} · $n" else n)
                        },
                        modifier = Modifier.clickable { onAuthor(a.id) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
fun WorksScreen(
    library: Library,
    authorId: Long,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onWork: (Work) -> Unit,
) {
    val author = rememberQuery(library, authorId) { library.author(authorId) }
    val works = rememberQuery(library, authorId) { library.works(authorId) }

    ScreenScaffold(
        title = author?.let { it.nameGrc ?: it.nameEng } ?: "",
        subtitle = author?.nameGrc?.let { author.nameEng },
        onBack = onBack,
        actions = {
            IconButton(onClick = onSearch) { Icon(Icons.Filled.Search, contentDescription = "Search this author") }
        },
    ) { padding ->
        if (works == null) return@ScreenScaffold Loading(padding)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            items(works, key = { it.id }) { w ->
                ListItem(
                    headlineContent = { Text(w.displayTitle, fontFamily = GreekFont) },
                    supportingContent = {
                        val parts = listOfNotNull(
                            w.titleEng.takeIf { w.titleGrc != null },
                            if (w.bookCount > 1) "${w.bookCount} ${unitName(w.citation, w.bookCount)}" else null,
                        )
                        if (parts.isNotEmpty()) Text(parts.joinToString(" · "))
                    },
                    modifier = Modifier.clickable { onWork(w) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
fun BooksScreen(
    library: Library,
    workId: Long,
    onBack: () -> Unit,
    onBook: (Long) -> Unit,
    onSearch: (Work) -> Unit,
) {
    val work = rememberQuery(library, workId) { library.work(workId) }
    val books = rememberQuery(library, workId) { library.books(workId) }

    ScreenScaffold(
        title = work?.displayTitle ?: "",
        subtitle = work?.titleEng?.takeIf { work.titleGrc != null },
        onBack = onBack,
        actions = {
            if (work != null) {
                IconButton(onClick = { onSearch(work) }) { Icon(Icons.Filled.Search, contentDescription = "Search this work") }
            }
        },
    ) { padding ->
        if (books == null) return@ScreenScaffold Loading(padding)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            items(books, key = { it.id }) { b ->
                ListItem(
                    headlineContent = { Text(b.label) },
                    trailingContent = {
                        Text("${b.passageCount}", style = MaterialTheme.typography.labelMedium)
                    },
                    modifier = Modifier.clickable { onBook(b.id) },
                )
                HorizontalDivider()
            }
        }
    }
}

/** Bookmarks listed on the home screen before "Show all". */
private const val BOOKMARKS_SHOWN = 3

/** "book.line" + 24 -> "books". */
private fun unitName(citation: String, n: Int): String {
    val unit = citation.substringBefore('.')
    return when {
        n == 1 -> unit
        unit.endsWith("ch") || unit.endsWith("sh") || unit.endsWith("s") -> unit + "es"
        else -> unit + "s"
    }
}
