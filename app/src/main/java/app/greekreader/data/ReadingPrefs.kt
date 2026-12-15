package app.greekreader.data

import android.content.Context

/** Reading position, last book read, and display settings. Keyed by URN/refs, never row ids. */
class ReadingPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE)

    var fontSize: Float
        get() = prefs.getFloat("font_size", 20f)
        set(v) = prefs.edit().putFloat("font_size", v.coerceIn(12f, 40f)).apply()

    var installedVersion: Long
        get() = prefs.getLong("installed_version", 0L)
        set(v) = prefs.edit().putLong("installed_version", v).apply()

    /** The library build english.db came from (0 = not installed): a library update brings the English along. */
    var englishVersion: Long
        get() = prefs.getLong("english_version", 0L)
        set(v) = prefs.edit().putLong("english_version", v).apply()

    /** Whether the reader's English panel was open, so it opens again in the next book. */
    var englishOpen: Boolean
        get() = prefs.getString("english_open", null) == "1"
        set(v) = prefs.edit().putString("english_open", if (v) "1" else "0").apply()

    /** The translation last picked for a work (its translator line), when it has more than one. */
    fun englishChoice(workUrn: String): String? = prefs.getString("eng|$workUrn", null)
    fun setEnglishChoice(workUrn: String, translator: String) {
        prefs.edit().putString("eng|$workUrn", translator).apply()
    }

    /** The Lexicon's dictionary tab last picked ("LSJ", "Middle Liddell" ...). */
    var lexDict: String?
        get() = prefs.getString("lex_dict", null)
        set(v) = prefs.edit().putString("lex_dict", v).apply()

    /** The Reference panel's height on the phone, as a share of the screen (dragged by its handle). */
    var lexHeight: Float
        get() = prefs.getString("lex_height", null)?.toFloatOrNull() ?: 0.6f
        set(v) = prefs.edit().putString("lex_height", v.toString()).apply()

    data class Position(val ref: String, val para: Int)
    data class LastRead(val workUrn: String, val bookRef: String?, val label: String)

    fun savePosition(workUrn: String, bookRef: String?, ref: String, para: Int) {
        prefs.edit().putString(posKey(workUrn, bookRef), "$para|$ref").apply()
    }

    fun position(workUrn: String, bookRef: String?): Position? {
        val v = prefs.getString(posKey(workUrn, bookRef), null) ?: return null
        val para = v.substringBefore('|').toIntOrNull() ?: return null
        return Position(v.substringAfter('|'), para)
    }

    fun saveLastRead(workUrn: String, bookRef: String?, label: String) {
        prefs.edit()
            .putString("last_work", workUrn)
            .putString("last_book", bookRef ?: "")
            .putString("last_label", label)
            .apply()
    }

    fun lastRead(): LastRead? {
        val urn = prefs.getString("last_work", null) ?: return null
        val ref = prefs.getString("last_book", "")?.takeIf { it.isNotEmpty() }
        return LastRead(urn, ref, prefs.getString("last_label", "") ?: "")
    }

    private fun posKey(workUrn: String, bookRef: String?) = "pos|$workUrn|${bookRef ?: ""}"
}
