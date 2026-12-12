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
                        CREATE TABLE classes (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL
                        )
                    """.trimIndent())
                    db.execSQL("""
                        CREATE TABLE courses (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            classId INTEGER NOT NULL,
                            name TEXT NOT NULL,
                            teacherName TEXT NOT NULL,
                            description TEXT NOT NULL,
                            createdAtMillis INTEGER NOT NULL
                        )
                    """.trimIndent())
                    db.execSQL("CREATE INDEX index_courses_classId ON courses(classId)")
                    db.execSQL("INSERT INTO classes(id) VALUES (1)")
                    db.execSQL("INSERT INTO courses VALUES (20, 1, 'بیع', 'استاد', '', 100)")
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

            val courseRows = db.query("SELECT id, classId FROM courses")
            courseRows.use {
                assertTrue(it.moveToFirst())
                assertEquals(20L, it.getLong(0))
                assertEquals(1L, it.getLong(1))
                assertFalse(it.moveToNext())
            }
            val foreignKeys = db.query("PRAGMA foreign_key_list('courses')")
            foreignKeys.use {
                assertTrue(it.moveToFirst())
                assertEquals("classes", it.getString(it.getColumnIndexOrThrow("table")))
                assertEquals("CASCADE", it.getString(it.getColumnIndexOrThrow("on_delete")))
            }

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

    @Test
    fun `migration refuses orphan courses without modifying legacy tables`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE classes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
                    db.execSQL("""
                        CREATE TABLE courses (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            classId INTEGER NOT NULL, name TEXT NOT NULL,
                            teacherName TEXT NOT NULL, description TEXT NOT NULL,
                            createdAtMillis INTEGER NOT NULL
                        )
                    """.trimIndent())
                    db.execSQL("CREATE TABLE teacher_folders (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ownerUid TEXT NOT NULL, name TEXT NOT NULL, parentFolderId INTEGER, createdAtMillis INTEGER NOT NULL)")
                    db.execSQL("INSERT INTO courses VALUES (7, 999, 'درس یتیم', 'استاد', '', 100)")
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
            try {
                AppDatabase.MIGRATION_8_9.migrate(db)
                fail("Migration must reject courses without a matching class")
            } catch (expected: IllegalStateException) {
                assertTrue(expected.message.orEmpty().contains("درس‌هایی"))
            }
            val rows = db.query("SELECT id, classId FROM courses")
            rows.use {
                assertTrue(it.moveToFirst())
                assertEquals(7L, it.getLong(0))
                assertEquals(999L, it.getLong(1))
                assertFalse(it.moveToNext())
            }
            val columns = db.query("PRAGMA table_info('teacher_folders')")
            columns.use {
                var hasParentKey = false
                while (it.moveToNext()) {
                    if (it.getString(it.getColumnIndexOrThrow("name")) == "parentFolderKey") {
                        hasParentKey = true
                    }
                }
                assertFalse(hasParentKey)
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun `room opens a complete version 8 database through the 8 to 9 migration`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-e2e-${System.nanoTime()}"
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("""
                        CREATE TABLE classes (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            name TEXT NOT NULL, teacherName TEXT NOT NULL,
                            description TEXT NOT NULL, term TEXT NOT NULL,
                            classDateMillis INTEGER NOT NULL DEFAULT 0, isPublished INTEGER NOT NULL DEFAULT 1,
                            createdAtMillis INTEGER NOT NULL, ownerUid TEXT NOT NULL DEFAULT '',
                            folderId INTEGER
                        )
                    """.trimIndent())
                    db.execSQL("""
                        CREATE TABLE courses (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            classId INTEGER NOT NULL, name TEXT NOT NULL,
                            teacherName TEXT NOT NULL, description TEXT NOT NULL,
                            createdAtMillis INTEGER NOT NULL
                        )
                    """.trimIndent())
                    db.execSQL("CREATE INDEX index_courses_classId ON courses(classId)")
                    db.execSQL("""
                        CREATE TABLE lectures (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            title TEXT NOT NULL, courseName TEXT NOT NULL,
                            professorName TEXT NOT NULL, classId INTEGER, courseId INTEGER,
                            dateMillis INTEGER NOT NULL, audioFilePath TEXT, audioUrl TEXT,
                            audioDurationMs INTEGER NOT NULL, transcript TEXT NOT NULL,
                            originalTranscript TEXT NOT NULL DEFAULT '', aiSummary TEXT, aiKeyPoints TEXT,
                            aiQuizJson TEXT, tags TEXT NOT NULL, isFavorite INTEGER NOT NULL,
                            isPublished INTEGER NOT NULL DEFAULT 1, lastEditedMillis INTEGER NOT NULL,
                            sortOrder INTEGER NOT NULL DEFAULT 0
                        )
                    """.trimIndent())
                    db.execSQL("""
                        CREATE TABLE teacher_folders (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            ownerUid TEXT NOT NULL, name TEXT NOT NULL,
                            parentFolderId INTEGER, createdAtMillis INTEGER NOT NULL
                        )
                    """.trimIndent())
                    db.execSQL("CREATE UNIQUE INDEX index_teacher_folders_ownerUid_parentFolderId_name ON teacher_folders(ownerUid, parentFolderId, name)")
                    db.execSQL("INSERT INTO classes VALUES (1, 'فقه', 'استاد', '', '', 100, 1, 100, 'teacher-a', NULL)")
                    db.execSQL("INSERT INTO courses VALUES (2, 1, 'بیع', 'استاد', '', 100)")
                    db.execSQL("INSERT INTO lectures VALUES (3, 'جلسه اول', 'بیع', 'استاد', 1, 2, 100, NULL, NULL, 0, 'متن', 'متن', NULL, NULL, NULL, '', 0, 1, 100, 0)")
                    db.execSQL("INSERT INTO teacher_folders VALUES (10, 'teacher-a', 'ریشه', NULL, 100)")
                    db.execSQL("INSERT INTO teacher_folders VALUES (11, 'teacher-a', 'ریشه', NULL, 101)")
                }

                override fun onUpgrade(
                    db: androidx.sqlite.db.SupportSQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int
                ) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        helper.writableDatabase
        helper.close()

        val room = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_8_9)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals(1L, room.classDao().getById(1L)?.id)
            assertEquals(1L, room.courseDao().getById(2L)?.classId)
            assertEquals(1L, room.lectureDao().getLectureById(3L)?.classId)
            val folders = room.teacherFolderDao().observeFoldersForBackup()
            assertEquals(2, folders.size)
            assertTrue(folders.all { it.parentFolderKey == 0L })
            val foreignKeys = room.openHelper.readableDatabase.query("PRAGMA foreign_key_list('courses')")
            foreignKeys.use {
                assertTrue(it.moveToFirst())
                assertEquals("classes", it.getString(it.getColumnIndexOrThrow("table")))
                assertEquals("CASCADE", it.getString(it.getColumnIndexOrThrow("on_delete")))
            }
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

}
