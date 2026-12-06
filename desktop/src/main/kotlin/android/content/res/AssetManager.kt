package android.content.res

import java.io.FileNotFoundException
import java.io.InputStream

/** Mac stand-in: app/src/main/assets files packed into the app (desktop/build.gradle.kts picks which). */
class AssetManager {
    fun open(name: String): InputStream =
        AssetManager::class.java.classLoader.getResourceAsStream(name) ?: throw FileNotFoundException(name)
}
