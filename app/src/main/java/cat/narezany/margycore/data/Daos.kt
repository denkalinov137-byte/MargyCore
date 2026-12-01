package cat.narezany.margycore.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: SessionEntity): Long

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun byId(id: Long): SessionEntity?

    @Query("UPDATE sessions SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touch(id: Long, updatedAt: Long)

    @Query("UPDATE sessions SET title = :title WHERE id = :id")
    suspend fun rename(id: Long, title: String)

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface MessageDao {
    @Insert
    suspend fun insert(message: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY id ASC")
    fun observe(sessionId: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY id ASC")
    suspend fun list(sessionId: Long): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId AND turnId >= :turnId ORDER BY id ASC")
    suspend fun fromTurn(sessionId: Long, turnId: Long): List<MessageEntity>

    @Query("SELECT DISTINCT turnId FROM messages WHERE sessionId = :sessionId AND turnId IS NOT NULL ORDER BY turnId ASC")
    suspend fun turnIds(sessionId: Long): List<Long>

    @Query("DELETE FROM messages WHERE sessionId = :sessionId")
    suspend fun clear(sessionId: Long)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM messages WHERE sessionId = :sessionId AND turnId = :turnId")
    suspend fun deleteFromTurn(sessionId: Long, turnId: Long)

    @Query("DELETE FROM messages WHERE sessionId = :sessionId AND turnId >= :turnId")
    suspend fun deleteFromTurnOnward(sessionId: Long, turnId: Long)
}

@Dao
interface ProviderDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(provider: ProviderEntity)

    @Query("SELECT * FROM providers ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<ProviderEntity>>

    @Query("SELECT * FROM providers WHERE id = :id")
    suspend fun byId(id: String): ProviderEntity?

    @Query("DELETE FROM providers WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface ModelDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(models: List<ModelEntity>)

    @Query("SELECT * FROM models ORDER BY modelId COLLATE NOCASE")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE providerId = :providerId ORDER BY modelId COLLATE NOCASE")
    suspend fun byProvider(providerId: String): List<ModelEntity>

    @Query("DELETE FROM models WHERE providerId = :providerId")
    suspend fun deleteByProvider(providerId: String)
}
