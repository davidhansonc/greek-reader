package app.greekreader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.greekreader.data.Author
import app.greekreader.data.Book
import app.greekreader.data.GreekFold
import app.greekreader.data.Library
import app.greekreader.data.SearchHit
import app.greekreader.data.SearchResult
import app.greekreader.data.Searcher
import app.greekreader.data.Work
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A row of the results list: a heading for each book, then its hits. */
sealed interface SearchRow {
    data class Heading(val key: String, val title: String, val count: Int) : SearchRow
    data class Hit(val hit: SearchHit) : SearchRow
}

/**
 * Search state for one author. Lives as long as the search screen's place in the back stack,
 * so going to a result and back keeps the query, scope and results.
 */
class SearchViewModel(
    private val library: Library,
    val authorId: Long,
    initialWorkId: Long?,
    initialBookId: Long?,
) : ViewModel() {
    var author by mutableStateOf<Author?>(null); private set
    var works by mutableStateOf<List<Work>>(emptyList()); private set
    private var books: List<Book> = emptyList()

    var query by mutableStateOf("")
    var wholeWords by mutableStateOf(false); private set
    /** null = all the author's works. */
    var workId by mutableStateOf(initialWorkId); private set
    /** null = every book of the chosen work. */
    var bookId by mutableStateOf(initialBookId); private set

    var running by mutableStateOf(false); private set
    var progress by mutableFloatStateOf(0f); private set
    var result by mutableStateOf<SearchResult?>(null); private set
    var rows by mutableStateOf<List<SearchRow>>(emptyList()); private set
    /** The query the shown results are for (the reader highlights it). */
    var resultQuery by mutableStateOf<GreekFold.Query?>(null); private set

    private var job: Job? = null

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val a = library.author(authorId)
                val w = library.works(authorId)
                val b = library.authorBooks(authorId)
                withContext(Dispatchers.Main) { author = a; works = w; books = b }
            }
            run(0)       // the query may have been typed before the author's books were loaded
        }
    }

    /** Every work in scope is poetry: results are lines, not passages. */
    val scopeIsVerse: Boolean
        get() = works.filter { workId == null || it.id == workId }.let { ws -> ws.isNotEmpty() && ws.all { it.isVerse } }

    fun booksOf(workId: Long): List<Book> = books.filter { it.workId == workId }

    fun onQuery(q: String) { query = q; run() }
    fun onWholeWords(on: Boolean) { wholeWords = on; run(0) }
    fun onWork(id: Long?) { workId = id; bookId = null; run(0) }
    fun onBook(id: Long?) { bookId = id; run(0) }

    /** Search after a pause in typing ([wait] ms); a newer search cancels this one. */
    fun run(wait: Long = 350) {
        job?.cancel()
        val q = GreekFold.Query(query, wholeWords)
        if (!q.isUsable || books.isEmpty()) {
            running = false; result = null; rows = emptyList(); resultQuery = null
            return
        }
        val scope = books.filter { b ->
            (workId == null || b.workId == workId) && (bookId == null || b.id == bookId)
        }
        job = viewModelScope.launch {
            delay(wait)
            running = true; progress = 0f
            val r = withContext(Dispatchers.IO) {
                Searcher.search(library, scope, q) { p -> viewModelScope.launch(Dispatchers.Main) { progress = p } }
            }
            result = r
            rows = group(r.hits)
            resultQuery = q
            running = false
        }
    }

    private fun group(hits: List<SearchHit>): List<SearchRow> {
        val byId = books.associateBy { it.id }
        val workById = works.associateBy { it.id }
        val out = ArrayList<SearchRow>()
        var i = 0
        while (i < hits.size) {
            val b = hits[i].bookId
            var j = i
            while (j < hits.size && hits[j].bookId == b) j++
            val book = byId[b]
            val work = book?.let { workById[it.workId] }
            val title = when {
                work == null -> ""
                work.bookCount > 1 && book.label.isNotEmpty() -> "${work.displayTitle} · ${book.label}"
                else -> work.displayTitle
            }
            out.add(SearchRow.Heading("h$b", title, j - i))
            for (k in i until j) out.add(SearchRow.Hit(hits[k]))
            i = j
        }
        return out
    }
}

@Composable
fun SearchScreen(
    library: Library,
    authorId: Long,
    workId: Long?,
    bookId: Long?,
    onBack: () -> Unit,
    onOpen: (hit: SearchHit, query: String, wholeWords: Boolean) -> Unit,
) {
    val vm: SearchViewModel = viewModel(key = "search-$authorId") {
        SearchViewModel(library, authorId, workId, bookId)
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (vm.query.isEmpty()) runCatching { focus.requestFocus() } }

    val author = vm.author
    ScreenScaffold(
        title = "Search",
        subtitle = author?.let { it.nameGrc ?: it.nameEng },
        onBack = onBack,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            OutlinedTextField(
                value = vm.query,
                onValueChange = vm::onQuery,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = GreekFont, fontSize = 19.sp),
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (vm.query.isNotEmpty()) {
                        IconButton(onClick = { vm.onQuery("") }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                        }
                    }
                },
                placeholder = { Text("Αναζήτησις", fontFamily = GreekFont) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); vm.run(0) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .focusRequester(focus),
            )

            ScopeRow(vm)

            Box(Modifier.fillMaxWidth().height(4.dp)) {
                if (vm.running) LinearProgressIndicator(progress = { vm.progress }, modifier = Modifier.fillMaxWidth())
            }

            val r = vm.result
            val status = when {
                vm.query.isBlank() -> null
                !GreekFold.Query(vm.query, false).isUsable -> "Type at least two letters."
                r == null -> if (vm.running) "Searching…" else null
                r.passageCount == 0 -> "Nothing found."
                else -> buildString {
                    append(count(r.passageCount, if (vm.scopeIsVerse) "line" else "passage"))
                    if (r.matchCount != r.passageCount) append(" · ").append(count(r.matchCount, "match", "matches"))
                    if (r.passageCount > r.hits.size) append(" · showing the first ${r.hits.size}")
                }
            }
            status?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 16.dp),
            ) {
                items(vm.rows, key = { row ->
                    when (row) {
                        is SearchRow.Heading -> row.key
                        is SearchRow.Hit -> row.hit.passageId
                    }
                }) { row ->
                    when (row) {
                        is SearchRow.Heading -> Heading(row)
                        is SearchRow.Hit -> HitRow(row.hit) {
                            keyboard?.hide()
                            onOpen(row.hit, vm.query, vm.wholeWords)
                        }
                    }
                }
            }
        }
    }
}

private fun count(n: Int, one: String, many: String = one + "s") = "%,d %s".format(n, if (n == 1) one else many)

/** All works ▾ · Book ▾ · Whole words */
@Composable
private fun ScopeRow(vm: SearchViewModel) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val work = vm.works.firstOrNull { it.id == vm.workId }
        if (vm.works.size > 1) {
            Picker(
                label = work?.displayTitle ?: "All works",
                selected = work != null,
                options = listOf<Pair<Long?, String>>(null to "All works") + vm.works.map { it.id to it.displayTitle },
                onPick = vm::onWork,
            )
        }
        if (work != null && work.bookCount > 1) {
            val books = vm.booksOf(work.id)
            val book = books.firstOrNull { it.id == vm.bookId }
            Picker(
                label = book?.label ?: "All ${work.bookCount} ${unitLabel(work.citation)}",
                selected = book != null,
                options = listOf<Pair<Long?, String>>(null to "All") + books.map { it.id to it.label },
                onPick = vm::onBook,
            )
        }
        FilterChip(
            selected = vm.wholeWords,
            onClick = { vm.onWholeWords(!vm.wholeWords) },
            label = { Text("Whole words") },
        )
    }
}

/** "book.line" -> "books" */
private fun unitLabel(citation: String): String {
    val u = citation.substringBefore('.')
    return if (u.endsWith("s") || u.endsWith("ch") || u.endsWith("sh")) u + "es" else u + "s"
}

@Composable
private fun Picker(label: String, selected: Boolean, options: List<Pair<Long?, String>>, onPick: (Long?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected,
            onClick = { open = true },
            label = {
                Text(label, fontFamily = GreekFont, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 220.dp))
            },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (id, text) ->
                DropdownMenuItem(
                    text = { Text(text, fontFamily = GreekFont) },
                    onClick = { open = false; onPick(id) },
                )
            }
        }
    }
}

@Composable
private fun Heading(h: SearchRow.Heading) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    ) {
        Text(
            h.title,
            fontFamily = GreekFont,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "${h.count}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun HitRow(hit: SearchHit, onClick: () -> Unit) {
    val mark = SpanStyle(background = searchHighlight())
    val refStyle = SpanStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
    )
    val text = buildAnnotatedString {
        if (hit.ref.isNotEmpty()) {
            pushStyle(refStyle); append(hit.ref); pop(); append("  ")
        }
        val base = length
        append(hit.snippet)
        hit.marks.forEach { addStyle(mark, base + it.first, base + it.last + 1) }
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Text(
            text,
            fontFamily = GreekFont,
            fontSize = 17.sp,
            lineHeight = 24.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
        HorizontalDivider()
    }
}

/** The tint for search matches, in the results and in the reader. */
@Composable
fun searchHighlight() = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
