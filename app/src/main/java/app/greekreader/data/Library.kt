package app.greekreader.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File

data class Author(
    val id: Long,
    val nameEng: String,
    val nameGrc: String?,
    val workCount: Int,
)

data class Work(
    val id: Long,
    val authorId: Long,
    val urn: String,
    val titleEng: String?,
    val titleGrc: String?,
    val citation: String,      // e.g. "book.line", "chapter.verse", "line"
    val source: String,        // "perseus" or "first1k"
    val editionDesc: String?,
    val bookCount: Int,
    val firstBookId: Long,
) {
    val displayTitle: String get() = titleGrc ?: titleEng ?: urn
    /** Verse texts get a line-number gutter instead of inline refs. */
    val isVerse: Boolean get() = citation.substringAfterLast('.') == "line"
}

data class Book(
    val id: Long,
    val workId: Long,
    val ref: String?,          // null when the whole work is one book
    val label: String,
    val ord: Int,
    val passageCount: Int,
)

data class Passage(
    val id: Long,
    val ref: String,
    val para: Int,             // 0 = whole passage; 1, 2, ... = paragraphs of a long passage
    val text: String,
)

/** Where a citation like "Pl. Lg. 880e" lands: the book to open and the passage to start at. */
data class CiteTarget(
    val bookId: Long,
    val workUrn: String,
    val bookRef: String?,
    val ref: String,
    val para: Int,
    val exact: Boolean,        // false: the passage wasn't found, so the book (or the work) opens at its start
)

/** A book plus what the reader screen needs around it. */
data class BookContext(
    val book: Book,
    val work: Work,
    val authorName: String,
    val prevBookId: Long?,
    val nextBookId: Long?,
)

/**
 * Read-only access to greek.db (built by pipeline/build_db.py).
 * Row ids change on every rebuild, so anything saved across launches
 * (bookmarks, reading position) is keyed by work URN + citation refs instead.
 */
class Library private constructor(private val db: SQLiteDatabase) {

    fun close() = db.close()

    fun meta(key: String): String? =
        query("SELECT value FROM meta WHERE key = ?", arrayOf(key)) { it.getString(0) }.firstOrNull()

    fun authors(): List<Author> = query(
        """SELECT a.id, a.name_eng, a.name_grc, COUNT(w.id)
           FROM authors a JOIN works w ON w.author_id = a.id
           GROUP BY a.id ORDER BY a.sort_key""",
    ) { Author(it.getLong(0), it.getString(1), it.getStringOrNull(2), it.getInt(3)) }

    fun author(id: Long): Author? = query(
        """SELECT a.id, a.name_eng, a.name_grc, COUNT(w.id)
           FROM authors a JOIN works w ON w.author_id = a.id
           WHERE a.id = ? GROUP BY a.id""",
        arrayOf(id.toString()),
    ) { Author(it.getLong(0), it.getString(1), it.getStringOrNull(2), it.getInt(3)) }.firstOrNull()

    fun works(authorId: Long): List<Work> =
        query("$WORK_SELECT WHERE w.author_id = ? ORDER BY w.sort_key", arrayOf(authorId.toString()), ::readWork)

    fun work(id: Long): Work? =
        query("$WORK_SELECT WHERE w.id = ?", arrayOf(id.toString()), ::readWork).firstOrNull()

    fun books(workId: Long): List<Book> = query(
        """SELECT b.id, b.work_id, b.ref, b.label, b.ord,
                  (SELECT COUNT(*) FROM passages p WHERE p.book_id = b.id)
           FROM books b WHERE b.work_id = ? ORDER BY b.ord""",
        arrayOf(workId.toString()),
    ) { Book(it.getLong(0), it.getLong(1), it.getStringOrNull(2), it.getString(3), it.getInt(4), it.getInt(5)) }

    fun bookContext(bookId: Long): BookContext? {
        val book = query(
            "SELECT id, work_id, ref, label, ord FROM books WHERE id = ?",
            arrayOf(bookId.toString()),
        ) { Book(it.getLong(0), it.getLong(1), it.getStringOrNull(2), it.getString(3), it.getInt(4), 0) }
            .firstOrNull() ?: return null
        val work = work(book.workId) ?: return null
        val author = author(work.authorId)
        fun sibling(ord: Int): Long? = query(
            "SELECT id FROM books WHERE work_id = ? AND ord = ?",
            arrayOf(book.workId.toString(), ord.toString()),
        ) { it.getLong(0) }.firstOrNull()
        return BookContext(
            book = book,
            work = work,
            authorName = author?.let { it.nameGrc ?: it.nameEng } ?: "",
            prevBookId = sibling(book.ord - 1),
            nextBookId = sibling(book.ord + 1),
        )
    }

    fun passages(bookId: Long): List<Passage> = query(
        "SELECT id, ref, para, text FROM passages WHERE book_id = ? ORDER BY ord",
        arrayOf(bookId.toString()),
    ) { Passage(it.getLong(0), it.getString(1), it.getInt(2), it.getString(3)) }

    /** Every book of an author, in table-of-contents order (works by sort key, then books). */
    fun authorBooks(authorId: Long): List<Book> = query(
        """SELECT b.id, b.work_id, b.ref, b.label, b.ord
           FROM books b JOIN works w ON w.id = b.work_id
           WHERE w.author_id = ? ORDER BY w.sort_key, b.ord""",
        arrayOf(authorId.toString()),
    ) { Book(it.getLong(0), it.getLong(1), it.getStringOrNull(2), it.getString(3), it.getInt(4), 0) }

    /** Stream a book's passages without building a list (for search). Return false from [block] to stop. */
    fun forEachPassage(bookId: Long, block: (id: Long, ref: String, para: Int, text: String) -> Boolean) {
        db.rawQuery(
            "SELECT id, ref, para, text FROM passages WHERE book_id = ? ORDER BY ord",
            arrayOf(bookId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                if (!block(c.getLong(0), c.getString(1), c.getInt(2), c.getString(3))) return
            }
        }
    }

    /** Passages of a book from the one cited [fromRef] (or the start), at most [limit]. */
    fun passagesFrom(bookId: Long, fromRef: String?, limit: Int): List<Passage> {
        val b = bookId.toString()
        val start = fromRef?.let { r ->
            query("SELECT ord FROM passages WHERE book_id = ? AND ref = ? ORDER BY ord LIMIT 1", arrayOf(b, r)) { it.getInt(0) }
                .firstOrNull() ?: return emptyList()
        } ?: Int.MIN_VALUE
        return query(
            "SELECT id, ref, para, text FROM passages WHERE book_id = ? AND ord >= ? ORDER BY ord LIMIT ?",
            arrayOf(b, start.toString(), limit.toString()),
        ) { Passage(it.getLong(0), it.getString(1), it.getInt(2), it.getString(3)) }
    }

    /** Find a book by its stable identity (work URN + book ref). */
    fun findBook(workUrn: String, bookRef: String?): Long? {
        val sql = "SELECT b.id FROM books b JOIN works w ON w.id = b.work_id WHERE w.urn = ? AND " +
            if (bookRef == null) "b.ref IS NULL" else "b.ref = ?"
        val args = if (bookRef == null) arrayOf(workUrn) else arrayOf(workUrn, bookRef)
        return query(sql, args) { it.getLong(0) }.firstOrNull()
    }

    /**
     * Resolve a citation from another app (a lexicon's "Hdt. 4.25", "Pl. R. 409c", "Arist. EN 1104a3") to a
     * passage. [work] is the TLG work id ("tlg0059.tlg034"); [ref] the reference as cited. Editions number their
     * passages in their own way (Republic: book.page "4.409"; Thucydides: book.chapter.section), so the match is
     * tried several ways:
     *  - the edition's own refs: the exact ref, the passage that contains it (cited deeper than the edition
     *    goes), the first passage under it (cited less deep);
     *  - the same with a middle level skipped (Diogenes Laertius 1.81 = book 1, section 81; the edition has
     *    book.life.section);
     *  - another edition's book.section printed in the text (Soranus: Rose's in Ilberg's), exact, first;
     *  - the page and line markers in the text (table altrefs): Bekker "1104a3" (nearest line marker at or
     *    before it), Stephanus "774b", Casaubon "5.207c" (the book number dropped), printed pages "46.12"
     *    (page 46). Tried first when the ref has a page letter (Stephanus, Bekker, Casaubon);
     *  - a passage whose last part is the ref, then the book or the work's start (not exact).
     */
    fun resolveCitation(work: String, ref: String): CiteTarget? {
        val w = query(
            "$WORK_SELECT WHERE w.urn LIKE ? ORDER BY w.source = 'perseus' DESC LIMIT 1",
            arrayOf("urn:cts:greekLit:$work.%"), ::readWork,
        ).firstOrNull() ?: return null
        data class Row(val bookId: Long, val bookRef: String?, val ref: String, val para: Int) {
            // this.ref: a bare `ref` here is resolveCitation's parameter (the cited ref), which shadows the property,
            // and made every row "1.1.37" for Iliad 1.37, so only page-letter citations (Stephanus, Bekker) matched.
            val full get() = (if (bookRef == null) this.ref else "$bookRef.${this.ref}").lowercase()
        }
        val rows = query(
            """SELECT b.id, b.ref, p.ref, p.para FROM passages p JOIN books b ON b.id = p.book_id
               WHERE b.work_id = ? ORDER BY b.ord, p.ord""",
            arrayOf(w.id.toString()),
        ) { Row(it.getLong(0), it.getStringOrNull(1), it.getString(2), it.getInt(3)) }
        if (rows.isEmpty()) return null
        fun hit(r: Row, exact: Boolean = true) = CiteTarget(r.bookId, w.urn, r.bookRef, r.ref, r.para, exact)

        val want = ref.trim().lowercase().trimEnd('.')
        val variants = buildList {
            add(want)
            val head = want.substringBeforeLast('.', "")
            val last = want.substringAfterLast('.')
            Regex("""^(\d+)([a-f])(\d+)?$""").find(last)?.let { m ->
                val pre = if (head.isEmpty()) "" else "$head."
                if (m.groupValues[3].isNotEmpty()) add(pre + m.groupValues[1] + m.groupValues[2])
                add(pre + m.groupValues[1])
            }
        }

        fun strict(): CiteTarget? {
            for (v in variants) {
                rows.firstOrNull { it.full == v }?.let { return hit(it) }
                rows.filter { v.startsWith(it.full + ".") }.maxByOrNull { it.full.length }?.let { return hit(it) }
                rows.firstOrNull { it.full.startsWith("$v.") }?.let { return hit(it) }
            }
            return null
        }

        fun skipMiddle(): CiteTarget? {
            val parts = want.split('.')
            if (parts.size < 2) return null
            return rows.firstOrNull { r ->
                val f = r.full.split('.')
                f.size > parts.size && f[0] == parts[0] && f.takeLast(parts.size - 1) == parts.drop(1)
            }?.let { hit(it) }
        }

        data class Alt(val ref: String, val bookId: Long, val passageRef: String, val para: Int)
        val alts by lazy {
            try {
                query("SELECT ref, book_id, passage_ref, para FROM altrefs WHERE work_id = ?", arrayOf(w.id.toString())) {
                    Alt(it.getString(0).lowercase(), it.getLong(1), it.getString(2), it.getInt(3))
                }
            } catch (e: Exception) {
                emptyList()                                  // a library built before altrefs existed
            }
        }
        val bookRefs = rows.associate { it.bookId to it.bookRef }
        fun target(a: Alt) = CiteTarget(a.bookId, w.urn, bookRefs[a.bookId], a.passageRef, a.para, true)

        // Another edition's book.section printed in the text (Soranus: Rose's numbers in Ilberg): exact only.
        fun inlineSection(): CiteTarget? =
            if ('.' in want) alts.firstOrNull { it.ref == want }?.let { target(it) } else null

        fun markers(): CiteTarget? {
            if (alts.isEmpty()) return null
            val byRef = alts.associateBy { it.ref }
            val digits = { x: String -> x.isNotEmpty() && x.all(Char::isDigit) }
            // Pages with letters (Casaubon 207c) are cited with the book in front ("5.207c"); plain printed
            // pages are cited page.line ("46.12").
            val lettered = alts.count { Regex("""^\d+[a-z]$""").matches(it.ref) } > alts.count { digits(it.ref) }
            fun look(x: String): Alt? {
                byRef[x]?.let { return it }
                Regex("""^(.*[a-z])(\d+)$""").find(x)?.let { m ->       // Bekker 1104a3 -> line marker 1104a1
                    val page = m.groupValues[1]
                    val line = m.groupValues[2].toInt()
                    alts.filter { it.ref.length > page.length && it.ref.startsWith(page) && digits(it.ref.substring(page.length)) }
                        .filter { it.ref.substring(page.length).toInt() <= line }
                        .maxByOrNull { it.ref.substring(page.length).toInt() }?.let { return it }
                    byRef[page]?.let { return it }
                }
                if (digits(x)) alts.firstOrNull {                              // page "355" -> "355a"
                    it.ref.length == x.length + 1 && it.ref.startsWith(x) && it.ref.last().isLetter()
                }?.let { return it }
                return null
            }
            val tries = buildList {
                add(want)
                if ('.' in want) {
                    if (lettered) add(want.substringAfter('.'))
                    else if (want.substringAfter('.').toIntOrNull()?.let { it <= 40 } == true) add(want.substringBefore('.'))
                }
            }
            for (t in tries) look(t)?.let { return target(it) }
            return null
        }

        fun lastPart(): CiteTarget? {
            for (v in variants) {
                if ('.' !in v) rows.firstOrNull { it.full.substringAfterLast('.') == v }?.let { return hit(it) }
            }
            return null
        }

        val pageLetter = Regex("""\d[a-f]""").containsMatchIn(want)
        val steps: List<() -> CiteTarget?> =
            if (pageLetter) listOf({ markers() }, { strict() }, { skipMiddle() }, { lastPart() })
            else listOf({ inlineSection() }, { strict() }, { skipMiddle() }, { markers() }, { lastPart() })
        for (step in steps) step()?.let { return it }

        val first = want.substringBefore('.')
        rows.firstOrNull { it.bookRef?.lowercase() == first }?.let { return hit(it, exact = false) }
        return hit(rows.first(), exact = false)
    }

    /** Whether this greek.db has the lemma tables (pipeline/build_lemmas.py); older ones don't. */
    val hasLemmas: Boolean by lazy {
        query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'lemma_forms'") { true }.isNotEmpty()
    }

    /**
     * Dictionary headwords for one word form, most likely first (pipeline/build_lemmas.py ranks them).
     * Looked up by its folded form (GreekFold), so ἀνδρὸς, ἀνδρός and ΑΝΔΡΟΣ give the same answer.
     * Empty when the form is unknown or this greek.db has no lemma tables.
     */
    fun lemmas(word: String): List<String> {
        if (!hasLemmas) return emptyList()
        val form = GreekFold.fold(word).trim()
        if (form.isEmpty() || ' ' in form) return emptyList()
        val ids = query("SELECT ids FROM lemma_forms WHERE form = ?", arrayOf(form)) { it.getString(0) }
            .firstOrNull()?.split(',')?.mapNotNull { it.toLongOrNull() } ?: return emptyList()
        if (ids.isEmpty()) return emptyList()
        val names = query(
            "SELECT id, lemma FROM lemmas WHERE id IN (${ids.joinToString(",")})",
        ) { it.getLong(0) to it.getString(1) }.toMap()
        return ids.mapNotNull { names[it] }
    }

    /** Whether this greek.db has the parsing tables (pipeline/build_parses.py); older ones don't. */
    val hasParses: Boolean by lazy {
        query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'parse_forms'") { true }.isNotEmpty()
    }

    /** Whether this greek.db has the English index (pipeline/build_english.py). */
    val hasEnglish: Boolean by lazy {
        query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'eng_words'") { true }.isNotEmpty()
    }

    private val parseCodes: Map<Long, String> by lazy {
        if (!hasParses) emptyMap() else query("SELECT id, code FROM parse_codes") { it.getLong(0) to it.getString(1) }.toMap()
    }
    private val parseDial: Map<Long, String> by lazy {
        if (!hasParses) emptyMap() else query("SELECT id, dial FROM parse_dial") { it.getLong(0) to it.getString(1) }.toMap()
    }

    private fun lemmaNames(ids: Collection<Long>): Map<Long, String> =
        if (ids.isEmpty()) emptyMap()
        else ids.chunked(500).flatMap { ch ->
            query("SELECT id, lemma FROM parse_lemmas WHERE id IN (${ch.joinToString(",")})") { it.getLong(0) to it.getString(1) }
        }.toMap()

    /** Raw analyses of one lookup form (Parsing.refKey), or null if the tables don't have it. */
    private fun parseRow(key: String): Pair<Int, List<Triple<Long, Long, Long>>>? =
        query("SELECT n, a FROM parse_forms WHERE form = ?", arrayOf(key)) { it.getInt(0) to it.getString(1) }
            .firstOrNull()?.let { (n, a) ->
                n to a.split(',').mapNotNull { x ->
                    x.split('.').takeIf { it.size == 3 }?.let { Triple(it[0].toLong(), it[1].toLong(), it[2].toLong()) }
                }
            }

    /** Every analysis of a word form, most likely lemma first; tries movable ν and spelling variants. */
    fun parse(word: String): WordParse {
        val k = Parsing.refKey(word)
        if (!hasParses || k.isEmpty()) return WordParse(word, k, "", emptyList(), 0)
        var found = k
        var how = ""
        var row = parseRow(k)
        if (row == null) for (v in Parsing.variants(k)) { row = parseRow(v); if (row != null) { found = v; how = "spelling"; break } }
        if (row == null) return WordParse(word, k, "", emptyList(), 0)
        val names = lemmaNames(row.second.map { it.first }.toSet())
        val hits = row.second.mapNotNull { (l, c, d) ->
            val ln = names[l] ?: return@mapNotNull null
            Analysis(ln, parseCodes[c] ?: return@mapNotNull null, parseDial[d].orEmpty())
        }
        return WordParse(word, found, how, hits, row.first)
    }

    /** Every form of a lemma in the library, with its analyses for that lemma. */
    fun lemmaForms(lemma: String): List<LemmaForm> {
        if (!hasParses) return emptyList()
        val id = query("SELECT id FROM parse_lemmas WHERE lemma = ? ORDER BY n DESC LIMIT 1", arrayOf(lemma)) { it.getLong(0) }
            .firstOrNull() ?: return emptyList()
        val forms = query("SELECT forms FROM parse_lemma_forms WHERE lemma = ?", arrayOf(id.toString())) { it.getString(0) }
            .firstOrNull()?.split(' ')?.filter { it.isNotEmpty() } ?: return emptyList()
        val out = mutableListOf<LemmaForm>()
        forms.take(3000).chunked(400).forEach { ch ->
            val qs = ch.joinToString(",") { "?" }
            query("SELECT form, n, a FROM parse_forms WHERE form IN ($qs)", ch.toTypedArray()) {
                Triple(it.getString(0), it.getInt(1), it.getString(2))
            }.forEach { (f, n, a) ->
                a.split(',').forEach { x ->
                    val t = x.split('.')
                    if (t.size == 3 && t[0].toLongOrNull() == id) {
                        out.add(LemmaForm(f, parseCodes[t[1].toLong()] ?: return@forEach, parseDial[t[2].toLong()].orEmpty(), n))
                    }
                }
            }
        }
        return out
    }

    /** Greek words for an English word or phrase (LSJ's renderings), best first. */
    fun english(query: String): List<EnglishHit> {
        if (!hasEnglish) return emptyList()
        val words = Regex("[A-Za-z]+").findAll(query.lowercase()).map { it.value }
            .filter { it !in Parsing.ENG_STOP && it.length > 1 }.map(Parsing::engStem).distinct().toList()
        if (words.isEmpty()) return emptyList()
        var score: Map<Long, Double>? = null
        for (w in words) {
            val m = query("SELECT ids FROM eng_words WHERE word = ?", arrayOf(w)) { it.getString(0) }.firstOrNull()
                ?.split(',')?.mapNotNull { x -> x.split(':').takeIf { it.size == 2 }?.let { it[0].toLong() to it[1].toDouble() } }
                ?.toMap() ?: emptyMap()
            score = score?.let { s -> s.filterKeys { it in m }.mapValues { (k, v) -> v + m[k]!! } } ?: m
        }
        val best = score.orEmpty().entries.sortedByDescending { it.value }.take(40).map { it.key }
        if (best.isEmpty()) return emptyList()
        val rows = query("SELECT id, lemma, gloss FROM eng_lemmas WHERE id IN (${best.joinToString(",")})") {
            it.getLong(0) to EnglishHit(it.getString(1), it.getString(2))
        }.toMap()
        return best.mapNotNull { rows[it] }
    }

    private fun <T> query(sql: String, args: Array<String>? = null, map: (Cursor) -> T): List<T> =
        db.rawQuery(sql, args).use { c ->
            buildList { while (c.moveToNext()) add(map(c)) }
        }

    private fun readWork(c: Cursor) = Work(
        id = c.getLong(0), authorId = c.getLong(1), urn = c.getString(2),
        titleEng = c.getStringOrNull(3), titleGrc = c.getStringOrNull(4),
        citation = c.getString(5), source = c.getString(6), editionDesc = c.getStringOrNull(7),
        bookCount = c.getInt(8), firstBookId = c.getLong(9),
    )

    companion object {
        private const val WORK_SELECT = """
            SELECT w.id, w.author_id, w.urn, w.title_eng, w.title_grc, w.citation, w.source, w.edition_desc,
                   (SELECT COUNT(*) FROM books b WHERE b.work_id = w.id),
                   (SELECT b.id FROM books b WHERE b.work_id = w.id ORDER BY b.ord LIMIT 1)
            FROM works w"""

        fun open(file: File): Library = Library(
            SQLiteDatabase.openDatabase(
                file.path, null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ),
        )
    }
}

private fun Cursor.getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)
