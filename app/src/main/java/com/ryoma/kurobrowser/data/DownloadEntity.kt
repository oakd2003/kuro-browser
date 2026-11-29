package com.ryoma.kurobrowser.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: Long,
    val title: String?,
    @ColumnInfo(name = "enqueued_at") val enqueuedAt: Long,
    val url: String? = null
)
