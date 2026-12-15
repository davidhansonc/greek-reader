package app.greekreader

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.greekreader.data.AiSettings
import app.greekreader.data.BookmarkStore
import app.greekreader.data.CorrectionStore
import app.greekreader.data.KeysBackup
import app.greekreader.data.Library
import app.greekreader.data.LibraryInstaller
import app.greekreader.data.LibraryManifest
import app.greekreader.data.ReadingPrefs
import app.greekreader.data.Translations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface LibraryState {
    data object Loading : LibraryState
    /** No database yet: the setup screen offers the download. */
    data class Missing(val manifest: LibraryManifest?, val error: String?) : LibraryState
    data class Ready(val library: Library, val generation: Int) : LibraryState
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val manifest: LibraryManifest) : UpdateState
    data class AppTooOld(val manifest: LibraryManifest) : UpdateState
    data class Downloading(val progress: Float) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** The optional English translations (english.db): Settings downloads or removes them. */
sealed interface EnglishState {
    /** Installed ([LibraryViewModel.translations] is open) or not: nothing going on. */
    data object Idle : EnglishState
    data object Checking : EnglishState
    /** [library] = the Greek library is being updated first, so the English matches it. */
    data class Downloading(val progress: Float, val library: Boolean = false) : EnglishState
    data class Failed(val message: String) : EnglishState
}

/** Owns the open Library and the install/update flow; survives rotation. */
class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    val installer = LibraryInstaller(app)
    private val englishInstaller = LibraryInstaller(app, Translations.DB_NAME)
    val prefs = ReadingPrefs(app)
    val ai = AiSettings(app)
    val keysBackup = KeysBackup(app, ai)
    val bookmarks = BookmarkStore(app, ai)
    val corrections = CorrectionStore(app)

    var state: LibraryState by mutableStateOf(LibraryState.Loading)
        private set
    var update: UpdateState by mutableStateOf(UpdateState.Idle)
        private set

    /** english.db, open while installed; null if it isn't (the reader then shows no English button). */
    var translations: Translations? by mutableStateOf(null)
        private set
    var english: EnglishState by mutableStateOf(EnglishState.Idle)
        private set
    /** Bytes of english.db as installed, for Settings. */
    val englishSize: Long get() = englishInstaller.dbFile.length()

    /** A passage another app asked for (greekreader://cite?w=...&r=...), opened by AppNav once the library is ready. */
    data class Cite(val work: String, val ref: String)
    var pendingCite: Cite? by mutableStateOf(null)

    fun openLink(uri: android.net.Uri?) {
        if (uri == null || uri.scheme != "greekreader" || uri.host != "cite") return
        val w = uri.getQueryParameter("w")?.takeIf { Regex("""tlg\d{4}\.tlg\d{3}""").matches(it) } ?: return
        pendingCite = Cite(w, uri.getQueryParameter("r").orEmpty())
    }

    private var generation = 0
    private var job: Job? = null

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        try {
            installer.cleanUp()
            englishInstaller.cleanUp()
            if (!installer.isInstalled() && installer.hasBundledDb()) installer.installBundled()
            if (installer.isInstalled()) {
                openLibrary()
                openTranslations()
            } else {
                state = LibraryState.Missing(null, null)
                checkForUpdate()
            }
        } catch (e: Exception) {
            state = LibraryState.Missing(null, e.message ?: e.toString())
        }
    }

    private suspend fun openLibrary() {
        val lib = withContext(Dispatchers.IO) { Library.open(installer.dbFile) }
        state = LibraryState.Ready(lib, ++generation)
    }

    private suspend fun openTranslations() {
        translations = if (englishInstaller.isInstalled()) {
            runCatching { withContext(Dispatchers.IO) { Translations.open(englishInstaller.dbFile) } }.getOrNull()
        } else null
    }

    fun checkForUpdate() {
        val url = BuildConfig.LIBRARY_MANIFEST_URL
        if (url.isBlank() || "YOUR_GITHUB_USER" in url) {
            update = UpdateState.Failed("No download address is set (libraryManifestUrl in gradle.properties).")
            return
        }
        if (job?.isActive == true) return
        update = UpdateState.Checking
        job = viewModelScope.launch {
            update = try {
                val m = installer.fetchManifest(url)
                when {
                    m.schemaVersion > BuildConfig.SUPPORTED_SCHEMA -> UpdateState.AppTooOld(m)
                    installer.isInstalled() && m.version <= prefs.installedVersion &&
                        (translations == null || m.english == null || m.version <= prefs.englishVersion) -> UpdateState.UpToDate
                    else -> UpdateState.Available(m)
                }
            } catch (e: Exception) {
                UpdateState.Failed(e.message ?: e.toString())
            }
        }
    }

    /** Download the library, and the English with it when it's installed (it's anchored to the library's refs). */
    fun download(manifest: LibraryManifest) {
        if (job?.isActive == true) return
        update = UpdateState.Downloading(0f)
        job = viewModelScope.launch {
            val greek = !installer.isInstalled() || manifest.version > prefs.installedVersion
            if (greek && !installGreek(manifest)) return@launch
            val e = manifest.english
            if (translations != null && e != null && manifest.version > prefs.englishVersion) {
                update = UpdateState.Downloading(1f)
                if (!installEnglish(e)) {
                    update = UpdateState.Failed("The library was updated, but not the English: " +
                        ((english as? EnglishState.Failed)?.message ?: "try again in Settings."))
                    return@launch
                }
            }
            update = UpdateState.UpToDate
        }
    }

    /** Settings' Download: the English translations, updating the library first if a newer one is out. */
    fun downloadEnglish() {
        if (job?.isActive == true) return
        english = EnglishState.Checking
        job = viewModelScope.launch {
            val m = try {
                installer.fetchManifest(BuildConfig.LIBRARY_MANIFEST_URL)
            } catch (e: CancellationException) {
                english = EnglishState.Idle
                throw e
            } catch (e: Exception) {
                english = EnglishState.Failed(e.message ?: e.toString())
                return@launch
            }
            val e = m.english
            if (e == null) {
                english = EnglishState.Failed("The English translations aren't published yet. Try again later.")
                return@launch
            }
            if (m.schemaVersion > BuildConfig.SUPPORTED_SCHEMA) {
                english = EnglishState.Failed("They need a newer library, which needs a newer version of the app.")
                return@launch
            }
            if (installer.isInstalled() && m.version > prefs.installedVersion) {
                english = EnglishState.Downloading(0f, library = true)
                update = UpdateState.Downloading(0f)
                val ok = installGreek(m) { p -> english = EnglishState.Downloading(p, library = true) }
                if (!ok) {
                    english = EnglishState.Failed((update as? UpdateState.Failed)?.message ?: "The library update failed.")
                    return@launch
                }
                update = UpdateState.UpToDate
            }
            installEnglish(e)
        }
    }

    /** Settings' Remove: delete english.db. */
    fun removeEnglish() {
        if (job?.isActive == true) return
        translations?.close()
        translations = null
        englishInstaller.remove()
        prefs.englishVersion = 0L
        english = EnglishState.Idle
    }

    /** Download greek.db and swap it in. False (and [update] = Failed or Idle) if it didn't happen. */
    private suspend fun installGreek(manifest: LibraryManifest, onProgress: (Float) -> Unit = {}): Boolean {
        try {
            installer.download(manifest) { p ->
                // Called from IO thread; Compose snapshot state is thread-safe to write.
                update = UpdateState.Downloading(p)
                onProgress(p)
            }
            // Past this point the swap must finish even if the user cancels.
            withContext(NonCancellable) {
                (state as? LibraryState.Ready)?.library?.close()
                state = LibraryState.Loading
                withContext(Dispatchers.IO) { installer.commit() }
                prefs.installedVersion = manifest.version
                openLibrary()
            }
            return true
        } catch (e: CancellationException) {
            installer.cleanUp()
            update = UpdateState.Idle
            english = EnglishState.Idle
            throw e
        } catch (e: Exception) {
            installer.cleanUp()
            update = UpdateState.Failed(e.message ?: e.toString())
            if (state is LibraryState.Loading || state is LibraryState.Missing) {
                if (installer.isInstalled()) openLibrary()
                else state = LibraryState.Missing(manifest, null)
            }
            return false
        }
    }

    /** Download english.db and swap it in. False (and [english] = Failed) if it didn't happen. */
    private suspend fun installEnglish(manifest: LibraryManifest): Boolean {
        english = EnglishState.Downloading(0f)
        try {
            englishInstaller.download(manifest) { p -> english = EnglishState.Downloading(p) }
            withContext(NonCancellable) {
                translations?.close()
                translations = null
                withContext(Dispatchers.IO) { englishInstaller.commit() }
                prefs.englishVersion = manifest.version
                openTranslations()
                english = EnglishState.Idle
            }
            return true
        } catch (e: CancellationException) {
            englishInstaller.cleanUp()
            english = EnglishState.Idle
            throw e
        } catch (e: Exception) {
            englishInstaller.cleanUp()
            english = EnglishState.Failed(e.message ?: e.toString())
            if (translations == null) openTranslations()
            return false
        }
    }

    fun cancelDownload() {
        job?.cancel()
    }

    override fun onCleared() {
        (state as? LibraryState.Ready)?.library?.close()
        translations?.close()
    }
}
