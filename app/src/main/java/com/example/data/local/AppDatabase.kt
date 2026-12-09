package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [LectureEntity::class, ClassEntity::class, CourseEntity::class, TeacherFolderEntity::class],
    version = 9,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun lectureDao(): LectureDao
    abstract fun classDao(): ClassDao
    abstract fun courseDao(): CourseDao
    abstract fun teacherFolderDao(): TeacherFolderDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE lectures ADD COLUMN audioUrl TEXT")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE lectures ADD COLUMN classId INTEGER")
                db.execSQL("ALTER TABLE lectures ADD COLUMN courseId INTEGER")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS classes (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        teacherName TEXT NOT NULL,
                        description TEXT NOT NULL,
                        term TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS courses (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        classId INTEGER NOT NULL,
                        name TEXT NOT NULL,
                        teacherName TEXT NOT NULL,
                        description TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_courses_classId ON courses(classId)")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE classes ADD COLUMN classDateMillis INTEGER NOT NULL DEFAULT 0"
                )
                // برای کلاس‌های قدیمی، تاریخ کلاس را فعلاً برابر تاریخ ایجاد رکورد قرار می‌دهیم
                // تا داده قبلی از بین نرود و تاریخ خالی نمایش داده نشود.
                db.execSQL(
                    "UPDATE classes SET classDateMillis = createdAtMillis WHERE classDateMillis = 0"
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE lectures ADD COLUMN originalTranscript TEXT NOT NULL DEFAULT ''")
                // برای جلسات قدیمی، متن فعلی به‌عنوان نزدیک‌ترین نسخه موجود نگهداری می‌شود.
                db.execSQL("UPDATE lectures SET originalTranscript = transcript WHERE originalTranscript = ''")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE lectures ADD COLUMN isPublished INTEGER NOT NULL DEFAULT 1")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE classes ADD COLUMN isPublished INTEGER NOT NULL DEFAULT 1")
            }
        }


        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Additive migration only: preserve all existing classes and sessions.
                db.execSQL("ALTER TABLE classes ADD COLUMN ownerUid TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE classes ADD COLUMN folderId INTEGER")
                db.execSQL("ALTER TABLE lectures ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS teacher_folders (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        ownerUid TEXT NOT NULL,
                        name TEXT NOT NULL,
                        parentFolderId INTEGER,
                        createdAtMillis INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_teacher_folders_ownerUid_parentFolderId_name ON teacher_folders(ownerUid, parentFolderId, name)")
            }
        }

        internal val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // The historical 2->3 migration created courses without the foreign key
                // declared by the current Room entity. Check for orphans before rebuilding:
                // never silently discard or rewrite a course whose class is missing.
                val orphanCount = db.query(
                    "SELECT COUNT(*) FROM courses c LEFT JOIN classes cl ON cl.id = c.classId WHERE cl.id IS NULL"
                ).use { cursor ->
                    check(cursor.moveToFirst())
                    cursor.getLong(0)
                }
                check(orphanCount == 0L) {
                    "Cannot migrate courses: $orphanCount orphan course row(s) reference missing classes."
                }

                db.execSQL("""
                    CREATE TABLE courses_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        classId INTEGER NOT NULL,
                        name TEXT NOT NULL,
                        teacherName TEXT NOT NULL,
                        description TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        FOREIGN KEY(classId) REFERENCES classes(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO courses_new (id, classId, name, teacherName, description, createdAtMillis)
                    SELECT id, classId, name, teacherName, description, createdAtMillis FROM courses
                """.trimIndent())
                db.execSQL("DROP TABLE courses")
                db.execSQL("ALTER TABLE courses_new RENAME TO courses")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_courses_classId ON courses(classId)")

                // Preserve all folders, including legacy duplicate root paths.
                // Path uniqueness is enforced transactionally by TeacherFolderDao.
                db.execSQL("ALTER TABLE teacher_folders ADD COLUMN parentFolderKey INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE teacher_folders SET parentFolderKey = COALESCE(parentFolderId, 0)")
                db.execSQL("DROP INDEX IF EXISTS index_teacher_folders_ownerUid_parentFolderId_name")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_teacher_folders_ownerUid_parentFolderKey_name ON teacher_folders(ownerUid, parentFolderKey, name)")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "ostadyar_lecture_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
