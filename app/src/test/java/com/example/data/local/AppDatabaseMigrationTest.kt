package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppDatabaseMigrationTest {
    @Test
    fun `migration 8 to 9 preserves duplicate root folders and derives parent keys`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("""
                        CREATE TABLE teacher_folders (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            ownerUid TEXT NOT NULL,
                            name TEXT NOT NULL,
                            parentFolderId INTEGER,
                            createdAtMillis INTEGER NOT NULL
                        )
                    """.trimIndent())
                    db.execSQL("CREATE UNIQUE INDEX index_teacher_folders_ownerUid_parentFolderId_name ON teacher_folders(ownerUid, parentFolderId, name)")
                    db.execSQL("INSERT INTO teacher_folders(id, ownerUid, name, parentFolderId, createdAtMillis) VALUES (1, 'teacher-a', 'ریشه', NULL, 10)")
                    db.execSQL("INSERT INTO teacher_folders(id, ownerUid, name, parentFolderId, createdAtMillis) VALUES (2, 'teacher-a', 'ریشه', NULL, 20)")
                    db.execSQL("INSERT INTO teacher_folders(id, ownerUid, name, parentFolderId, createdAtMillis) VALUES (3, 'teacher-a', 'زیرپوشه', 1, 30)")
                }

                override fun onUpgrade(
                    db: androidx.sqlite.db.SupportSQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int
                ) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            AppDatabase.MIGRATION_8_9.migrate(db)

            val rows = db.query("SELECT id, parentFolderId, parentFolderKey FROM teacher_folders ORDER BY id")
            rows.use {
                assertTrue(it.moveToFirst())
                assertEquals(1L, it.getLong(0))
                assertTrue(it.isNull(1))
                assertEquals(0L, it.getLong(2))
                assertTrue(it.moveToNext())
                assertEquals(2L, it.getLong(0))
                assertTrue(it.isNull(1))
                assertEquals(0L, it.getLong(2))
                assertTrue(it.moveToNext())
                assertEquals(3L, it.getLong(0))
                assertEquals(1L, it.getLong(1))
                assertEquals(1L, it.getLong(2))
                assertFalse(it.moveToNext())
            }

            val count = db.query("SELECT COUNT(*) FROM teacher_folders")
            count.use {
                assertTrue(it.moveToFirst())
                assertEquals(3, it.getInt(0))
            }

            val indexes = db.query("PRAGMA index_list('teacher_folders')")
            indexes.use {
                var found = false
                while (it.moveToNext()) {
                    if (it.getString(it.getColumnIndexOrThrow("name")) ==
                        "index_teacher_folders_ownerUid_parentFolderKey_name"
                    ) {
                        found = true
                        assertEquals(0, it.getInt(it.getColumnIndexOrThrow("unique")))
                    }
                }
                assertTrue(found)
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun `folder DAO rejects duplicate root paths but allows same name for another owner`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.teacherFolderDao()
            dao.insertIfPathAvailable(TeacherFolderEntity(ownerUid = "teacher-a", name = "فقه"))
            try {
                dao.insertIfPathAvailable(TeacherFolderEntity(ownerUid = "teacher-a", name = "فقه"))
                fail("Duplicate root folder path must be rejected")
            } catch (_: IllegalStateException) {
                // Expected: path collision is rejected in the same transaction.
            }
            dao.insertIfPathAvailable(TeacherFolderEntity(ownerUid = "teacher-b", name = "فقه"))
            assertEquals(2, dao.observeFoldersForBackup().size)
        } finally {
            db.close()
        }
    }

}
