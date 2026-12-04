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
import app.greekreader.data.Library
import app.greekreader.data.ReadingPrefs
import app.greekreader.data.Work

@Composable
fun AuthorsScreen(
    library: Library,
    prefs: ReadingPrefs,
    onAuthor: (Long) -> Unit,
    onContinue: (Long) -> Unit,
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

    ScreenScaffold(
        title = "Greek Reader",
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

/** "book.line" + 24 -> "books". */
private fun unitName(citation: String, n: Int): String {
    val unit = citation.substringBefore('.')
    return when {
        n == 1 -> unit
        unit.endsWith("ch") || unit.endsWith("sh") || unit.endsWith("s") -> unit + "es"
        else -> unit + "s"
    }
}
