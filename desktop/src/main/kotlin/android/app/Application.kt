package android.app

import android.content.Context
import java.io.File

/** Mac stand-in for Android's Application (see Context). */
open class Application(filesDir: File) : Context(filesDir)
