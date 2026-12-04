package app.greekreader.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A passage the AI's answer points to. [confirmed] = the AI saw it in a search or reading. */
data class AskPassage(
    val bookId: Long,
    val ref: String,
    val para: Int,
    val heading: String,       // "Ἰλιάς · Book 1"
    val text: String,
    val why: String,
    val confirmed: Boolean,
)

data class AskAnswer(
    val question: String,
    val text: String,
    val passages: List<AskPassage>,
    val missing: List<String>,  // citations that matched nothing in the library
    val log: List<String>,
)

/**
 * AI search, as in the Greek Bible app's "Ask": Claude answers a question or loose request about one
 * author's works, using tools that search and read this app's own text (within the reader's scope),
 * and cites the passages its answer rests on.
 *
 * Books are named to the model by their row id ("b123"), works by theirs ("w12"); both are only
 * used within one question.
 */
class AiSearch(
    private val library: Library,
    private val client: AiClient,
    private val author: Author,
    private val works: List<Work>,
    private val books: List<Book>,        // all the author's books
    private val scope: List<Book>,        // the books the reader limited the search to
    private val scopeLabel: String?,      // e.g. "the work Ἰλιάς", null = all works
    private val onLog: (String) -> Unit,
) {
    private val bookById = books.associateBy { it.id }
    private val workById = works.associateBy { it.id }
    private val seen = HashSet<String>()           // "bookId|ref" of every passage shown to the model
    private val log = ArrayList<String>()

    private fun note(s: String) { log.add(s); onLog(s) }

    fun heading(b: Book): String {
        val w = workById[b.workId] ?: return b.label
        return if (w.bookCount > 1 && b.label.isNotEmpty()) "${w.displayTitle} · ${b.label}" else w.displayTitle
    }

    suspend fun ask(question: String): AskAnswer {
        val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", question))
        val sys = system()
        var fin: JSONObject? = null
        for (round in 0 until MAX_ROUNDS) {
            val req = JSONObject()
                .put("max_tokens", 4000)
                .put("system", sys)
                .put("tools", TOOLS)
                .put("messages", msgs)
                .put(
                    "tool_choice",
                    if (round >= MAX_ROUNDS - 2) JSONObject().put("type", "tool").put("name", "answer")
                    else JSONObject().put("type", "auto"),
                )
            val res = client.messages(req)
            val content = res.optJSONArray("content") ?: JSONArray()
            msgs.put(JSONObject().put("role", "assistant").put("content", content))
            val uses = (0 until content.length()).map { content.getJSONObject(it) }.filter { it.optString("type") == "tool_use" }
            fin = uses.firstOrNull { it.optString("name") == "answer" }?.optJSONObject("input")
            if (fin != null) break
            if (uses.isEmpty()) {           // answered in plain text
                val text = (0 until content.length()).map { content.getJSONObject(it) }
                    .filter { it.optString("type") == "text" }.joinToString("\n\n") { it.optString("text") }
                fin = JSONObject().put("text", text)
                break
            }
            val results = JSONArray()
            for (u in uses) {
                val out = withContext(Dispatchers.IO) {
                    try { runTool(u.optString("name"), u.optJSONObject("input") ?: JSONObject()) }
                    catch (e: Exception) { "Tool error: ${e.message}" }
                }
                results.put(JSONObject().put("type", "tool_result").put("tool_use_id", u.optString("id")).put("content", out))
            }
            msgs.put(JSONObject().put("role", "user").put("content", results))
        }
        val f = fin ?: throw AiException("No answer came back.")
        return withContext(Dispatchers.IO) { resolve(question, f) }
    }

    private fun resolve(question: String, f: JSONObject): AskAnswer {
        val out = ArrayList<AskPassage>()
        val missing = ArrayList<String>()
        val arr = f.optJSONArray("passages") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            // Tolerate "b123 45" in ref, with or without book.
            val rawRef = p.optString("ref").trim()
            val m = Regex("^b(\\d+)\\s+(.+)$").find(rawRef)
            val bookKey = p.optString("book").ifEmpty { m?.groupValues?.get(1)?.let { "b$it" } ?: "" }
            val ref = if (m != null && "b" + m.groupValues[1] == bookKey) m.groupValues[2].trim() else rawRef
            val b = bookOf(bookKey)
            val passage = b?.let { library.passagesFrom(it.id, ref, 1).firstOrNull() }
            if (b == null || passage == null) { missing.add("$bookKey $ref".trim()); continue }
            if (out.any { it.bookId == b.id && it.ref == passage.ref }) continue
            out.add(
                AskPassage(
                    bookId = b.id, ref = passage.ref, para = passage.para, heading = heading(b),
                    text = passage.text.replace('\n', ' ').let { if (it.length > 400) it.take(400) + " …" else it },
                    why = p.optString("why"), confirmed = "${b.id}|${passage.ref}" in seen,
                ),
            )
        }
        return AskAnswer(question, f.optString("text").trim(), out, missing, log.toList())
    }

    private fun bookOf(key: String): Book? = key.trim().removePrefix("b").toLongOrNull()?.let { bookById[it] }

    // ---- tools ----

    private suspend fun runTool(name: String, x: JSONObject): String = when (name) {
        "search_text" -> searchText(x)
        "read_passages" -> readPassages(x)
        "list_books" -> listBooks(x)
        else -> "Unknown tool."
    }

    private suspend fun searchText(x: JSONObject): String {
        val raw = x.optString("query")
        val q = GreekFold.Query(raw, x.optBoolean("whole_words"))
        if (!q.isUsable) return "Query too short."
        val wantWorks = x.optJSONArray("works")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).removePrefix("w").toLongOrNull() } }
        val wantBooks = x.optJSONArray("books")?.let { a -> (0 until a.length()).mapNotNull { bookOf(a.optString(it))?.id } }
        val inScope = scope.filter { b ->
            (wantWorks.isNullOrEmpty() || b.workId in wantWorks) && (wantBooks.isNullOrEmpty() || b.id in wantBooks)
        }
        val offset = x.optInt("offset").coerceAtLeast(0)
        val r = Searcher.search(library, inScope, q, maxHits = offset + PAGE)
        val page = r.hits.drop(offset)
        page.forEach { seen.add("${it.bookId}|${it.ref}") }
        note("Searched for «$raw»${if (q.wholeWords) " (whole words)" else ""}: ${r.passageCount} passage${if (r.passageCount == 1) "" else "s"}")
        return buildString {
            append("${r.passageCount} passages match (${r.matchCount} matches)")
            if (r.passageCount > offset + page.size) append("; showing ${offset + 1}-${offset + page.size}, use offset for more")
            append(".\n")
            page.forEach { h -> append("b${h.bookId} ${h.ref}: ${h.snippet}\n") }
        }
    }

    private fun readPassages(x: JSONObject): String {
        val b = bookOf(x.optString("book")) ?: return "Unknown book: ${x.optString("book")}. Use the b-ids from the system prompt or list_books."
        val from = x.optString("from_ref").trim().ifEmpty { null }
        val count = x.optInt("count", 40).coerceIn(1, 150)
        val ps = library.passagesFrom(b.id, from, count)
        if (ps.isEmpty()) return "No passage ${from ?: ""} in b${b.id}."
        val out = StringBuilder()
        var shown = 0
        for (p in ps) {
            val line = "b${b.id} ${p.ref}: ${p.text.replace('\n', ' ')}\n"
            if (out.length + line.length > READ_CHARS && shown > 0) {
                out.append("[stopped at ${READ_CHARS} characters; continue from_ref ${p.ref}]\n")
                break
            }
            out.append(line); shown++
            seen.add("${b.id}|${p.ref}")
        }
        note("Read ${heading(b)} ${ps.first().ref}–${ps[shown - 1].ref}")
        return out.toString()
    }

    private fun listBooks(x: JSONObject): String {
        val w = x.optString("work").removePrefix("w").toLongOrNull()?.let { workById[it] } ?: return "Unknown work."
        val bs = books.filter { it.workId == w.id }
        return "Books of w${w.id} ${w.displayTitle}:\n" + bs.joinToString("\n") { "b${it.id} ${it.label}" + (it.ref?.let { r -> " (ref $r)" } ?: "") }
    }

    private fun system(): String {
        val inScope = scope.map { it.workId }.toSet()
        val listing = works.filter { it.id in inScope }.joinToString("\n") { w ->
            val bs = books.filter { it.workId == w.id }
            val title = listOfNotNull(w.titleGrc, w.titleEng).distinct().joinToString(" / ").ifEmpty { w.urn }
            val head = "w${w.id} $title (citation: ${w.citation})"
            when {
                bs.size == 1 -> "$head: b${bs[0].id}"
                bs.size <= 40 -> "$head: " + bs.joinToString(", ") { "b${it.id}=${it.label}" }
                else -> "$head: ${bs.size} books, b${bs.first().id}=${bs.first().label} … b${bs.last().id}=${bs.last().label} (call list_books)"
            }
        }
        return "You help a reader of a Greek classics reader app answer questions and do flexible searches in the " +
            "works of ${author.nameEng}${author.nameGrc?.let { " ($it)" } ?: ""}, as edited in this app (Perseus and " +
            "First1KGreek). Use the tools to look things up in the app's own text; do not rely on memory for what " +
            "a passage says: read it. Passages are cited by book id and the passage's ref within that book, " +
            "exactly as the tools print them (e.g. b123 45).\n" +
            (scopeLabel?.let { "The reader has limited the search to $it; search_text already applies this.\n" } ?: "") +
            "Works and books:\n$listing\n" +
            "Work efficiently: a few well-chosen searches, then read what you need around the hits. There is no " +
            "lemma data: to find all forms of a word, search its stem(s), or several forms. When done, call the " +
            "answer tool. Write the answer in English, quoting Greek exactly as the tools give it (polytonic). " +
            "Say plainly when the text does not settle something."
    }

    companion object {
        private const val MAX_ROUNDS = 8
        private const val PAGE = 30
        private const val READ_CHARS = 16_000

        private val TOOLS: JSONArray = JSONArray(
            """
            [
              {"name": "search_text",
               "description": "Search the Greek text of this author in the app. Matching ignores accents, breathings, iota subscripts, capitals, final sigma and punctuation. The query is matched as a substring (a stem like αγαπ finds every form) unless whole_words is true; several words match as a phrase. Returns the number of matching passages and up to 30 of them, each as its book id, ref and a snippet around the first match (use offset for more).",
               "input_schema": {"type": "object", "properties": {
                 "query": {"type": "string", "description": "Greek letters"},
                 "whole_words": {"type": "boolean"},
                 "works": {"type": "array", "items": {"type": "string"}, "description": "work ids (w12) to limit the search to, optional"},
                 "books": {"type": "array", "items": {"type": "string"}, "description": "book ids (b123) to limit the search to, optional"},
                 "offset": {"type": "integer"}}, "required": ["query"]}},
              {"name": "read_passages",
               "description": "Read consecutive passages (lines of verse, or sections of prose) of one book in full, from the passage with ref from_ref (or the start of the book). Up to 150 passages or about 16,000 characters per call.",
               "input_schema": {"type": "object", "properties": {
                 "book": {"type": "string", "description": "book id, e.g. b123"},
                 "from_ref": {"type": "string", "description": "the passage ref to start at, as printed by the tools"},
                 "count": {"type": "integer", "description": "how many passages (default 40)"}}, "required": ["book"]}},
              {"name": "list_books",
               "description": "The books of a work, with their ids, when the system prompt does not list them all.",
               "input_schema": {"type": "object", "properties": {"work": {"type": "string", "description": "work id, e.g. w12"}}, "required": ["work"]}},
              {"name": "answer",
               "description": "Give your final answer to the reader. Call this once, at the end.",
               "input_schema": {"type": "object", "properties": {
                 "text": {"type": "string", "description": "The answer, concise. Plain text; paragraphs separated by blank lines; *italic* and **bold** allowed."},
                 "passages": {"type": "array", "description": "The passages that support or make up the answer, most important first (up to 60).",
                   "items": {"type": "object", "properties": {
                     "book": {"type": "string", "description": "book id, e.g. b123"},
                     "ref": {"type": "string", "description": "the passage ref as the tools print it"},
                     "why": {"type": "string", "description": "a few words, optional"}}, "required": ["book", "ref"]}}},
                 "required": ["text"]}}
            ]
            """.trimIndent(),
        )
    }
}
