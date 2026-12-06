package android.net

import java.io.File
import java.net.URLDecoder

/** Mac stand-in for Android's Uri: greekreader://cite?... links and file:// paths. */
class Uri private constructor(private val s: String) {
    val scheme: String? get() = s.substringBefore(':', "").ifEmpty { null }
    val host: String?
        get() {
            val rest = s.substringAfter("://", "")
            return rest.takeWhile { it != '/' && it != '?' && it != '#' }.ifEmpty { null }
        }
    val path: String?
        get() {
            val rest = s.substringAfter("://", s.substringAfter(':'))
            val p = rest.dropWhile { it != '/' }.substringBefore('?').substringBefore('#')
            return p.ifEmpty { null }?.let { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }
        }
    val lastPathSegment: String? get() = path?.trimEnd('/')?.substringAfterLast('/')?.ifEmpty { null }

    fun getQueryParameter(key: String): String? {
        val q = s.substringAfter('?', "").substringBefore('#')
        if (q.isEmpty()) return null
        for (pair in q.split('&')) {
            val k = URLDecoder.decode(pair.substringBefore('='), "UTF-8")
            if (k == key) return URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
        }
        return null
    }

    override fun toString() = s
    override fun equals(other: Any?) = other is Uri && other.s == s
    override fun hashCode() = s.hashCode()

    companion object {
        @JvmStatic fun parse(s: String) = Uri(s)

        @JvmStatic fun fromFile(f: File): Uri = Uri(f.absoluteFile.toURI().toString())

        private const val KEEP = "_-!.~'()*"

        /** As Android's Uri.encode: letters, digits and _-!.~'()* kept, everything else %-encoded as UTF-8. */
        @JvmStatic fun encode(s: String?): String? {
            s ?: return null
            val sb = StringBuilder()
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val c = (b.toInt() and 0xff).toChar()
                if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in KEEP) sb.append(c)
                else sb.append('%').append("%02X".format(b.toInt() and 0xff))
            }
            return sb.toString()
        }
    }
}
