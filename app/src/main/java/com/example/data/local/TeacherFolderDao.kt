package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TeacherFolderDao {
    @Query("SELECT * FROM teacher_folders WHERE ownerUid = :ownerUid ORDER BY name COLLATE NOCASE")
    fun observeFolders(ownerUid: String): Flow<List<TeacherFolderEntity>>

    @Query("SELECT * FROM teacher_folders ORDER BY ownerUid, name COLLATE NOCASE")
    suspend fun observeFoldersForBackup(): List<TeacherFolderEntity>

    @Query("SELECT * FROM teacher_folders WHERE id = :id AND ownerUid = :ownerUid")
    suspend fun getOwnedFolder(id: Long, ownerUid: String): TeacherFolderEntity?

    @Query("SELECT * FROM teacher_folders WHERE id = :id")
    suspend fun getById(id: Long): TeacherFolderEntity?

    @Query("SELECT * FROM teacher_folders WHERE ownerUid = :ownerUid AND parentFolderId IS :parentFolderId AND name = :name")
    suspend fun findByOwnerParentAndName(ownerUid: String, parentFolderId: Long?, name: String): List<TeacherFolderEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(folder: TeacherFolderEntity): Long

    @Transaction
    suspend fun insertIfPathAvailable(folder: TeacherFolderEntity): Long {
        check(findByOwnerParentAndName(folder.ownerUid, folder.parentFolderId, folder.name).isEmpty()) {
            "پوشه‌ای با همین نام در این مسیر وجود دارد."
        }
        return insert(folder)
    }

    @Update
    suspend fun update(folder: TeacherFolderEntity)

    @Transaction
    suspend fun updateIfPathAvailable(folder: TeacherFolderEntity) {
        check(findByOwnerParentAndName(folder.ownerUid, folder.parentFolderId, folder.name)
            .none { it.id != folder.id }) {
            "پوشه‌ای با همین نام در این مسیر وجود دارد."
        }
        update(folder)
    }

    @Delete
    suspend fun delete(folder: TeacherFolderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllForRestore(items: List<TeacherFolderEntity>)


    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingFromBackup(items: List<TeacherFolderEntity>): List<Long>

    @Query("DELETE FROM teacher_folders")
    suspend fun clearForRestore()

    @Query("SELECT COUNT(*) FROM classes WHERE folderId = :folderId")
    suspend fun countClasses(folderId: Long): Int

    @Query("UPDATE classes SET folderId = :targetFolderId WHERE folderId = :sourceFolderId AND id > 0")
    suspend fun moveClasses(sourceFolderId: Long, targetFolderId: Long?)
}
