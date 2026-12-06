package android.content

import org.json.JSONObject
import java.io.File

/** Mac stand-in for Android's SharedPreferences: one small JSON file per name, rewritten on every change. */
class SharedPreferences internal constructor(private val file: File) {
    private val data: JSONObject = try {
        if (file.exists()) JSONObject(file.readText()) else JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    fun getString(key: String, def: String?): String? = synchronized(data) { if (data.has(key)) data.optString(key) else def }
    fun getFloat(key: String, def: Float): Float = synchronized(data) { if (data.has(key)) data.optDouble(key, def.toDouble()).toFloat() else def }
    fun getLong(key: String, def: Long): Long = synchronized(data) { if (data.has(key)) data.optLong(key, def) else def }
    fun getInt(key: String, def: Int): Int = synchronized(data) { if (data.has(key)) data.optInt(key, def) else def }
    fun getBoolean(key: String, def: Boolean): Boolean = synchronized(data) { if (data.has(key)) data.optBoolean(key, def) else def }
    fun contains(key: String): Boolean = synchronized(data) { data.has(key) }

    fun edit() = Editor()

    inner class Editor {
        private val puts = LinkedHashMap<String, Any?>()
        fun putString(key: String, v: String?) = apply { puts[key] = v }
        fun putFloat(key: String, v: Float) = apply { puts[key] = v.toDouble() }
        fun putLong(key: String, v: Long) = apply { puts[key] = v }
        fun putInt(key: String, v: Int) = apply { puts[key] = v }
        fun putBoolean(key: String, v: Boolean) = apply { puts[key] = v }
        fun remove(key: String) = apply { puts[key] = null }
        fun commit(): Boolean {
            apply()
            return true
        }
        fun apply() {
            val text = synchronized(data) {
                for ((k, v) in puts) if (v == null) data.remove(k) else data.put(k, v)
                data.toString(1)
            }
            synchronized(file) {
                try {
                    file.parentFile?.mkdirs()
                    val tmp = File(file.path + ".tmp")
                    tmp.writeText(text)
                    if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
                } catch (e: Exception) {
                }
            }
        }
    }
}
