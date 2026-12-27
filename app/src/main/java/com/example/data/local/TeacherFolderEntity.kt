package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "teacher_folders",
    indices = [Index(value = ["ownerUid", "parentFolderKey", "name"])]
)
data class TeacherFolderEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val ownerUid: String,
    val name: String,
    val parentFolderId: Long? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    // SQLite UNIQUE indexes treat NULL values as distinct. A non-null key
    // represents root folders with 0 and nested folders with their parent ID.
    val parentFolderKey: Long = parentFolderId ?: 0L
)
