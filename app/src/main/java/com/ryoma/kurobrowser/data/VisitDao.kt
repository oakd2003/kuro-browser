package com.ryoma.kurobrowser.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface VisitDao {
    @Query("SELECT * FROM visits ORDER BY visited_at DESC")
    fun observe(): Flow<List<Visit>>

    @Query("SELECT * FROM visits WHERE url LIKE '%' || :q || '%' OR title LIKE '%' || :q || '%' ORDER BY visited_at DESC")
    fun search(q: String): Flow<List<Visit>>

    @Query("SELECT * FROM visits ORDER BY visited_at DESC LIMIT 1")
    suspend fun latest(): Visit?

    @Insert
    suspend fun insert(visit: Visit): Long

    @Query("UPDATE visits SET visited_at = :at, title = :title WHERE id = :id")
    suspend fun updateTime(id: Long, at: Long, title: String?)

    @Query("DELETE FROM visits WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM visits")
    suspend fun deleteAll()

    @Query("DELETE FROM visits WHERE visited_at < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    @Query("DELETE FROM visits WHERE id NOT IN (SELECT id FROM visits ORDER BY visited_at DESC LIMIT :keep)")
    suspend fun trimTo(keep: Int)
}
