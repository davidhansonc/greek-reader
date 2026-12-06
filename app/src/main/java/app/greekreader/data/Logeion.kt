package app.greekreader.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** One dictionary's entries for a headword, as Logeion's HTML. */
data class DictEntries(val dict: String, val html: List<String>)

/**
 * Dictionary entries from Logeion (logeion.uchicago.edu, University of Chicago), as in the Greek Bible
 * app's Lexicon: every dictionary it has for a headword (LSJ, Middle Liddell, Abbott-Smith, DGE, Bailly,
 * Pape ...), with no AI involved. Results are kept for the life of the app.
 */
object Logeion {
    private const val API = "https://anastrophe.uchicago.edu/logeion-api/detail?type=normal&w="
    const val SITE = "https://logeion.uchicago.edu/"

    /** Tab order; anything else follows, and the corpus/frequency pseudo-dictionaries come last. */
    private val ORDER = listOf("LSJ", "Middle Liddell", "Abbott-Smith NT", "DGE", "Bailly 2024", "Pape", "Grieks Nederlands")

    private val cache = object : LinkedHashMap<String, List<DictEntries>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<DictEntries>>) = size > 200
    }

    fun cached(word: String): List<DictEntries>? = synchronized(cache) { cache[word] }

    /** Throws IOException when Logeion can't be reached; an empty list when it has no entry. */
    suspend fun entries(word: String): List<DictEntries> {
        cached(word)?.let { return it }
        val out = withContext(Dispatchers.IO) {
            val conn = URL(API + URLEncoder.encode(word, "UTF-8")).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("Accept", "application/json")
                val code = conn.responseCode
                if (code !in 200..299) throw IOException("HTTP $code")
                parse(conn.inputStream.bufferedReader().use { it.readText() })
            } finally {
                conn.disconnect()
            }
        }
        synchronized(cache) { cache[word] = out }
        return out
    }

    private fun parse(body: String): List<DictEntries> {
        val dicos = JSONObject(body).optJSONObject("detail")?.optJSONArray("dicos") ?: return emptyList()
        val out = ArrayList<DictEntries>()
        for (i in 0 until dicos.length()) {
            val d = dicos.optJSONObject(i) ?: continue
            val es = d.optJSONArray("es") ?: continue
            val html = (0 until es.length()).mapNotNull { es.optString(it).takeIf { s -> s.isNotBlank() } }
            if (html.isNotEmpty()) out.add(DictEntries(d.optString("dname").ifEmpty { "?" }, html))
        }
        fun rank(name: String): Int = ORDER.indexOf(name).takeIf { it >= 0 }
            ?: if (name.contains("corpus", ignoreCase = true)) 99 else 50
        return out.sortedBy { rank(it.dict) }
    }
}
