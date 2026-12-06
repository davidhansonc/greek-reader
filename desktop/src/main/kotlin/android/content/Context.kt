package android.content

import android.content.res.AssetManager
import java.io.File

/**
 * Mac stand-in for Android's Context: the app's files folder (~/Library/Application Support/Greek Reader),
 * the bundled assets (resources in the app's jar) and the preferences files.
 */
open class Context(val filesDir: File) {
    val assets = AssetManager()
    private val prefs = HashMap<String, SharedPreferences>()

    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = synchronized(prefs) {
        prefs.getOrPut(name) { SharedPreferences(File(filesDir, "prefs/$name.json")) }
    }

    companion object {
        const val MODE_PRIVATE = 0
    }
}
