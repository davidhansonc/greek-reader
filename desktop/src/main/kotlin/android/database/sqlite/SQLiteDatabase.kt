package android.database.sqlite

import android.database.Cursor
import org.sqlite.SQLiteConfig
import java.io.Closeable
import java.sql.Connection

/** Mac stand-in for Android's SQLiteDatabase, read-only, through the sqlite-jdbc driver (the same SQLite). */
class SQLiteDatabase private constructor(private val conn: Connection) : Closeable {

    fun rawQuery(sql: String, args: Array<String>?): Cursor {
        val st = conn.prepareStatement(sql)
        try {
            args?.forEachIndexed { i, a -> st.setString(i + 1, a) }
            return Cursor(st, st.executeQuery())
        } catch (e: Exception) {
            st.close()
            throw e
        }
    }

    override fun close() = conn.close()

    companion object {
        const val OPEN_READONLY = 1
        const val NO_LOCALIZED_COLLATORS = 16

        fun openDatabase(path: String, factory: Any?, flags: Int): SQLiteDatabase {
            val cfg = SQLiteConfig()
            if (flags and OPEN_READONLY != 0) cfg.setReadOnly(true)
            return SQLiteDatabase(cfg.createConnection("jdbc:sqlite:$path"))
        }
    }
}
