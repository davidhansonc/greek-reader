package android.database

import java.io.Closeable
import java.sql.PreparedStatement
import java.sql.ResultSet

/** Mac stand-in for Android's Cursor over a JDBC result (columns counted from 0, as on Android). */
class Cursor internal constructor(private val st: PreparedStatement, private val rs: ResultSet) : Closeable {
    fun moveToNext(): Boolean = rs.next()
    fun moveToFirst(): Boolean = rs.next()
    fun getLong(i: Int): Long = rs.getLong(i + 1)
    fun getInt(i: Int): Int = rs.getInt(i + 1)
    fun getString(i: Int): String = rs.getString(i + 1)      // as on Android, check isNull first for a NULL
    fun isNull(i: Int): Boolean = rs.getObject(i + 1) == null
    override fun close() {
        runCatching { rs.close() }
        runCatching { st.close() }
    }
}
