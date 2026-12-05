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
     * Resolve a citation from another app (a lexicon's "Hdt. 4.25", "Pl. R. 409c", "Arist. Pol. 1315a3") to a
     * passage. [work] is the TLG work id ("tlg0059.tlg034"); [ref] the reference as cited. Editions number their
     * passages in their own way (Republic: book.page "4.409"; Politics: book.Bekker "5.1315a"; Thucydides:
     * book.chapter.section), so the match is loose: the exact ref, then the passage that contains it (cited
     * deeper than the edition goes), then the first passage under it (cited less deep), then a passage whose last
     * part is the ref (Stephanus and Bekker pages, which run on across books). Line letters and line numbers
     * after a page ("409c", "1315a3") are dropped in turn when nothing matches.
     */
    fun resolveCitation(work: String, ref: String): CiteTarget? {
        val w = query(
            "$WORK_SELECT WHERE w.urn LIKE ? ORDER BY w.source = 'perseus' DESC LIMIT 1",
            arrayOf("urn:cts:greekLit:$work.%"), ::readWork,
        ).firstOrNull() ?: return null
        data class Row(val bookId: Long, val bookRef: String?, val ref: String, val para: Int) {
            val full get() = if (bookRef == null) ref else "$bookRef.$ref"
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
            Regex("""^(\d+)([a-e])(\d+)?$""").find(last)?.let { m ->
                val pre = if (head.isEmpty()) "" else "$head."
                if (m.groupValues[3].isNotEmpty()) add(pre + m.groupValues[1] + m.groupValues[2])
                add(pre + m.groupValues[1])
            }
        }
        for (v in variants) {
            rows.firstOrNull { it.full.lowercase() == v }?.let { return hit(it) }
            rows.filter { v.startsWith(it.full.lowercase() + ".") }.maxByOrNull { it.full.length }?.let { return hit(it) }
            rows.firstOrNull { it.full.lowercase().startsWith("$v.") }?.let { return hit(it) }
            if ('.' !in v) rows.firstOrNull { it.full.lowercase().substringAfterLast('.') == v }?.let { return hit(it) }
        }
        val first = want.substringBefore('.')
        rows.firstOrNull { it.bookRef?.lowercase() == first }?.let { return hit(it, exact = false) }
        return hit(rows.first(), exact = false)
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
