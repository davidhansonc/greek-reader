package app.greekreader.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import app.greekreader.data.Parsing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.greekreader.data.AiSettings
import app.greekreader.data.Correction
import app.greekreader.data.CorrectionStore
import app.greekreader.data.FixSpan
import app.greekreader.data.GreekFold
import app.greekreader.data.Bookmark
import app.greekreader.data.BookmarkStore
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.platform.LocalDensity
import app.greekreader.data.Work
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import app.greekreader.platform.COMPACT_TOP_BAR
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import app.greekreader.data.Library
import app.greekreader.data.Passage
import app.greekreader.data.Patcher
import app.greekreader.data.ReadingPrefs
import app.greekreader.data.Translation
import app.greekreader.data.Translations
import androidx.compose.runtime.mutableIntStateOf
import app.greekreader.platform.ReaderSelection
import app.greekreader.platform.rememberOpenMap
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun ReaderScreen(
    library: Library,
    prefs: ReadingPrefs,
    ai: AiSettings,
    corrections: CorrectionStore,
    bookmarks: BookmarkStore,
    bookId: Long,
    jumpRef: String? = null,          // open at this passage (from a search result)...
    jumpPara: Int = 0,
    highlight: String? = null,        // ...and highlight this search in the book
    highlightWholeWords: Boolean = false,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onSearch: (work: Work, bookId: Long) -> Unit,
    onGoToBook: (Long) -> Unit,
    onCite: (work: String, ref: String) -> Unit,   // a passage cited in a Lexicon entry
    translations: Translations? = null,              // english.db, if downloaded (Settings)
) {
    val ctx = rememberQuery(library, bookId) { library.bookContext(bookId) }
    val passages = rememberQuery(library, bookId) { library.passages(bookId) }
    var fontSize by remember { mutableFloatStateOf(prefs.fontSize) }
    var aiTarget by remember { mutableStateOf<AiTarget?>(null) }
    var fixTarget by remember { mutableStateOf<FixTarget?>(null) }
    var fixMessage by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Correction?>(null) }
    // Saved with the screen: back from a passage cited in an entry, the Lexicon opens again where it was.
    var lex by rememberSaveable(stateSaver = LexState.Saver) { mutableStateOf<LexState?>(null) }
    var marks by remember(highlight, highlightWholeWords) {
        mutableStateOf(highlight?.let { GreekFold.Query(it, highlightWholeWords) }?.takeIf { it.isUsable })
    }
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    /** The passage on the reading line: what the bookmark button marks, and what the English follows. */
    var here by remember { mutableStateOf<Passage?>(null) }
    var hereIndex by remember { mutableIntStateOf(-1) }

    // The English (english.db): this work's translations, the one picked, and this book's English by passage ref.
    val workUrn0 = ctx?.work?.urn
    val versions = rememberQuery(translations, workUrn0) {
        if (translations == null || workUrn0 == null) emptyList()
        else runCatching { translations.forWork(workUrn0) }.getOrDefault(emptyList())
    }.orEmpty()
    var pickedId by remember(versions) {
        mutableStateOf(
            (versions.firstOrNull { v -> workUrn0 != null && v.translator == prefs.englishChoice(workUrn0) }
                ?: versions.firstOrNull())?.id,
        )
    }
    val picked: Translation? = versions.firstOrNull { it.id == pickedId }
    var showEnglish by remember { mutableStateOf(prefs.englishOpen) }
    val bookRef0 = ctx?.book?.ref
    val bookEnglish = rememberQuery(translations, picked?.id, bookId, bookRef0) {
        if (translations == null || picked == null || ctx == null) null
        else runCatching { translations.book(picked.id, bookRef0) }.getOrNull()
    }

    val title = ctx?.let {
        if (it.work.bookCount > 1) "${it.work.displayTitle} · ${it.book.label}" else it.work.displayTitle
    } ?: ""

    ScreenScaffold(
        title = title,
        subtitle = ctx?.authorName,
        onBack = onBack,
        snackbarHost = { SnackbarHost(snack) },
        actions = {
            val h = here
            val openMap = rememberOpenMap()
            val mark = if (ctx != null && h != null) bookmarks.find(ctx.work.urn, ctx.book.ref, h.ref, h.para) else null
            fun tell(msg: String, undo: () -> Unit) = scope.launch {
                snack.currentSnackbarData?.dismiss()
                if (snack.showSnackbar(msg, "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
            }
            // What the buttons (or, on the phone, the ⋮ menu) do; null where it doesn't apply here.
            val toggleBookmark: (() -> Unit)? = if (ctx != null && h != null) {
                {
                    if (mark != null) {
                        val i = bookmarks.remove(mark)
                        tell("Removed ${mark.label}") { bookmarks.add(mark, i) }
                    } else {
                        val b = Bookmark(
                            workUrn = ctx.work.urn, bookRef = ctx.book.ref, ref = h.ref, para = h.para,
                            title = title, author = ctx.authorName, at = System.currentTimeMillis(),
                        )
                        bookmarks.add(b)
                        tell("Bookmarked ${b.label}") { bookmarks.remove(b) }
                    }
                }
            } else null
            // The places cited in this passage, in Ancient Maps.
            val showPlaces: (() -> Unit)? = if (ctx != null && h != null && openMap != null) {
                {
                    openMap(AncientMaps.passage(ctx.work.urn, listOfNotNull(ctx.book.ref?.takeIf { it.isNotEmpty() }, h.ref.takeIf { it.isNotEmpty() }).joinToString(".")))
                }
            } else null
            // The English beside the Greek, following the reading line (EnglishPanel.kt).
            val englishOn = showEnglish && lex == null
            val toggleEnglish: (() -> Unit)? = if (versions.isNotEmpty()) {
                {
                    showEnglish = !englishOn
                    prefs.englishOpen = showEnglish
                    if (showEnglish) lex = null
                }
            } else null
            val smaller = { fontSize = (fontSize - 2f).coerceAtLeast(12f); prefs.fontSize = fontSize }
            val larger = { fontSize = (fontSize + 2f).coerceAtMost(40f); prefs.fontSize = fontSize }

            if (marks != null) {
                IconButton(onClick = { marks = null }) {
                    Icon(Icons.Filled.Close, contentDescription = "Clear search highlights")
                }
            }
            if (!COMPACT_TOP_BAR) {
                toggleBookmark?.let {
                    IconButton(onClick = it) {
                        Icon(
                            bookmarkVector(mark != null),
                            contentDescription = if (mark != null) "Remove bookmark" else "Bookmark this place",
                        )
                    }
                }
                showPlaces?.let {
                    IconButton(onClick = it) {
                        Icon(Icons.Filled.Place, contentDescription = "Places in this passage (Ancient Maps)")
                    }
                }
                toggleEnglish?.let {
                    TextButton(onClick = it) {
                        Text("EN", fontWeight = if (englishOn) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            if (ctx != null) {
                // The Reference panel (parsing, dictionaries, English -> Greek), as in the Greek Bible app.
                // Search is on the author and work pages.
                IconButton(onClick = { lex = if (lex == null) LexState("") else null }) {
                    Icon(bookVector, contentDescription = "Reference: parsing and dictionaries")
                }
            }
            if (!COMPACT_TOP_BAR) {
                TextButton(onClick = smaller) { Text("A−", fontSize = 14.sp) }
                TextButton(onClick = larger) { Text("A+", fontSize = 18.sp) }
            } else {
                // The phone: the rest in one menu, so the title keeps the room.
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        toggleBookmark?.let { act ->
                            DropdownMenuItem(
                                text = { Text(if (mark != null) "Remove bookmark" else "Bookmark this place") },
                                leadingIcon = { Icon(bookmarkVector(mark != null), contentDescription = null) },
                                onClick = { menu = false; act() },
                            )
                        }
                        toggleEnglish?.let { act ->
                            DropdownMenuItem(
                                text = { Text("English") },
                                leadingIcon = { Text("EN", fontWeight = FontWeight.Bold, fontSize = 13.sp) },
                                trailingIcon = { if (englishOn) Icon(Icons.Filled.Check, contentDescription = "Showing") },
                                onClick = { menu = false; act() },
                            )
                        }
                        showPlaces?.let { act ->
                            DropdownMenuItem(
                                text = { Text("Places in this passage") },
                                leadingIcon = { Icon(Icons.Filled.Place, contentDescription = null) },
                                onClick = { menu = false; act() },
                            )
                        }
                        // Text size: the menu stays open, so a few taps get it right.
                        Row(
                            Modifier.padding(start = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Text size", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp))
                            TextButton(onClick = smaller, enabled = fontSize > 12f) { Text("A−", fontSize = 14.sp) }
                            TextButton(onClick = larger, enabled = fontSize < 40f) { Text("A+", fontSize = 18.sp) }
                        }
                    }
                }
            }
        },
    ) { padding ->
        if (ctx == null || passages == null) return@ScreenScaffold Loading(padding)

        val workUrn = ctx.work.urn
        val bookRef = ctx.book.ref
        LaunchedEffect(bookId) { prefs.saveLastRead(workUrn, bookRef, title) }
        val verse = ctx.work.isVerse

        // Your corrections (CorrectionStore) laid over the library text, with the changed spans marked.
        val fixes = corrections.forBook(workUrn, bookRef)
        val shown = remember(passages, fixes) {
            val byPassage = fixes.groupBy { it.ref to it.para }
            passages.map { p ->
                val cs = byPassage[p.ref to p.para] ?: return@map Shown(p, emptyList())
                val patched = Patcher.apply(p.text, cs)
                Shown(p.copy(text = patched.text), patched.spans)
            }
        }

        // Restore the saved position by citation ref (row ids change between library versions).
        // A search result opens at its passage instead.
        val startIndex = remember(passages) {
            jumpRef?.let { r ->
                passages.indexOfFirst { it.ref == r && it.para == jumpPara }.takeIf { it >= 0 }
                    ?: passages.indexOfFirst { it.ref == r }.takeIf { it >= 0 }
            }?.let { return@remember (it - if (verse) 3 else 0).coerceAtLeast(0) }
            prefs.position(workUrn, bookRef)?.let { pos ->
                passages.indexOfFirst { it.ref == pos.ref && it.para == pos.para }.takeIf { it >= 0 }
                    ?: passages.indexOfFirst { it.ref == pos.ref }.takeIf { it >= 0 }
            } ?: 0
        }
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = startIndex)
        // The reading line, as in the Greek Bible app: verse, the 4th line from the top (a passage opened
        // from a bookmark or search lands there); prose, the paragraph at the top.
        val density = LocalDensity.current
        LaunchedEffect(listState, passages, verse) {
            snapshotFlow {
                val lh = with(density) { (fontSize * if (verse) 1.45f else 1.5f).sp.toPx() }
                val y = lh * if (verse) 3.5f else 0.5f
                listState.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.index < passages.size && it.offset + it.size > y }?.index
                    ?: listState.firstVisibleItemIndex.coerceAtMost(passages.size - 1)
            }
                .distinctUntilChanged()
                .collect { i -> here = passages.getOrNull(i); hereIndex = i }
        }
        LaunchedEffect(listState, passages) {
            snapshotFlow { listState.firstVisibleItemIndex }
                .distinctUntilChanged()
                .collect { i ->
                    passages.getOrNull(i)?.let { prefs.savePosition(workUrn, bookRef, it.ref, it.para) }
                }
        }

        val englishShown = showEnglish && lex == null && picked != null

        // Selecting text offers Lexicon / Translate / Parse / Define / Explain / Fix (platform/Platform.kt: ReaderSelection).
        val source = listOfNotNull(
            ctx.authorName.takeIf { it.isNotEmpty() },
            ctx.work.titleEng ?: ctx.work.displayTitle,
            ctx.book.label.takeIf { ctx.work.bookCount > 1 },
        ).joinToString(", ")
        ReaderSelection(
            onAiAction = { action, text ->
                val texts = shown.map { it.passage }
                aiTarget = AiTarget(action, text, contextAround(texts, text, listState.firstVisibleItemIndex), source)
            },
            onFix = { text ->
                // Fixes are anchored in the library's own text, so look the selection up there.
                val sel = Patcher.nfc(text)
                val first = listState.firstVisibleItemIndex
                val hits = passages.indices.filter { sel in Patcher.flat(passages[it].text) }
                if (hits.isEmpty()) {
                    fixMessage = if (shown.any { sel in Patcher.flat(it.passage.text) }) {
                        "That selection includes text you've already corrected. Delete that correction " +
                            "(Settings → Text corrections) and make one fix covering both."
                    } else {
                        "Select text within a single ${if (verse) "line" else "section"}, " +
                            "without the section number."
                    }
                } else {
                    val i = hits.minBy { if (it >= first) it - first else first - it + passages.size }
                    val p = passages[i]
                    fixTarget = FixTarget(
                        passage = p,
                        selection = sel,
                        offsets = Patcher.occurrences(p.text, sel),
                        citation = listOfNotNull(bookRef, p.ref.takeIf { it.isNotEmpty() }).joinToString("."),
                    )
                }
            },
            onLexicon = { text -> lex = LexState(text) },
        ) { BoxWithConstraints(Modifier.fillMaxSize()) {
            // The English at the side (a wide window) takes its room from the text; at the bottom (the phone), the
            // book's end can still scroll up past it.
            val side = if (englishShown) englishSideWidth(maxWidth) else null
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp + (side ?: 0.dp),
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + if (englishShown && side == null) 320.dp else 24.dp,
                ),
            ) {
                // Tapping tinted (corrected) text opens that fix for editing.
                val onFixTap: (String) -> Unit = { id -> editing = fixes.firstOrNull { it.id == id } }
                val q = marks
                // While the Reference panel is open, tapping a word looks it up.
                val onWord: ((String) -> Unit)? = if (lex != null) { w -> lex = LexState(w, dict = lex?.dict) } else null
                itemsIndexed(shown, key = { _, s -> s.passage.id }) { i, s ->
                    if (verse) VerseLine(s, i == 0, fontSize, q, onFixTap, onWord) else ProseBlock(s, fontSize, q, onFixTap, onWord)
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

        lex?.let { l ->
            LexiconSheet(
                state = l,
                library = library,
                prefs = prefs,
                onChange = { lex = it },
                onCite = onCite,
                onDismiss = { lex = null },
                ai = ai,
            )
        }

        if (englishShown && picked != null) {
            val refs = remember(passages) { passages.map { it.ref } }
            val now = remember(bookEnglish, refs, hereIndex) {
                bookEnglish?.let { Translations.at(it, refs, hereIndex.coerceAtLeast(0)) }
            }
            val covers = now?.let {
                fun cite(i: Int) = listOfNotNull(bookRef, refs[i].takeIf { r -> r.isNotEmpty() }).joinToString(".")
                if (refs[it.from] == refs[it.to]) cite(it.from) else "${cite(it.from)}–${refs[it.to]}"
            }
            EnglishPanel(
                versions = versions,
                chosen = picked,
                english = now,
                covers = covers,
                loading = bookEnglish == null,
                fontSize = fontSize,
                onChoose = { v ->
                    pickedId = v.id
                    v.translator?.let { prefs.setEnglishChoice(workUrn, it) }
                },
                onDismiss = { showEnglish = false; prefs.englishOpen = false },
            )
        }

        aiTarget?.let { target ->
            AiSheet(
                target = target,
                settings = ai,
                onDismiss = { aiTarget = null },
                onOpenSettings = { aiTarget = null; onOpenSettings() },
            )
        }

        fixTarget?.let { t ->
            FixTextDialog(
                target = t,
                onDismiss = { fixTarget = null },
                onSave = { corrected, occurrence, kind, note ->
                    fixTarget = null
                    scope.launch {
                        corrections.add(
                            workUrn = workUrn, bookRef = bookRef, ref = t.passage.ref, para = t.passage.para,
                            original = t.selection, corrected = corrected, occurrence = occurrence,
                            kind = kind, note = note, source = ctx.work.source, label = title,
                        )
                    }
                },
            )
        }

        editing?.let { c ->
            EditFixDialog(
                correction = c,
                onDismiss = { editing = null },
                onSave = { corrected, kind, note ->
                    editing = null
                    scope.launch { corrections.update(c.id, corrected, kind, note) }
                },
                onDelete = {
                    editing = null
                    scope.launch { corrections.delete(setOf(c.id)) }
                },
            )
        }

        fixMessage?.let { msg ->
            AlertDialog(
                onDismissRequest = { fixMessage = null },
                confirmButton = { TextButton(onClick = { fixMessage = null }) { Text("OK") } },
                text = { Text(msg) },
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
    val hit = passages.indexOfFirst { probe in Patcher.flat(it.text) }
    val center = if (hit >= 0) hit else visibleIndex.coerceIn(0, (passages.size - 1).coerceAtLeast(0))
    val from = (center - 2).coerceAtLeast(0)
    val to = (center + 2).coerceAtMost(passages.size - 1)
    if (from > to) return ""
    return (from..to).joinToString("\n") { i ->
        val p = passages[i]
        if (p.ref.isNotEmpty() && p.para <= 1) "${p.ref} ${p.text}" else p.text
    }.take(4000)
}

/** A passage as displayed: corrections applied, [fixed] = where each correction landed. */
private data class Shown(val passage: Passage, val fixed: List<FixSpan>)

/** Corrected text gets a light tint so you can see what differs from the library. */
@Composable
private fun fixedStyle() = TextLinkStyles(style = SpanStyle(background = MaterialTheme.colorScheme.tertiaryContainer))

/** Tint each corrected span and make it tappable; [base] = where the passage text starts in the builder. */
private fun AnnotatedString.Builder.markFixes(
    fixed: List<FixSpan>, base: Int, style: TextLinkStyles, onTap: (String) -> Unit,
) {
    fixed.forEach { f ->
        val link = LinkAnnotation.Clickable(tag = f.id, styles = style) { onTap(f.id) }
        addLink(link, base + f.range.first, base + f.range.last + 1)
    }
}

/**
 * Each "\n" in a passage is a change of speaker (see pipeline/parse_tei.py).
 * Make each speaker's part its own paragraph with a first-line indent. The ranges
 * are contiguous (each one takes the gap character at its end), so the paragraph
 * boundaries alone break the lines, with no blank line between them.
 */
private fun AnnotatedString.Builder.indentSpeakers(text: String, base: Int, fontSize: Float) {
    var nl = text.indexOf('\n')
    while (nl >= 0) {
        val next = text.indexOf('\n', nl + 1)
        val end = if (next < 0) base + text.length else base + next + 1
        if (base + nl + 1 < end) {
            // In sp, not em: the Mac (Compose for Desktop) can only indent by sp.
            addStyle(ParagraphStyle(textIndent = TextIndent(firstLine = (fontSize * 1.5f).sp)), base + nl + 1, end)
        }
        nl = next
    }
}

/** Tint each search match in [text]; [base] = where the text starts in the builder. */
private fun AnnotatedString.Builder.markSearch(text: String, base: Int, q: GreekFold.Query?, style: SpanStyle) {
    q?.rangesIn(text)?.forEach { addStyle(style, base + it.first, base + it.last + 1) }
}

/** Poetry: one line per row, line numbers every fifth line in a left gutter. */
@Composable
private fun VerseLine(s: Shown, first: Boolean, fontSize: Float, q: GreekFold.Query?, onFixTap: (String) -> Unit,
                      onWord: ((String) -> Unit)? = null) {
    val p = s.passage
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
        val style = fixedStyle()
        val hl = SpanStyle(background = searchHighlight())
        val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
        Text(
            buildAnnotatedString {
                append(p.text)
                markSearch(p.text, 0, q, hl)
                markFixes(s.fixed, 0, style, onFixTap)
            },
            fontFamily = GreekFont,
            fontSize = fontSize.sp,
            lineHeight = (fontSize * 1.45f).sp,
            onTextLayout = { layout[0] = it },
            modifier = Modifier.wordTaps(onWord, layout),
        )
    }
}

/** Prose: each section is a paragraph, its ref shown inline. Split paragraphs repeat no ref. */
@Composable
private fun ProseBlock(s: Shown, fontSize: Float, q: GreekFold.Query?, onFixTap: (String) -> Unit,
                       onWord: ((String) -> Unit)? = null) {
    val p = s.passage
    val refColor = MaterialTheme.colorScheme.primary
    val style = fixedStyle()
    val hl = SpanStyle(background = searchHighlight())
    val text = buildAnnotatedString {
        if (p.para <= 1 && p.ref.isNotEmpty()) {
            withStyle(SpanStyle(fontSize = 0.65.em, fontWeight = FontWeight.Bold, color = refColor)) {
                append(p.ref)
            }
            append(" ")
        }
        val base = length
        // The "\n"s become spaces here (same length, so fix offsets still line up);
        // indentSpeakers' paragraph styles do the line breaking. A literal "\n" at a
        // paragraph-style boundary would render as an extra blank line.
        val flat = p.text.replace('\n', ' ')
        append(flat)
        markSearch(flat, base, q, hl)
        markFixes(s.fixed, base, style, onFixTap)
        indentSpeakers(p.text, base, fontSize)
    }
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    Text(
        text,
        fontFamily = GreekFont,
        fontSize = fontSize.sp,
        lineHeight = (fontSize * 1.5f).sp,
        textAlign = TextAlign.Start,
        onTextLayout = { layout[0] = it },
        modifier = Modifier.padding(bottom = (fontSize * 0.5f).dp).wordTaps(onWord, layout),
    )
}

/** With [onWord], a tap on a word of this text reports the word (the Reference panel is open). */
private fun Modifier.wordTaps(onWord: ((String) -> Unit)?, layout: Array<TextLayoutResult?>): Modifier =
    if (onWord == null) this else pointerInput(onWord) {
        detectTapGestures { pos ->
            val l = layout[0] ?: return@detectTapGestures
            wordAt(l.layoutInput.text.text, l.getOffsetForPosition(pos))?.let(onWord)
        }
    }

/** The Greek word around offset [i] of [t], or null. */
private fun wordAt(t: String, i0: Int): String? {
    fun isW(c: Char) = Character.isLetter(c) || Character.getType(c) == Character.NON_SPACING_MARK.toInt() || c in "\u1fbd\u1fbf\u2019'"
    var i = i0.coerceIn(0, t.length)
    if (i >= t.length || !isW(t[i])) { if (i > 0 && isW(t[i - 1])) i-- else return null }
    var a = i; var b = i + 1
    while (a > 0 && isW(t[a - 1])) a--
    while (b < t.length && isW(t[b])) b++
    return t.substring(a, b).takeIf { Parsing.isGreek(it) }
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
