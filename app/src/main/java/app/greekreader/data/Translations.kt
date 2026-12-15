package app.greekreader.data

import android.database.sqlite.SQLiteDatabase
import java.io.File

/** One English version of a work (english.db, built by pipeline/build_translations.py). */
data class Translation(
    val id: Long,
    val translator: String?,
    val year: String?,
    val license: String?,
    val source: String,        // "perseus" or "first1k"
) {
    /** "Murray (1924–1925)": the translator's surname and the date, for the picker. */
    val shortLabel: String
        get() {
            val name = translator?.substringBefore(';')?.trim()
                ?.split(' ')?.lastOrNull { it.isNotBlank() && !it.endsWith('.') } ?: "English"
            return year?.let { "$name (${it.replace('-', '–')})" } ?: name
        }

    /** The attribution line under the text: translator, date, where it came from and its license. */
    val credit: String
        get() {
            val by = listOfNotNull(translator?.substringBefore(';')?.trim(), year?.replace('-', '–')).joinToString(", ")
            val from = if (source == "first1k") "First1KGreek" else "Perseus Digital Library"
            val lic = when {
                license == null -> null
                "by-sa" in license -> "CC BY-SA"
                else -> license
            }
            return listOfNotNull(by.takeIf { it.isNotEmpty() }?.let { "Tr. $it" }, from, lic).joinToString(" · ")
        }
}

/** The English for one Greek passage: the text, and the Greek passages it covers (indexes into the book's list). */
data class EnglishPassage(val text: String, val from: Int, val to: Int)

/**
 * Read-only access to english.db, the optional download beside greek.db. Every English segment is anchored to
 * the Greek passage where it starts, by greek.db's own refs (works.urn without its edition, books.ref or '',
 * passages.ref), so a segment covers its anchor and every Greek passage up to the next anchor.
 */
class Translations private constructor(private val db: SQLiteDatabase) {

    fun close() = db.close()

    /**
     * The English versions of a work (its greek.db edition URN): those cited like the Greek (95% of their refs
     * found) before the rest, then the newest first (Smith's Thucydides of 1919 before Hobbes's of 1843).
     */
    fun forWork(editionUrn: String): List<Translation> = query(
        """SELECT id, translator, year, license, source FROM translations
           WHERE work_urn = ? ORDER BY matched >= 0.95 DESC, substr(year, 1, 4) DESC, id""",
        arrayOf(workUrn(editionUrn)),
    ) {
        Translation(
            it.getLong(0), it.str(1), it.str(2), it.str(3), it.getString(4),
        )
    }

    /** A book's English: Greek passage ref -> text, for the segments anchored in that book. */
    fun book(translationId: Long, bookRef: String?): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        db.rawQuery(
            "SELECT passage_ref, text FROM segments WHERE translation_id = ? AND book_ref = ? ORDER BY ord",
            arrayOf(translationId.toString(), bookRef ?: ""),
        ).use { c ->
            while (c.moveToNext()) {
                val ref = c.getString(0)
                val text = c.getString(1)
                out[ref] = out[ref]?.let { "$it\n$text" } ?: text
            }
        }
        return out
    }

    private fun <T> query(sql: String, args: Array<String>? = null, row: (android.database.Cursor) -> T): List<T> =
        db.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(row(c)) } }

    private fun android.database.Cursor.str(i: Int): String? = if (isNull(i)) null else getString(i)

    companion object {
        const val DB_NAME = "english.db"

        fun open(file: File): Translations = Translations(
            SQLiteDatabase.openDatabase(
                file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ),
        )

        /** urn:cts:greekLit:tlg0012.tlg001.perseus-grc2 -> urn:cts:greekLit:tlg0012.tlg001 */
        fun workUrn(editionUrn: String): String {
            val head = editionUrn.substringBeforeLast(':')
            val ids = editionUrn.substringAfterLast(':').split('.').take(2).joinToString(".")
            return "$head:$ids"
        }

        /**
         * The English for the Greek passage at [index] of a book's [refs] (one per passage, in order; a long
         * passage's paragraphs repeat its ref): the segment anchored at or nearest before it. Null if none is.
         */
        fun at(english: Map<String, String>, refs: List<String>, index: Int): EnglishPassage? {
            if (english.isEmpty() || index !in refs.indices) return null
            var from = index
            while (from >= 0 && refs[from] !in english) from--
            if (from < 0) return null
            while (from > 0 && refs[from - 1] == refs[from]) from--       // the first paragraph of that passage
            var to = index
            while (to + 1 < refs.size && (refs[to + 1] == refs[to] || refs[to + 1] !in english)) to++
            return EnglishPassage(english.getValue(refs[from]), from, to)
        }
    }
}
