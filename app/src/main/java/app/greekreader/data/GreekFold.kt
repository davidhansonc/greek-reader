package app.greekreader.data

import java.text.Normalizer

/**
 * Text folding for search, as in the Greek Bible app: accents, breathings, iota subscripts,
 * capitals, final/lunate sigma and punctuation are ignored, so ἀγάπῃ = αγαπη = ΑΓΑΠῌ.
 *
 * A folded string is " word word word ": letters and digits lowercased without marks,
 * every run of anything else (spaces, punctuation, elision marks) one space, with a space
 * at each end. A query folded the same way matches as a substring (a stem like "αγαπ" finds
 * every form); " αγαπη " (with its spaces) matches whole words only; several words match as
 * a phrase, across punctuation.
 */
object GreekFold {

    private const val DROP = '\u0000'     // combining marks: removed
    private const val SEP = ' '           // not a letter or digit: a word break

    // Folded form of every char below LIMIT (Latin, Greek, Greek Extended, punctuation).
    private const val LIMIT = 0x2100
    private val table: CharArray by lazy { CharArray(LIMIT) { foldSlow(it.toChar()) } }

    private fun foldSlow(c: Char): Char {
        val t = Character.getType(c)
        if (t == Character.NON_SPACING_MARK.toInt() || t == Character.ENCLOSING_MARK.toInt() ||
            t == Character.COMBINING_SPACING_MARK.toInt()
        ) return DROP
        if (c == '­' || c == '​' || c == '‌' || c == '‍') return DROP  // soft hyphen, zero-widths
        val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
            .firstOrNull { Character.getType(it) != Character.NON_SPACING_MARK.toInt() } ?: return DROP
        if (!Character.isLetterOrDigit(base)) return SEP
        val low = base.lowercaseChar()
        return when (low) {
            'ς', 'ϲ' -> 'σ'
            'ϐ' -> 'β'
            'ϑ' -> 'θ'
            'ϕ' -> 'φ'
            'ϖ' -> 'π'
            'ϰ' -> 'κ'
            'ϱ' -> 'ρ'
            else -> low
        }
    }

    private fun fold(c: Char): Char =
        if (c.code < LIMIT) table[c.code]
        else if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) DROP
        else if (Character.isLetterOrDigit(c)) c.lowercaseChar()
        else if (Character.isSurrogate(c)) c      // keep astral letters as they are
        else SEP

    /** The folded text (see the class comment). */
    fun fold(s: CharSequence): String {
        val out = StringBuilder(s.length + 2).append(' ')
        for (i in s.indices) {
            val f = fold(s[i])
            when {
                f == DROP -> {}
                f == SEP -> if (out[out.length - 1] != ' ') out.append(' ')
                else -> out.append(f)
            }
        }
        if (out[out.length - 1] != ' ') out.append(' ')
        return out.toString()
    }

    /** The folded text plus, for each of its chars, the index of the char in [s] it came from. */
    class Mapped(val text: String, val pos: IntArray)

    fun mapped(s: CharSequence): Mapped {
        val out = StringBuilder(s.length + 2).append(' ')
        val pos = IntArray(s.length + 2)
        var n = 1
        for (i in s.indices) {
            val f = fold(s[i])
            when {
                f == DROP -> {}
                f == SEP -> if (out[out.length - 1] != ' ') { out.append(' '); pos[n++] = i }
                else -> { out.append(f); pos[n++] = i }
            }
        }
        if (out[out.length - 1] != ' ') { out.append(' '); pos[n++] = s.length }
        return Mapped(out.toString(), pos.copyOf(n))
    }

    /**
     * A search query, folded. [needle] is what to look for in folded text:
     * the trimmed words, or with [wholeWords] the words with a space on each side.
     */
    class Query(raw: String, val wholeWords: Boolean) {
        val folded: String = fold(raw)
        val words: String = folded.trim()
        val needle: String = if (wholeWords) folded else words
        val isUsable: Boolean get() = words.length >= 2

        fun matches(foldedText: String): Boolean = foldedText.contains(needle)

        /** Match ranges [start, endExclusive) in the folded text. */
        fun findIn(foldedText: String): List<IntRange> {
            val out = ArrayList<IntRange>()
            var i = foldedText.indexOf(needle)
            while (i >= 0) {
                val a = if (wholeWords) i + 1 else i
                out.add(a until a + words.length)
                i = foldedText.indexOf(needle, i + needle.length.coerceAtLeast(1) - (if (wholeWords) 1 else 0))
            }
            return out
        }

        /** Match ranges in the original text [s]: what to highlight. */
        fun rangesIn(s: String): List<IntRange> {
            if (!isUsable) return emptyList()
            val m = mapped(s)
            var last = 0
            return findIn(m.text).mapNotNull { r ->
                val a = m.pos[r.first]
                var b = m.pos[r.last] + 1
                // Take the marks that follow the last letter along with it (accents, breathings).
                while (b < s.length && fold(s[b]) == DROP) b++
                if (a < last) null else (a until b).also { last = b }
            }
        }
    }
}
