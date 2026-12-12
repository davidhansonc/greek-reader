package app.greekreader.ui

import java.net.URLEncoder

/**
 * Links into the Ancient Maps app (github.com/davidhansonc/ancient-maps), which takes
 * ancientmaps://open?w=tlg0099.tlg001&r=17.3 (the places cited in a passage; a book or a longer passage
 * shows all the places cited in it) and ancientmaps://open?q=Ἔφεσος (a place by its Greek, Latin or English name).
 */
object AncientMaps {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** The map's work id from a library URN: urn:cts:greekLit:tlg0099.tlg001.perseus-grc2 -> tlg0099.tlg001. */
    fun workId(urn: String): String = urn.substringAfterLast(':').split('.').take(2).joinToString(".")

    /** The places cited in a passage ([citation] as the app writes it: book ref, then passage ref). */
    fun passage(urn: String, citation: String): String =
        "ancientmaps://open?w=${enc(workId(urn))}" + (if (citation.isNotEmpty()) "&r=${enc(citation)}" else "")

    /** A place by name (one match opens it; several are listed). */
    fun place(name: String): String = "ancientmaps://open?q=${enc(name.trim())}"
}
