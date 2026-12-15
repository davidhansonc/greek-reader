package app.greekreader.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** Contents of manifest.json published by .github/workflows/build-db.yml. */
data class LibraryManifest(
    val version: Long,
    val url: String,
    val sha256: String,
    val size: Long,           // bytes of greek.db.gz
    val dbSize: Long,         // bytes of greek.db once unpacked
    val schemaVersion: Int,
    val corpusVersions: String,
    /** english.db, the optional download of English translations (pipeline/build_translations.py), if listed. */
    val english: LibraryManifest? = null,
) {
    val sizeMb: Long get() = size / 1_000_000
}

/**
 * Puts greek.db (or, with [name], english.db) in the app's files folder, either from a database bundled in
 * assets (handy during development) or by downloading the published release.
 * New databases are written beside the old one and renamed over it, so a
 * failed download never leaves a broken library.
 */
class LibraryInstaller(private val context: Context, private val name: String = DB_NAME) {

    val dbFile = File(context.filesDir, name)
    private val partFile = File(context.filesDir, "$name.gz.part")
    private val tmpFile = File(context.filesDir, "$name.tmp")

    fun isInstalled(): Boolean = dbFile.exists()

    fun hasBundledDb(): Boolean = try {
        context.assets.open(name).close(); true
    } catch (e: IOException) {
        false
    }

    suspend fun installBundled() = withContext(Dispatchers.IO) {
        context.assets.open(name).use { input ->
            tmpFile.outputStream().use { input.copyTo(it, BUFFER) }
        }
        commit()
    }

    suspend fun fetchManifest(url: String): LibraryManifest = withContext(Dispatchers.IO) {
        val text = open(url).inputStream.bufferedReader().use { it.readText() }
        val j = JSONObject(text)
        val version = j.getLong("version")
        fun read(o: JSONObject) = LibraryManifest(
            version = version,             // english.db is built with greek.db, from its refs: one version for both
            url = o.getString("url"),
            sha256 = o.getString("sha256").lowercase(),
            size = o.getLong("size"),
            dbSize = o.optLong("db_size"),
            schemaVersion = o.optInt("schema_version", 1),
            corpusVersions = j.optString("corpus_versions"),
        )
        read(j).copy(english = j.optJSONObject("english")?.let(::read))
    }

    /**
     * Downloads and unpacks the database to a temporary file. Call [commit]
     * afterwards (with the current Library closed) to swap it in.
     */
    suspend fun download(manifest: LibraryManifest, onProgress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val free = context.filesDir.usableSpace
            if (free < manifest.size + manifest.dbSize + SPACE_MARGIN) {
                throw IOException("Not enough storage: need about ${(manifest.size + manifest.dbSize) / 1_000_000} MB free")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            val conn = open(manifest.url)
            try {
                DigestInputStream(conn.inputStream.buffered(BUFFER), digest).use { input ->
                    partFile.outputStream().use { out ->
                        val buf = ByteArray(BUFFER)
                        var done = 0L
                        while (true) {
                            ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            onProgress((done.toFloat() / manifest.size).coerceIn(0f, 1f))
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != manifest.sha256) {
                partFile.delete()
                throw IOException("Download was corrupted (checksum mismatch). Please try again.")
            }
            GZIPInputStream(partFile.inputStream().buffered(BUFFER)).use { input ->
                tmpFile.outputStream().use { input.copyTo(it, BUFFER) }
            }
            partFile.delete()
        }

    /** Replace the database with the freshly written temp file. The Library (or Translations) must be closed. */
    fun commit() {
        if (!tmpFile.renameTo(dbFile)) {
            dbFile.delete()
            if (!tmpFile.renameTo(dbFile)) throw IOException("Could not install the library file")
        }
    }

    /** Delete the installed database (english.db, from Settings). It must be closed. */
    fun remove() {
        cleanUp()
        dbFile.delete()
    }

    fun cleanUp() {
        partFile.delete()
        tmpFile.delete()
    }

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IOException("Server returned HTTP $code for $url")
        }
        return conn
    }

    companion object {
        const val DB_NAME = "greek.db"
        private const val BUFFER = 64 * 1024
        private const val SPACE_MARGIN = 50_000_000L
    }
}
