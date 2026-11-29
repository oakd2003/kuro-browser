package com.ryoma.kurobrowser.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: Long,
    val title: String?,
    @ColumnInfo(name = "enqueued_at") val enqueuedAt: Long,
    val url: String? = null,
    @ColumnInfo(name = "so_far") val soFar: Long = 0,
    val total: Long = -1,
    /** 0=進行中 1=済 2=失敗 */
    val state: Int = 0,
    val error: String? = null,
    @ColumnInfo(name = "local_uri") val localUri: String? = null
)
