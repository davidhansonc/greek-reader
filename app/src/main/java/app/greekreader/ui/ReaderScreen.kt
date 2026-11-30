package app.greekreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.greekreader.data.AiSettings
import app.greekreader.data.Library
import app.greekreader.data.Passage
import app.greekreader.data.ReadingPrefs
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun ReaderScreen(
    library: Library,
    prefs: ReadingPrefs,
    ai: AiSettings,
    bookId: Long,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onGoToBook: (Long) -> Unit,
) {
    val ctx = rememberQuery(library, bookId) { library.bookContext(bookId) }
    val passages = rememberQuery(library, bookId) { library.passages(bookId) }
    var fontSize by remember { mutableFloatStateOf(prefs.fontSize) }
    var aiTarget by remember { mutableStateOf<AiTarget?>(null) }

    val title = ctx?.let {
        if (it.work.bookCount > 1) "${it.work.displayTitle} · ${it.book.label}" else it.work.displayTitle
    } ?: ""

    ScreenScaffold(
        title = title,
        subtitle = ctx?.authorName,
        onBack = onBack,
        actions = {
            TextButton(onClick = { fontSize = (fontSize - 2f).coerceAtLeast(12f); prefs.fontSize = fontSize }) {
                Text("A−", fontSize = 14.sp)
            }
            TextButton(onClick = { fontSize = (fontSize + 2f).coerceAtMost(40f); prefs.fontSize = fontSize }) {
                Text("A+", fontSize = 18.sp)
            }
        },
    ) { padding ->
        if (ctx == null || passages == null) return@ScreenScaffold Loading(padding)

        val workUrn = ctx.work.urn
        val bookRef = ctx.book.ref
        LaunchedEffect(bookId) { prefs.saveLastRead(workUrn, bookRef, title) }

        // Restore the saved position by citation ref (row ids change between library versions).
        val startIndex = remember(passages) {
            prefs.position(workUrn, bookRef)?.let { pos ->
                passages.indexOfFirst { it.ref == pos.ref && it.para == pos.para }.takeIf { it >= 0 }
                    ?: passages.indexOfFirst { it.ref == pos.ref }.takeIf { it >= 0 }
            } ?: 0
        }
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = startIndex)
        LaunchedEffect(listState, passages) {
            snapshotFlow { listState.firstVisibleItemIndex }
                .distinctUntilChanged()
                .collect { i ->
                    passages.getOrNull(i)?.let { prefs.savePosition(workUrn, bookRef, it.ref, it.para) }
                }
        }

        // Selecting text offers Translate / Parse / Define (see SelectionToolbar.kt).
        val source = listOfNotNull(
            ctx.authorName.takeIf { it.isNotEmpty() },
            ctx.work.titleEng ?: ctx.work.displayTitle,
            ctx.book.label.takeIf { ctx.work.bookCount > 1 },
        ).joinToString(", ")
        val view = LocalView.current
        val toolbar = remember(view, passages) {
            ReaderTextToolbar(view) { action, text ->
                aiTarget = AiTarget(action, text, contextAround(passages, text, listState.firstVisibleItemIndex), source)
            }
        }

        val verse = ctx.work.isVerse
        CompositionLocalProvider(LocalTextToolbar provides toolbar) { SelectionContainer {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
            ) {
                itemsIndexed(passages, key = { _, p -> p.id }) { i, p ->
                    if (verse) VerseLine(p, i == 0, fontSize) else ProseBlock(p, fontSize)
                }
                item {
                    BookFooter(
                        prevId = ctx.prevBookId,
                        nextId = ctx.nextBookId,
                        onGoToBook = onGoToBook,
                    )
                }
            }
        } }

        aiTarget?.let { target ->
            AiSheet(
                target = target,
                settings = ai,
                onDismiss = { aiTarget = null },
                onOpenSettings = { aiTarget = null; onOpenSettings() },
            )
        }
    }
}

/**
 * The passages around a selection, for the AI to read it in context: the passage
 * containing the selection (or the top visible one) plus two on each side.
 */
private fun contextAround(passages: List<Passage>, selection: String, visibleIndex: Int): String {
    val probe = selection.take(40)
    val hit = passages.indexOfFirst { probe in it.text }
    val center = if (hit >= 0) hit else visibleIndex.coerceIn(0, (passages.size - 1).coerceAtLeast(0))
    val from = (center - 2).coerceAtLeast(0)
    val to = (center + 2).coerceAtMost(passages.size - 1)
    if (from > to) return ""
    return (from..to).joinToString("\n") { i ->
        val p = passages[i]
        if (p.ref.isNotEmpty() && p.para <= 1) "${p.ref} ${p.text}" else p.text
    }.take(4000)
}

/** Poetry: one line per row, line numbers every fifth line in a left gutter. */
@Composable
private fun VerseLine(p: Passage, first: Boolean, fontSize: Float) {
    val number = p.ref.substringAfterLast('.')
    val showNumber = first || (number.toIntOrNull()?.let { it % 5 == 0 } ?: true)
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.width(40.dp).padding(top = (fontSize * 0.25f).dp)) {
            if (showNumber) {
                Text(
                    number,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
        Text(
            p.text,
            fontFamily = GreekFont,
            fontSize = fontSize.sp,
            lineHeight = (fontSize * 1.45f).sp,
        )
    }
}

/** Prose: each section is a paragraph, its ref shown inline. Split paragraphs repeat no ref. */
@Composable
private fun ProseBlock(p: Passage, fontSize: Float) {
    val refColor = MaterialTheme.colorScheme.primary
    val text = buildAnnotatedString {
        if (p.para <= 1 && p.ref.isNotEmpty()) {
            withStyle(SpanStyle(fontSize = 0.65.em, fontWeight = FontWeight.Bold, color = refColor)) {
                append(p.ref)
            }
            append(" ")
        }
        append(p.text)
    }
    Text(
        text,
        fontFamily = GreekFont,
        fontSize = fontSize.sp,
        lineHeight = (fontSize * 1.5f).sp,
        textAlign = TextAlign.Start,
        modifier = Modifier.padding(bottom = (fontSize * 0.5f).dp),
    )
}

@Composable
private fun BookFooter(prevId: Long?, nextId: Long?, onGoToBook: (Long) -> Unit) {
    if (prevId == null && nextId == null) return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (prevId != null) OutlinedButton(onClick = { onGoToBook(prevId) }) { Text("← Previous") }
        else Spacer(Modifier.width(1.dp))
        if (nextId != null) Button(onClick = { onGoToBook(nextId) }) { Text("Next →") }
    }
}
