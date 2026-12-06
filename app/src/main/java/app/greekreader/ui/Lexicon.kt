package app.greekreader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import app.greekreader.data.DictEntries
import app.greekreader.data.Library
import app.greekreader.data.Logeion
import app.greekreader.data.Parsing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer

// The Lexicon's lookups, shared by the phone's bottom sheet (LexiconSheet.kt) and the Mac's side panel
// (desktop/src/main/kotlin/app/greekreader/ui/LexiconSheet.kt).

/**
 * What the Lexicon sheet shows: the selected text, the headwords found in it, the one open,
 * the dictionary tab and the scroll position. Saved with the reader screen, so coming back from
 * a passage cited in an entry shows the entry again, as in the Greek Bible app.
 */
data class LexState(
    val selection: String,
    val heads: List<String>? = null,     // null until the selection's lemmas are looked up
    val word: String? = null,
    val dict: String? = null,
    val y: Int = 0,
) {
    companion object {
        private const val SEP = "\u0001"
        val Saver: Saver<LexState?, String> = Saver(
            save = { s ->
                s?.let {
                    listOf(it.selection, it.heads?.joinToString("\u0002") ?: "\u0003", it.word.orEmpty(),
                        it.dict.orEmpty(), it.y.toString()).joinToString(SEP)
                } ?: ""
            },
            restore = { v ->
                v.split(SEP).takeIf { it.size == 5 }?.let { p ->
                    LexState(
                        selection = p[0],
                        heads = if (p[1] == "\u0003") null else p[1].split("\u0002").filter { it.isNotEmpty() },
                        word = p[2].ifEmpty { null },
                        dict = p[3].ifEmpty { null },
                        y = p[4].toIntOrNull() ?: 0,
                    )
                }
            },
        )
    }
}

sealed interface Lookup {
    data object Busy : Lookup
    data class Found(val word: String, val dicts: List<DictEntries>) : Lookup
    data class NotFound(val word: String) : Lookup
    data class Failed(val message: String) : Lookup
}

/** Dictionaries whose classical citations (Pl. Lg. 880e) can be linked to the library. */
val CLASSICAL = setOf("LSJ", "Middle Liddell")

/** The headwords of [state]'s selection (stored back through [onChange]) and the open headword's entries. */
class LexLookup(val lookup: Lookup, val retry: () -> Unit)

@Composable
fun rememberLexLookup(state: LexState, library: Library, onChange: (LexState) -> Unit): LexLookup {
    var lookup by remember(state.selection) { mutableStateOf<Lookup>(Lookup.Busy) }
    var attempt by remember { mutableIntStateOf(0) }

    // 1. The headwords of the selected words.
    LaunchedEffect(state.selection) {
        if (state.heads != null) return@LaunchedEffect
        val heads = if (Parsing.isEnglish(state.selection)) emptyList()     // English: the panel lists Greek words instead
            else withContext(Dispatchers.IO) { headwords(library, state.selection) }
        onChange(state.copy(heads = heads, word = heads.firstOrNull()))
    }

    // 2. The open headword's entries.
    val word = state.word
    LaunchedEffect(word, attempt) {
        if (word == null) {
            if (state.heads?.isEmpty() == true) lookup = Lookup.NotFound("")
            return@LaunchedEffect
        }
        lookup = Lookup.Busy
        lookup = try {
            var found: Lookup = Lookup.NotFound(word)
            for (w in spellings(word, state.selection, first = word == state.heads?.firstOrNull())) {
                val ds = Logeion.entries(w)
                if (ds.isNotEmpty()) { found = Lookup.Found(w, ds); break }
            }
            found
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Lookup.Failed("Could not reach Logeion (${e.message ?: e.javaClass.simpleName}). Check your connection.")
        }
    }

    return LexLookup(lookup) { attempt++ }
}

/** The Greek words of a text: runs of letters and combining marks with a Greek letter in them. */
private fun greekWords(text: String): Sequence<String> =
    Regex("[\\p{L}\\p{M}]+").findAll(text).map { it.value }
        .filter { w -> w.any { it in '\u0370'..'\u03FF' || it in '\u1F00'..'\u1FFF' } }

/** Distinct headwords for the Greek words of a selection (at most 8 words), most likely first. */
private fun headwords(library: Library, selection: String): List<String> {
    val words = greekWords(selection).take(8).toList()
    val out = LinkedHashSet<String>()
    for (w in words) {
        val parsed = library.parse(w).hits.map { it.lemma }.distinct()
        val ls = (parsed + library.lemmas(w)).distinct()       // the parsing's lemmas first (pipeline/build_parses.py)
        if (ls.isEmpty()) { out.add(Normalizer.normalize(w, Normalizer.Form.NFC)); continue }
        // A headword spelled exactly as the selected word (accents and all) goes first: θεὰ -> θεά, not τίθημι.
        val exact = accentKey(w)
        out.addAll(ls.sortedBy { if (accentKey(it) == exact) 0 else 1 })
    }
    return out.toList()
}

/** Lowercase, NFC, grave accent as acute, final sigma as σ: for comparing a form with a headword. */
private fun accentKey(s: String): String =
    Normalizer.normalize(
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace('̀', '́'),
        Normalizer.Form.NFC,
    ).replace('ς', 'σ')

/**
 * Spellings to try in Logeion for a headword: as given, then capitalized (the lemma lists are
 * lowercase, Logeion's proper names are not: ἀχιλλεύς -> Ἀχιλλεύς), and for the first headword
 * the first selected word itself, as in the Greek Bible app.
 */
private fun spellings(word: String, selection: String, first: Boolean): List<String> {
    val out = LinkedHashSet<String>()
    out.add(word)
    val nfd = Normalizer.normalize(word, Normalizer.Form.NFD)
    if (nfd.isNotEmpty() && nfd[0].isLowerCase()) {
        out.add(Normalizer.normalize(nfd[0].uppercaseChar() + nfd.substring(1), Normalizer.Form.NFC))
    }
    if (first) {
        greekWords(selection).firstOrNull()?.let {
            out.add(Normalizer.normalize(it, Normalizer.Form.NFC))
        }
    }
    return out.toList()
}
