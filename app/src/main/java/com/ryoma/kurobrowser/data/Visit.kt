package com.ryoma.kurobrowser.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "visits",
    indices = [Index(value = ["visited_at"])]
)
data class Visit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String?,
    @ColumnInfo(name = "visited_at") val visitedAt: Long
)
