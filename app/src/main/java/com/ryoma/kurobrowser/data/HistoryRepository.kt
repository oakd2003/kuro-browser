package com.ryoma.kurobrowser.data

import android.content.Context
import com.ryoma.kurobrowser.Settings
import kotlinx.coroutines.flow.Flow

class HistoryRepository(private val context: Context) {
    private val dao = AppDatabase.get(context).visitDao()
    private val settings = Settings.get(context)

    fun observe(): Flow<List<Visit>> = dao.observe()

    fun search(query: String): Flow<List<Visit>> = dao.search(query)

    suspend fun record(url: String, title: String?) {
        val now = System.currentTimeMillis()
        val latest = dao.latest()
        if (latest != null && latest.url == url) {
            dao.updateTime(latest.id, now, title)
        } else {
            dao.insert(Visit(url = url, title = title, visitedAt = now))
            dao.trimTo(MAX_VISITS)
        }
    }

    suspend fun sweep() {
        val days = settings.retentionDays()
        when {
            days == 0 -> dao.deleteAll()
            days > 0 -> dao.deleteOlderThan(System.currentTimeMillis() - days * 86_400_000L)
        }
    }

    suspend fun delete(id: Long) = dao.delete(id)

    suspend fun clear() = dao.deleteAll()

    companion object {
        const val MAX_VISITS = 5000
    }
}
