package com.celue.ai.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/** 被截断的工具输出全文；read_tool_output 从这里分页读。 */
@Entity(tableName = "tool_outputs", indices = [androidx.room.Index("sessionId")])
data class ToolOutputEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long?,
    val toolName: String,
    val text: String,
    val createdAt: Long,
)

data class ToolOutputRecord(
    val id: Long,
    val sessionId: Long?,
    val toolName: String,
    val text: String,
    val createdAt: Long,
)

interface ToolOutputStore {
    suspend fun save(sessionId: Long?, toolName: String, text: String): Long
    suspend fun get(id: Long): ToolOutputRecord?
}

@Dao
interface ToolOutputDao {
    @Insert
    suspend fun insert(o: ToolOutputEntity): Long

    @Query("SELECT * FROM tool_outputs WHERE id = :id")
    suspend fun get(id: Long): ToolOutputEntity?

    @Query("DELETE FROM tool_outputs WHERE sessionId = :sessionId")
    suspend fun deleteForSession(sessionId: Long)

    @Query("DELETE FROM tool_outputs")
    suspend fun deleteAll()
}

class RoomToolOutputStore(private val dao: ToolOutputDao) : ToolOutputStore {
    override suspend fun save(sessionId: Long?, toolName: String, text: String): Long =
        dao.insert(ToolOutputEntity(sessionId = sessionId, toolName = toolName, text = text, createdAt = System.currentTimeMillis()))

    override suspend fun get(id: Long): ToolOutputRecord? = dao.get(id)?.let {
        ToolOutputRecord(it.id, it.sessionId, it.toolName, it.text, it.createdAt)
    }
}
