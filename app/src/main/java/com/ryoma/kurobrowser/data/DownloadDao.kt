package com.ryoma.kurobrowser.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(download: DownloadEntity)

    @Query("SELECT * FROM downloads ORDER BY enqueued_at DESC")
    fun observe(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads ORDER BY enqueued_at DESC")
    suspend fun all(): List<DownloadEntity>

    @Query("UPDATE downloads SET so_far=:soFar, total=:total, state=:state, error=:error, local_uri=:localUri WHERE id=:id")
    suspend fun updateState(id: Long, soFar: Long, total: Long, state: Int, error: String?, localUri: String?)

    @Query("SELECT * FROM downloads WHERE state = 0 AND id < 0")
    suspend fun pendingOwn(): List<DownloadEntity>

    @Query("SELECT id FROM downloads")
    suspend fun allIds(): List<Long>

    @Query("DELETE FROM downloads")
    suspend fun deleteAll()

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: Long)
}
