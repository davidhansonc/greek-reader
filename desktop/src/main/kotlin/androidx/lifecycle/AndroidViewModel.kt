package androidx.lifecycle

import android.app.Application

/** Mac stand-in for AndroidViewModel: a ViewModel that holds the Application (see android/app). */
open class AndroidViewModel(private val app: Application) : ViewModel() {
    @Suppress("UNCHECKED_CAST")
    fun <T : Application> getApplication(): T = app as T
}
