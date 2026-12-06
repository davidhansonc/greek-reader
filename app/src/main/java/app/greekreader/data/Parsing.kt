package app.greekreader.data

import java.text.Normalizer

// The Reference panel's parsing and English lookups (greek.db tables from pipeline/build_parses.py and
// pipeline/build_english.py). Shared by the phone and the Mac; the same rules as the Greek Bible app.

/** One analysis of a form: lemma, code (as pipeline/build_parses.py), dialect note, occurrences of the form. */
data class Analysis(val lemma: String, val code: String, val dial: String)

/** A looked-up word: [found] = the form the tables had ([how]: "" exact, "spelling" a variant), its analyses. */
data class WordParse(val word: String, val found: String, val how: String, val hits: List<Analysis>, val n: Int)

/** A form of a lemma, with one of its analyses (a form with several analyses appears once for each). */
data class LemmaForm(val form: String, val code: String, val dial: String, val n: Int)

/** An English lookup result. */
data class EnglishHit(val lemma: String, val gloss: String)

object Parsing {
    private const val APOS = "᾽᾿ʼ’'"

    /** Lookup form, as pipeline/build_parses.py key(): lower case, grave as acute, a second accent dropped. */
    fun refKey(w: String): String {
        var s = Normalizer.normalize(w.trim().lowercase(), Normalizer.Form.NFD)
        s = s.map { if (it in APOS) '’' else it }.joinToString("").replace('̀', '́')
        val acc = s.indices.filter { s[it] == '́' || s[it] == '͂' }
        if (acc.size > 1 && s[acc.last()] == '́') s = s.removeRange(acc.last(), acc.last() + 1)
        s = s.filter { Character.isLetter(it) || Character.getType(it) == Character.NON_SPACING_MARK.toInt() || it == '’' }
        if (s.endsWith("ϲ")) s = s.dropLast(1) + "ς"                     // lunate sigma (First1KGreek)
        s = s.replace('ϲ', 'σ')
        return Normalizer.normalize(s, Normalizer.Form.NFC)
    }

    private fun bare(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }

    /** Other spellings to try: movable ν added or dropped, λημψ/ληψ, ολεθρ/ολοθρ. */
    fun variants(k: String): List<String> {
        val out = mutableListOf<String>()
        if (k.endsWith("ν")) out.add(k.dropLast(1))
        else if (k.isNotEmpty() && bare(k.takeLast(1)) in setOf("ε", "ι")) out.add(k + "ν")
        val pairs = listOf("λήμψ" to "λήψ", "λημψ" to "ληψ", "ολεθρ" to "ολοθρ", "ολέθρ" to "ολόθρ")
        for ((a, b) in pairs) for (x in out.toList() + k) {
            if (a in x) out.add(x.replace(a, b)) else if (b in x) out.add(x.replace(b, a))
        }
        return out.distinct()
    }

    fun isGreek(s: String) = s.any { it in 'Ͱ'..'Ͽ' || it in 'ἀ'..'῿' }
    fun isEnglish(s: String) = !isGreek(s) && s.any { it in 'a'..'z' || it in 'A'..'Z' }

    /** The Greek words of a text (at most 8). */
    fun greekWords(text: String): List<String> =
        Regex("[\\p{L}\\p{M}$APOS]+").findAll(text).map { it.value }.filter { isGreek(it) }.take(8).toList()

    /** English stemmer, as pipeline/build_english.py stem(): love, loves, loved, loving -> lov. */
    fun engStem(word: String): String {
        var w = word.lowercase()
        if (w.length > 4 && w.endsWith("ies")) w = w.dropLast(3) + "y"
        else if (w.length > 3 && (w.endsWith("sses") || w.endsWith("xes") || w.endsWith("ches") || w.endsWith("shes"))) w = w.dropLast(2)
        else if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us") && !w.endsWith("is")) w = w.dropLast(1)
        var cut = false
        if (w.length > 5 && w.endsWith("ing")) { w = w.dropLast(3); cut = true }
        else if (w.length > 4 && w.endsWith("ed")) { w = w.dropLast(2); cut = true }
        if (cut && w.length > 3 && w.last() == w[w.length - 2] && w.last() !in "lsz") w = w.dropLast(1)
        if (w.length > 3 && w.endsWith("e")) w = w.dropLast(1)
        return w
    }

    val ENG_STOP = ("a an the to of in on at by for from with as or and be is are was were been being it its this that these " +
        "those one ones some any what which who whom whose not no nor so than then there here into upon out up off over under " +
        "about also very much more most such do does did done make made have has had get got thing things person persons").split(" ").toSet()

    // ---- codes -> English ----
    private val POS = mapOf("N" to "noun", "V" to "verb", "A" to "adjective", "RA" to "article", "RP" to "personal pronoun",
        "RD" to "demonstrative pronoun", "RI" to "interrogative/indefinite pronoun", "RR" to "relative pronoun",
        "RX" to "indefinite relative pronoun", "C" to "conjunction", "P" to "preposition", "D" to "adverb", "X" to "particle",
        "I" to "interjection", "M" to "numeral")
    val TENSE = mapOf('P' to "present", 'I' to "imperfect", 'F' to "future", 'A' to "aorist", 'X' to "perfect", 'Y' to "pluperfect", 'Z' to "future perfect")
    val VOICE = mapOf('A' to "active", 'M' to "middle", 'P' to "passive", 'E' to "middle/passive")
    val MOOD = mapOf('I' to "indicative", 'S' to "subjunctive", 'O' to "optative", 'D' to "imperative", 'N' to "infinitive", 'P' to "participle")
    val CASE = mapOf('N' to "nom.", 'G' to "gen.", 'D' to "dat.", 'A' to "acc.", 'V' to "voc.")
    val NUM = mapOf('S' to "sg.", 'P' to "pl.", 'D' to "dual")
    val NUMW = mapOf('S' to "singular", 'P' to "plural", 'D' to "dual")
    val GEN = mapOf('M' to "masc.", 'F' to "fem.", 'N' to "neut.")
    val GENW = mapOf('M' to "masculine", 'F' to "feminine", 'N' to "neuter")
    val DEG = mapOf('C' to "comparative", 'S' to "superlative")
    val PER = mapOf('1' to "1st", '2' to "2nd", '3' to "3rd")

    fun posName(pos: String) = pos.split("+").joinToString(" + ") { POS[it] ?: it } + if ('+' in pos) " (crasis)" else ""

    /** "V-3AAI-S--" -> "aorist active indicative 3rd sg." */
    fun describe(code: String): String {
        val i = code.indexOf('-')
        if (i < 0 || code.length < i + 9) return code
        val pos = code.substring(0, i)
        val p = code.substring(i + 1)
        val o = mutableListOf<String>()
        if (pos == "V") {
            TENSE[p[1]]?.let(o::add); VOICE[p[2]]?.let(o::add)
            MOOD[p[3]]?.let(o::add) ?: o.add(0, "verb")
            PER[p[0]]?.let(o::add)
        } else o.add(posName(pos))
        CASE[p[4]]?.let(o::add); NUM[p[5]]?.let(o::add); GEN[p[6]]?.let(o::add); DEG[p[7]]?.let(o::add)
        return o.joinToString(" ")
    }

    // ---- every form of a lemma as paradigm tables ----
    /** A table: column heads, rows of (row head, cells), each cell its forms most frequent first. */
    data class Table(val cols: List<String>, val rows: List<Pair<String, List<List<String>>>>)
    data class Section(val title: String, val tables: List<Table> = emptyList(), val list: List<String>? = null)

    private const val T_ORD = "PIFAXYZ"
    private const val V_ORD = "AMEP"
    private const val M_ORD = "ISODNP"
    private val CASES = "NGDAV".toList()
    private val NUMS = "SDP".toList()
    private val GENS = "MFN".toList()

    private fun forms(xs: List<LemmaForm>) = xs.sortedByDescending { it.n }.map { it.form }.distinct()

    private fun <R, C> table(rows: List<R>, cols: List<C>, rowName: (R) -> String, colName: (C) -> String,
                             get: (R, C) -> List<LemmaForm>): Table? {
        val cells = rows.associateWith { r -> cols.associateWith { c -> forms(get(r, c)) } }
        val usedC = cols.filter { c -> rows.any { r -> cells[r]!![c]!!.isNotEmpty() } }
        val usedR = rows.filter { r -> usedC.any { c -> cells[r]!![c]!!.isNotEmpty() } }
        if (usedR.isEmpty()) return null
        return Table(usedC.map(colName), usedR.map { r -> rowName(r) to usedC.map { c -> cells[r]!![c]!! } })
    }

    /**
     * A form left out of the paradigm tables (it still parses when looked up): elided (ἄνδρ’), with aphaeresis
     * (’νήρ), or crasis (τἀνδρός, κἀνδρός: a breathing inside the word after a consonant; ὡνήρ: rough where the
     * headword is smooth).
     */
    fun offParadigm(form: String, lemma: String?): Boolean {
        if (form.startsWith('’') || form.endsWith('’')) return true
        val d = Normalizer.normalize(form, Normalizer.Form.NFD)
        var letter = -1
        var firstConsonant = false
        for (c in d) {
            if (Character.isLetter(c)) {
                letter++
                if (letter == 0) firstConsonant = bare(c.toString()).lowercase() !in setOf("α", "ε", "η", "ι", "ο", "υ", "ω", "ρ")
            } else if ((c == '\u0313' || c == '\u0314') && letter > 0 && firstConsonant) return true
        }
        if (lemma != null) {
            val rough = { s: String -> Normalizer.normalize(s, Normalizer.Form.NFD).take(3).contains('\u0314') }
            val smooth = { s: String -> Normalizer.normalize(s, Normalizer.Form.NFD).take(3).contains('\u0313') }
            if (rough(form) && smooth(lemma)) return true
        }
        return false
    }

    /** Paradigm of a lemma from its forms in the library (crasis and elided forms left out). */
    fun paradigm(all0: List<LemmaForm>, lemma: String? = null): List<Section> {
        val all = all0.filterNot { offParadigm(it.form, lemma) }
        fun pos(x: LemmaForm) = x.code.substringBefore('-')
        fun p(x: LemmaForm) = x.code.substringAfter('-').padEnd(8, '-')
        val out = mutableListOf<Section>()
        val verbs = all.filter { pos(it) == "V" }
        val noms = all.filter { pos(it) != "V" && p(it)[4] != '-' }
        val rest = all.filter { pos(it) != "V" && p(it)[4] == '-' }
        if (verbs.isNotEmpty()) {
            val keys = verbs.map { p(it).substring(1, 4) }.distinct().sortedWith(
                compareBy({ T_ORD.indexOf(it[0]).let { i -> if (i < 0) 99 else i } },
                    { V_ORD.indexOf(it[1]).let { i -> if (i < 0) 99 else i } },
                    { M_ORD.indexOf(it[2]).let { i -> if (i < 0) 99 else i } }))
            for (k in keys) {
                val these = verbs.filter { p(it).substring(1, 4) == k }
                val title = listOfNotNull(TENSE[k[0]], VOICE[k[1]], MOOD[k[2]]).joinToString(" ")
                when (k[2]) {
                    'N' -> out.add(Section(title, list = forms(these)))
                    'P' -> {
                        val ts = NUMS.mapNotNull { nu ->
                            table(CASES, GENS, { CASE[it]!! }, { g -> GENW[g]!! + if (nu == 'S') "" else " " + NUM[nu] }) { c, g ->
                                these.filter { p(it)[4] == c && p(it)[5] == nu && p(it)[6] == g }
                            }
                        }
                        if (ts.isNotEmpty()) out.add(Section(title, ts))
                    }
                    else -> table("123".toList(), NUMS, { PER[it]!! }, { NUMW[it]!! }) { pe, nu ->
                        these.filter { p(it)[0] == pe && p(it)[5] == nu }
                    }?.let { out.add(Section(title, listOf(it))) }
                }
            }
        }
        if (noms.isNotEmpty()) {
            val groups = noms.map { pos(it) to p(it)[7] }.distinct()
            for ((ps, dg) in groups) {
                val these = noms.filter { pos(it) == ps && p(it)[7] == dg }
                val gens = GENS.filter { g -> these.any { p(it)[6] == g } }
                val title = posName(ps) + (DEG[dg]?.let { " ($it)" } ?: "") + if (gens.size == 1) " · " + GENW[gens[0]] else ""
                val ts = if (gens.size > 1) NUMS.mapNotNull { nu ->
                    table(CASES, gens, { CASE[it]!! }, { g -> GENW[g]!! + if (nu == 'S') "" else " " + NUM[nu] }) { c, g ->
                        these.filter { p(it)[4] == c && p(it)[5] == nu && p(it)[6] == g }
                    }
                } else listOfNotNull(table(CASES, NUMS, { CASE[it]!! }, { NUMW[it]!! }) { c, nu ->
                    these.filter { p(it)[4] == c && p(it)[5] == nu }
                })
                if (ts.isNotEmpty()) out.add(Section(title, ts))
            }
        }
        rest.map { pos(it) }.distinct().forEach { ps ->
            out.add(Section(posName(ps), list = forms(rest.filter { pos(it) == ps })))
        }
        return out
    }
}
