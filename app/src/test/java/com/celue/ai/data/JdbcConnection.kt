package com.celue.ai.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/** 单测用：sqlite-jdbc 包成 androidx.sqlite 的连接，用来在 JVM 上直接跑 Room 生成的迁移。 */
class JdbcConnection(val jdbc: Connection) : SQLiteConnection {
    override fun prepare(sql: String): SQLiteStatement = JdbcStatement(jdbc.prepareStatement(sql))
    override fun close() = jdbc.close()

    /** 执行一条不需要结果的语句。 */
    fun exec(sql: String) {
        jdbc.createStatement().use { it.execute(sql) }
    }

    /** 查询，每行转成 列名 → 值。 */
    fun rows(sql: String): List<Map<String, Any?>> = jdbc.createStatement().use { st ->
        st.executeQuery(sql).use { rs ->
            val md = rs.metaData
            val out = ArrayList<Map<String, Any?>>()
            while (rs.next()) out += (1..md.columnCount).associate { md.getColumnName(it) to rs.getObject(it) }
            out
        }
    }

    companion object {
        fun open(path: String): JdbcConnection {
            val conn = org.sqlite.JDBC().connect("jdbc:sqlite:$path", java.util.Properties())
                ?: DriverManager.getConnection("jdbc:sqlite:$path")
            return JdbcConnection(conn)
        }
    }
}

private class JdbcStatement(private val ps: PreparedStatement) : SQLiteStatement {
    private var rs: ResultSet? = null
    private var executed = false

    override fun bindBlob(index: Int, value: ByteArray) = ps.setBytes(index, value)
    override fun bindDouble(index: Int, value: Double) = ps.setDouble(index, value)
    override fun bindLong(index: Int, value: Long) = ps.setLong(index, value)
    override fun bindText(index: Int, value: String) = ps.setString(index, value)
    override fun bindNull(index: Int) = ps.setObject(index, null)

    override fun getBlob(index: Int): ByteArray = rs!!.getBytes(index + 1)
    override fun getDouble(index: Int): Double = rs!!.getDouble(index + 1)
    override fun getLong(index: Int): Long = rs!!.getLong(index + 1)
    override fun getText(index: Int): String = rs!!.getString(index + 1)
    override fun isNull(index: Int): Boolean = rs!!.getObject(index + 1) == null
    override fun getColumnCount(): Int = (rs?.metaData ?: ps.metaData)?.columnCount ?: 0
    override fun getColumnName(index: Int): String = (rs?.metaData ?: ps.metaData).getColumnName(index + 1)
    override fun getColumnType(index: Int): Int = when (rs!!.getObject(index + 1)) {
        null -> 5
        is Int, is Long -> 1
        is Double, is Float -> 2
        is ByteArray -> 4
        else -> 3
    }

    override fun step(): Boolean {
        if (!executed) {
            executed = true
            rs = if (ps.execute()) ps.resultSet else null
        }
        return rs?.next() ?: false
    }

    override fun reset() {
        rs?.close(); rs = null; executed = false
    }

    override fun clearBindings() = ps.clearParameters()

    override fun close() {
        rs?.close(); ps.close()
    }
}
