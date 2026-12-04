package app.greekreader.data

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** One matching passage. [snippet] is a window of the passage text; [marks] are the matches in it. */
data class SearchHit(
    val passageId: Long,
    val bookId: Long,
    val workId: Long,
    val ref: String,
    val para: Int,
    val snippet: String,
    val marks: List<IntRange>,
    val matchCount: Int,
)

data class SearchResult(
    val hits: List<SearchHit>,       // at most MAX_HITS
    val passageCount: Int,           // all matching passages, including those past MAX_HITS
    val matchCount: Int,             // all matches
)

/**
 * Searches one author's text by reading it straight from the library (no index needed):
 * an author is at most a few million characters, which folds and scans in a second or two.
 */
object Searcher {
    const val MAX_HITS = 1000
    private const val BEFORE = 60     // snippet: chars kept before the first match
    private const val AFTER = 160     // and after it

    /** [books] in the order to report them; [onProgress] gets the share of books done (0..1). */
    suspend fun search(
        library: Library,
        books: List<Book>,
        query: GreekFold.Query,
        maxHits: Int = MAX_HITS,
        onProgress: (Float) -> Unit = {},
    ): SearchResult {
        val hits = ArrayList<SearchHit>()
        var passages = 0
        var matches = 0
        books.forEachIndexed { bi, b ->
            coroutineContext.ensureActive()
            library.forEachPassage(b.id) { id, ref, para, text ->
                val folded = GreekFold.fold(text)
                if (query.matches(folded)) {
                    passages++
                    val n = query.findIn(folded).size
                    matches += n
                    if (hits.size < maxHits) hits.add(hit(id, b, ref, para, text, query, n))
                }
                true
            }
            onProgress((bi + 1f) / books.size)
        }
        return SearchResult(hits, passages, matches)
    }

    private fun hit(id: Long, b: Book, ref: String, para: Int, text: String, q: GreekFold.Query, n: Int): SearchHit {
        val flat = text.replace('\n', ' ')
        val ranges = q.rangesIn(flat)
        val first = ranges.firstOrNull()?.first ?: 0
        var from = (first - BEFORE).coerceAtLeast(0)
        var to = (first + AFTER).coerceAtMost(flat.length)
        if (from > 0) flat.indexOf(' ', from).takeIf { it in from until first }?.let { from = it + 1 }
        if (to < flat.length) flat.lastIndexOf(' ', to).takeIf { it > first }?.let { to = it }
        val lead = if (from > 0) "… " else ""
        val snippet = lead + flat.substring(from, to) + if (to < flat.length) " …" else ""
        val shift = lead.length - from
        val marks = ranges.filter { it.first >= from && it.last < to }.map { (it.first + shift)..(it.last + shift) }
        return SearchHit(id, b.id, b.workId, ref, para, snippet, marks, n)
    }
}
