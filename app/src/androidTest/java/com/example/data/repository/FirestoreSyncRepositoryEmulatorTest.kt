package com.example.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.local.AppDatabase
import com.example.data.local.ClassEntity
import com.example.data.local.CourseEntity
import com.example.data.local.LectureEntity
import com.example.data.local.TeacherFolderEntity
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Exercises the Android Firestore SDK against a dedicated, rules-open emulator.
 * This test never points at the production Firebase project.
 */
@RunWith(AndroidJUnit4::class)
class FirestoreSyncRepositoryEmulatorTest {

    @Test
    fun uploadsAndRestoresLargeLectureTextAcrossFirestoreChunks() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uid = "private-backup-emulator-${UUID.randomUUID()}"
        val appName = "private-backup-test-${UUID.randomUUID()}"
        val options = FirebaseOptions.Builder()
            .setApplicationId("1:1234567890:android:abcdef1234567890")
            .setApiKey("emulator-only-api-key")
            .setProjectId("demo-darsyar-private-backup")
            .build()
        val app = FirebaseApp.initializeApp(context, options, appName)
        assertNotNull("Test FirebaseApp must initialize", app)

        val firestore = FirebaseFirestore.getInstance(app!!)
        firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setPersistenceEnabled(false)
            .build()
        firestore.useEmulator("10.0.2.2", 8080)

        val sourceDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val sourceClassId = sourceDb.classDao().insert(
                ClassEntity(name = "کلاس آزمون بازیابی", ownerUid = uid)
            )
            val largeTranscript = buildString {
                repeat(11_000) { append("متن فارسی آزمون بازیابی جلسه؛ ") }
            }
            sourceDb.lectureDao().insertLecture(
                LectureEntity(
                    title = "جلسه با متن طولانی",
                    courseName = "",
                    professorName = "آزمون",
                    classId = sourceClassId,
                    transcript = largeTranscript,
                    originalTranscript = largeTranscript
                )
            )

            val sourceRepository = FirestoreSyncRepository(
                lectureDao = sourceDb.lectureDao(),
                classDao = sourceDb.classDao(),
                courseDao = sourceDb.courseDao(),
                database = sourceDb,
                teacherFolderDao = sourceDb.teacherFolderDao(),
                firestore = firestore
            )
            sourceRepository.uploadSnapshot(uid)

            // An unrelated local record must survive the additive restore.
            restoredDb.classDao().insert(
                ClassEntity(id = 900_001L, name = "رکورد محلی", ownerUid = uid)
            )
            val restoreRepository = FirestoreSyncRepository(
                lectureDao = restoredDb.lectureDao(),
                classDao = restoredDb.classDao(),
                courseDao = restoredDb.courseDao(),
                database = restoredDb,
                teacherFolderDao = restoredDb.teacherFolderDao(),
                firestore = firestore
            )
            assertEquals(true, restoreRepository.restoreFromCloud(uid))

            val restoredClasses = restoredDb.classDao().getAllForBackup()
            assertEquals(2, restoredClasses.size)
            assertNotNull(restoredClasses.firstOrNull { it.name == "کلاس آزمون بازیابی" })
            assertNotNull(restoredClasses.firstOrNull { it.id == 900_001L })

            val restoredLectures = restoredDb.lectureDao().getAllForBackup()
            assertEquals(1, restoredLectures.size)
            assertEquals(largeTranscript, restoredLectures.single().transcript)
            assertEquals(largeTranscript, restoredLectures.single().originalTranscript)
        } finally {
            sourceDb.close()
            restoredDb.close()
            app.delete()
        }
    }

    @Test
    fun restoresSchemaOnePrivateBackupAndMigratesRootAfterSuccessfulUpload() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uid = "legacy-private-emulator-${UUID.randomUUID()}"
        val appName = "legacy-private-test-${UUID.randomUUID()}"
        val options = FirebaseOptions.Builder()
            .setApplicationId("1:1234567890:android:abcdef1234567890")
            .setApiKey("emulator-only-api-key")
            .setProjectId("demo-darsyar-private-backup")
            .build()
        val app = FirebaseApp.initializeApp(context, options, appName)
        assertNotNull("Test FirebaseApp must initialize", app)
        val firestore = FirebaseFirestore.getInstance(app!!)
        firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setPersistenceEnabled(false)
            .build()
        firestore.useEmulator("10.0.2.2", 8080)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val root = firestore.collection("teacher_data").document(uid)
            Tasks.await(root.set(
                mapOf(
                    "schemaVersion" to 1L,
                    "ownerUid" to uid,
                    "classes" to listOf(
                        mapOf(
                            "id" to 71001L,
                            "name" to "کلاس قدیمی",
                            "teacherName" to "استاد آزمون",
                            "description" to "",
                            "term" to "",
                            "classDateMillis" to 1L,
                            "isPublished" to true,
                            "createdAtMillis" to 1L,
                            "ownerUid" to uid,
                            "folderId" to null
                        )
                    ),
                    "courses" to emptyList<Map<String, Any?>>(),
                    "lectures" to emptyList<Map<String, Any?>>()
                )
            ))

            val repository = FirestoreSyncRepository(
                lectureDao = db.lectureDao(),
                classDao = db.classDao(),
                courseDao = db.courseDao(),
                database = db,
                teacherFolderDao = db.teacherFolderDao(),
                firestore = firestore
            )
            assertEquals(true, repository.restoreFromCloud(uid))
            assertNotNull(db.classDao().getById(71001L))
            assertEquals(4L, Tasks.await(root.get()).getLong("schemaVersion"))
        } finally {
            db.close()
            app.delete()
        }
    }

    @Test
    fun rejectsSchemaOnePrivateBackupWithUnownedClassWithoutChangingCloudRootOrLocalRows() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uid = "legacy-invalid-emulator-${UUID.randomUUID()}"
        val appName = "legacy-invalid-test-${UUID.randomUUID()}"
        val options = FirebaseOptions.Builder()
            .setApplicationId("1:1234567890:android:abcdef1234567890")
            .setApiKey("emulator-only-api-key")
            .setProjectId("demo-darsyar-private-backup")
            .build()
        val app = FirebaseApp.initializeApp(context, options, appName)
        assertNotNull("Test FirebaseApp must initialize", app)
        val firestore = FirebaseFirestore.getInstance(app!!)
        firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setPersistenceEnabled(false)
            .build()
        firestore.useEmulator("10.0.2.2", 8080)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.classDao().insert(ClassEntity(id = 71002L, name = "رکورد محلی", ownerUid = uid))
            val root = firestore.collection("teacher_data").document(uid)
            Tasks.await(root.set(
                mapOf(
                    "schemaVersion" to 1L,
                    "ownerUid" to uid,
                    "classes" to listOf(mapOf("id" to 71003L, "name" to "کلاس بدون مالک")),
                    "courses" to emptyList<Map<String, Any?>>(),
                    "lectures" to emptyList<Map<String, Any?>>()
                )
            ))

            val repository = FirestoreSyncRepository(
                lectureDao = db.lectureDao(),
                classDao = db.classDao(),
                courseDao = db.courseDao(),
                database = db,
                teacherFolderDao = db.teacherFolderDao(),
                firestore = firestore
            )
            var failed = false
            try {
                repository.restoreFromCloud(uid)
            } catch (_: IllegalStateException) {
                failed = true
            }
            assertEquals(true, failed)
            assertNotNull(db.classDao().getById(71002L))
            assertEquals(null, db.classDao().getById(71003L))
            assertEquals(1L, Tasks.await(root.get()).getLong("schemaVersion"))
        } finally {
            db.close()
            app.delete()
        }
    }

    @Test
    fun restoresSchemaTwoPrivateBackupWithoutGenerationManifest() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uid = "schema-two-emulator-${UUID.randomUUID()}"
        val app = FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder()
                .setApplicationId("1:1234567890:android:abcdef1234567890")
                .setApiKey("emulator-only-api-key")
                .setProjectId("demo-darsyar-private-backup")
                .build(),
            "schema-two-test-${UUID.randomUUID()}"
        )
        assertNotNull("Test FirebaseApp must initialize", app)
        val firestore = FirebaseFirestore.getInstance(app!!)
        firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setPersistenceEnabled(false)
            .build()
        firestore.useEmulator("10.0.2.2", 8080)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val root = firestore.collection("teacher_data").document(uid)
            Tasks.await(root.set(mapOf(
                "schemaVersion" to 2L,
                "ownerUid" to uid,
                "recordCount" to 1L
            )))
            Tasks.await(root.collection("records").document("class_72001").set(mapOf(
                "recordType" to "class",
                "id" to 72001L,
                "name" to "کلاس نسخه دوم",
                "teacherName" to "استاد آزمون",
                "description" to "",
                "term" to "",
                "classDateMillis" to 2L,
                "isPublished" to true,
                "createdAtMillis" to 2L,
                "ownerUid" to uid,
                "folderId" to null
            )))

            val repository = FirestoreSyncRepository(
                lectureDao = db.lectureDao(),
                classDao = db.classDao(),
                courseDao = db.courseDao(),
                database = db,
                teacherFolderDao = db.teacherFolderDao(),
                firestore = firestore
            )
            assertEquals(true, repository.restoreFromCloud(uid))
            assertNotNull(db.classDao().getById(72001L))
        } finally {
            db.close()
            app.delete()
        }
    }

    @Test
    fun restoresSchemaThreePrivateBackupUsingExactGenerationManifest() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uid = "schema-three-emulator-${UUID.randomUUID()}"
        val snapshotId = "legacy-generation-${UUID.randomUUID()}"
        val app = FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder()
                .setApplicationId("1:1234567890:android:abcdef1234567890")
                .setApiKey("emulator-only-api-key")
                .setProjectId("demo-darsyar-private-backup")
                .build(),
            "schema-three-test-${UUID.randomUUID()}"
        )
        assertNotNull("Test FirebaseApp must initialize", app)
        val firestore = FirebaseFirestore.getInstance(app!!)
        firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setPersistenceEnabled(false)
            .build()
        firestore.useEmulator("10.0.2.2", 8080)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val root = firestore.collection("teacher_data").document(uid)
            val recordId = "${snapshotId}__class_73001"
            Tasks.await(root.set(mapOf(
                "schemaVersion" to 3L,
                "ownerUid" to uid,
                "recordCount" to 1L,
                "snapshotId" to snapshotId,
                "recordIds" to listOf(recordId),
                "folders" to emptyList<Map<String, Any?>>()
            )))
            Tasks.await(root.collection("records").document(recordId).set(mapOf(
                "recordType" to "class",
                "snapshotId" to snapshotId,
                "id" to 73001L,
                "name" to "کلاس نسخه سوم",
                "teacherName" to "استاد آزمون",
                "description" to "",
                "term" to "",
                "classDateMillis" to 3L,
                "isPublished" to true,
                "createdAtMillis" to 3L,
                "ownerUid" to uid,
                "folderId" to null
            )))

            val repository = FirestoreSyncRepository(
                lectureDao = db.lectureDao(),
                classDao = db.classDao(),
                courseDao = db.courseDao(),
                database = db,
                teacherFolderDao = db.teacherFolderDao(),
                firestore = firestore
            )
            assertEquals(true, repository.restoreFromCloud(uid))
            assertNotNull(db.classDao().getById(73001L))
        } finally {
            db.close()
            app.delete()
        }
    }


    @Test
    fun rejectsSchemaTwoBackupWithStaleExtraRecordWithoutChangingLocalRows() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uid = "schema-two-stale-emulator-${UUID.randomUUID()}"
        val app = FirebaseApp.initializeApp(context, FirebaseOptions.Builder()
            .setApplicationId("1:1234567890:android:abcdef1234567890")
            .setApiKey("emulator-only-api-key").setProjectId("demo-darsyar-private-backup").build(),
            "schema-two-stale-test-${UUID.randomUUID()}")
        assertNotNull("Test FirebaseApp must initialize", app)
        val firestore = FirebaseFirestore.getInstance(app!!)
        firestore.firestoreSettings = FirebaseFirestoreSettings.Builder().setPersistenceEnabled(false).build()
        firestore.useEmulator("10.0.2.2", 8080)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.classDao().insert(ClassEntity(id = 74001L, name = "رکورد محلی", ownerUid = uid))
            val root = firestore.collection("teacher_data").document(uid)
            Tasks.await(root.set(mapOf("schemaVersion" to 2L, "ownerUid" to uid, "recordCount" to 1L)))
            val valid = mapOf<String, Any?>(
                "recordType" to "class", "id" to 74002L, "name" to "کلاس معتبر",
                "teacherName" to "آزمون", "description" to "", "term" to "",
                "classDateMillis" to 2L, "isPublished" to false, "createdAtMillis" to 2L,
                "ownerUid" to uid, "folderId" to null)
            Tasks.await(root.collection("records").document("class_74002").set(valid))
            Tasks.await(root.collection("records").document("class_74003").set(
                valid + ("id" to 74003L) + ("name" to "رکورد اضافی قدیمی")))
            val repository = FirestoreSyncRepository(
                lectureDao = db.lectureDao(), classDao = db.classDao(), courseDao = db.courseDao(),
                database = db, teacherFolderDao = db.teacherFolderDao(), firestore = firestore)
            var failed = false
            try { repository.restoreFromCloud(uid) } catch (_: IllegalStateException) { failed = true }
            assertEquals(true, failed)
            assertNotNull(db.classDao().getById(74001L))
            assertEquals(null, db.classDao().getById(74002L))
            assertEquals(null, db.classDao().getById(74003L))
            assertEquals(2L, Tasks.await(root.get()).getLong("schemaVersion"))
        } finally { db.close(); app.delete() }
    }

    @Test
    fun rejectsSchemaThreeGenerationWithUnlistedRecordWithoutChangingLocalRows() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uid = "schema-three-extra-emulator-${UUID.randomUUID()}"
        val snapshotId = "legacy-generation-${UUID.randomUUID()}"
        val app = FirebaseApp.initializeApp(context, FirebaseOptions.Builder()
            .setApplicationId("1:1234567890:android:abcdef1234567890")
            .setApiKey("emulator-only-api-key").setProjectId("demo-darsyar-private-backup").build(),
            "schema-three-extra-test-${UUID.randomUUID()}")
        assertNotNull("Test FirebaseApp must initialize", app)
        val firestore = FirebaseFirestore.getInstance(app!!)
        firestore.firestoreSettings = FirebaseFirestoreSettings.Builder().setPersistenceEnabled(false).build()
        firestore.useEmulator("10.0.2.2", 8080)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.classDao().insert(ClassEntity(id = 75001L, name = "رکورد محلی", ownerUid = uid))
            val root = firestore.collection("teacher_data").document(uid)
            val listedId = "${snapshotId}__class_75002"
            Tasks.await(root.set(mapOf("schemaVersion" to 3L, "ownerUid" to uid, "recordCount" to 1L,
                "snapshotId" to snapshotId, "recordIds" to listOf(listedId),
                "folders" to emptyList<Map<String, Any?>>())))
            val listed = mapOf<String, Any?>(
                "recordType" to "class", "snapshotId" to snapshotId, "id" to 75002L,
                "name" to "کلاس فهرست‌شده", "teacherName" to "آزمون", "description" to "",
                "term" to "", "classDateMillis" to 3L, "isPublished" to false,
                "createdAtMillis" to 3L, "ownerUid" to uid, "folderId" to null)
            Tasks.await(root.collection("records").document(listedId).set(listed))
            Tasks.await(root.collection("records").document("${snapshotId}__class_75003").set(
                listed + ("id" to 75003L) + ("name" to "رکورد خارج از فهرست")))
            val repository = FirestoreSyncRepository(
                lectureDao = db.lectureDao(), classDao = db.classDao(), courseDao = db.courseDao(),
                database = db, teacherFolderDao = db.teacherFolderDao(), firestore = firestore)
            var failed = false
            try { repository.restoreFromCloud(uid) } catch (_: IllegalArgumentException) { failed = true }
            assertEquals(true, failed)
            assertNotNull(db.classDao().getById(75001L))
            assertEquals(null, db.classDao().getById(75002L))
            assertEquals(null, db.classDao().getById(75003L))
            assertEquals(3L, Tasks.await(root.get()).getLong("schemaVersion"))
        } finally { db.close(); app.delete() }
    }


    private data class SchemaTwoFixture(
        val uid: String,
        val app: FirebaseApp,
        val firestore: FirebaseFirestore,
        val db: AppDatabase,
        val root: com.google.firebase.firestore.DocumentReference,
        val repository: FirestoreSyncRepository
    ) {
        fun close() {
            db.close()
            app.delete()
        }
    }

    private fun newSchemaTwoFixture(prefix: String): SchemaTwoFixture {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uid = "$prefix-${UUID.randomUUID()}"
        val app = FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder()
                .setApplicationId("1:1234567890:android:abcdef1234567890")
                .setApiKey("emulator-only-api-key")
                .setProjectId("demo-darsyar-private-backup")
                .build(),
            "$prefix-test-${UUID.randomUUID()}"
        )
        assertNotNull("Test FirebaseApp must initialize", app)
        val firestore = FirebaseFirestore.getInstance(app!!)
        firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setPersistenceEnabled(false)
            .build()
        firestore.useEmulator("10.0.2.2", 8080)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val root = firestore.collection("teacher_data").document(uid)
        val repository = FirestoreSyncRepository(
            lectureDao = db.lectureDao(),
            classDao = db.classDao(),
            courseDao = db.courseDao(),
            database = db,
            teacherFolderDao = db.teacherFolderDao(),
            firestore = firestore
        )
        return SchemaTwoFixture(uid, app, firestore, db, root, repository)
    }

    private suspend fun seedSchemaTwo(
        fixture: SchemaTwoFixture,
        records: List<Map<String, Any?>>,
        folders: List<Map<String, Any?>> = emptyList()
    ) {
        Tasks.await(fixture.root.set(mapOf(
            "schemaVersion" to 2L,
            "ownerUid" to fixture.uid,
            "recordCount" to records.size.toLong(),
            "folders" to folders
        )))
        records.forEach { record ->
            val type = record["recordType"] as String
            val id = (record["id"] as Number).toLong()
            Tasks.await(fixture.root.collection("records")
                .document("${type}_${id}").set(record))
        }
    }

    @Test
    fun rejectsClassIdCollisionWithLocalRecordWithoutChangingLocalRows() = runBlocking {
        val fixture = newSchemaTwoFixture("class-id-collision")
        try {
            fixture.db.classDao().insert(ClassEntity(
                id = 76001L, name = "کلاس محلی حساب دیگر", ownerUid = "another-owner"
            ))
            seedSchemaTwo(fixture, listOf(mapOf(
                "recordType" to "class", "id" to 76001L, "name" to "کلاس ابری",
                "teacherName" to "آزمون", "description" to "", "term" to "",
                "classDateMillis" to 1L, "isPublished" to false,
                "createdAtMillis" to 1L, "ownerUid" to fixture.uid, "folderId" to null
            )))
            var failed = false
            try { fixture.repository.restoreFromCloud(fixture.uid) }
            catch (_: IllegalStateException) { failed = true }
            assertEquals(true, failed)
            assertEquals("کلاس محلی حساب دیگر", fixture.db.classDao().getById(76001L)?.name)
            assertEquals(2L, Tasks.await(fixture.root.get()).getLong("schemaVersion"))
        } finally { fixture.close() }
    }

    @Test
    fun rejectsCourseIdCollisionWithLocalRecordWithoutChangingLocalRows() = runBlocking {
        val fixture = newSchemaTwoFixture("course-id-collision")
        try {
            fixture.db.classDao().insert(ClassEntity(
                id = 76101L, name = "کلاس محلی", ownerUid = fixture.uid
            ))
            fixture.db.courseDao().insert(CourseEntity(
                id = 76103L, classId = 76101L, name = "درس محلی"
            ))
            seedSchemaTwo(fixture, listOf(
                mapOf(
                    "recordType" to "class", "id" to 76101L, "name" to "کلاس محلی",
                    "teacherName" to "آزمون", "description" to "", "term" to "",
                    "classDateMillis" to 1L, "isPublished" to false,
                    "createdAtMillis" to 1L, "ownerUid" to fixture.uid, "folderId" to null
                ),
                mapOf(
                    "recordType" to "class", "id" to 76102L, "name" to "کلاس ابری",
                    "teacherName" to "آزمون", "description" to "", "term" to "",
                    "classDateMillis" to 2L, "isPublished" to false,
                    "createdAtMillis" to 2L, "ownerUid" to fixture.uid, "folderId" to null
                ),
                mapOf(
                    "recordType" to "course", "id" to 76103L, "classId" to 76102L,
                    "name" to "درس ابری", "teacherName" to "آزمون",
                    "description" to "", "createdAtMillis" to 3L
                )
            ))
            var failed = false
            try { fixture.repository.restoreFromCloud(fixture.uid) }
            catch (_: IllegalStateException) { failed = true }
            assertEquals(true, failed)
            assertEquals("درس محلی", fixture.db.courseDao().getById(76103L)?.name)
            assertEquals(null, fixture.db.classDao().getById(76102L))
            assertEquals(2L, Tasks.await(fixture.root.get()).getLong("schemaVersion"))
        } finally { fixture.close() }
    }

    @Test
    fun rejectsLectureIdCollisionWithLocalRecordWithoutChangingLocalRows() = runBlocking {
        val fixture = newSchemaTwoFixture("lecture-id-collision")
        try {
            fixture.db.classDao().insert(ClassEntity(
                id = 76201L, name = "کلاس محلی", ownerUid = fixture.uid
            ))
            fixture.db.courseDao().insert(CourseEntity(
                id = 76202L, classId = 76201L, name = "درس محلی"
            ))
            fixture.db.lectureDao().insertLecture(LectureEntity(
                id = 76203L, title = "جلسه محلی", courseName = "درس محلی",
                professorName = "آزمون", classId = 76201L, courseId = 76202L
            ))
            seedSchemaTwo(fixture, listOf(
                mapOf(
                    "recordType" to "class", "id" to 76201L, "name" to "کلاس محلی",
                    "teacherName" to "آزمون", "description" to "", "term" to "",
                    "classDateMillis" to 1L, "isPublished" to false,
                    "createdAtMillis" to 1L, "ownerUid" to fixture.uid, "folderId" to null
                ),
                mapOf(
                    "recordType" to "class", "id" to 76204L, "name" to "کلاس ابری",
                    "teacherName" to "آزمون", "description" to "", "term" to "",
                    "classDateMillis" to 2L, "isPublished" to false,
                    "createdAtMillis" to 2L, "ownerUid" to fixture.uid, "folderId" to null
                ),
                mapOf(
                    "recordType" to "course", "id" to 76202L, "classId" to 76201L,
                    "name" to "درس محلی", "teacherName" to "آزمون",
                    "description" to "", "createdAtMillis" to 3L
                ),
                mapOf(
                    "recordType" to "lecture", "id" to 76203L, "title" to "جلسه ابری",
                    "courseName" to "درس محلی", "professorName" to "آزمون",
                    "classId" to 76204L, "courseId" to null, "dateMillis" to 4L,
                    "transcript" to "", "originalTranscript" to "", "tags" to ""
                )
            ))
            var failed = false
            try { fixture.repository.restoreFromCloud(fixture.uid) }
            catch (_: IllegalStateException) { failed = true }
            assertEquals(true, failed)
            assertEquals("جلسه محلی", fixture.db.lectureDao().getLectureById(76203L)?.title)
            assertEquals(null, fixture.db.classDao().getById(76204L))
            assertEquals(2L, Tasks.await(fixture.root.get()).getLong("schemaVersion"))
        } finally { fixture.close() }
    }

    @Test
    fun rejectsFolderIdCollisionWithLocalRecordWithoutChangingLocalRows() = runBlocking {
        val fixture = newSchemaTwoFixture("folder-id-collision")
        try {
            fixture.db.teacherFolderDao().insert(TeacherFolderEntity(
                id = 76301L, ownerUid = fixture.uid, name = "پوشه محلی"
            ))
            seedSchemaTwo(fixture, emptyList(), listOf(mapOf(
                "id" to 76301L, "ownerUid" to fixture.uid, "name" to "پوشه ابری",
                "parentFolderId" to null, "createdAtMillis" to 1L
            )))
            var failed = false
            try { fixture.repository.restoreFromCloud(fixture.uid) }
            catch (_: IllegalStateException) { failed = true }
            assertEquals(true, failed)
            assertEquals("پوشه محلی", fixture.db.teacherFolderDao().getById(76301L)?.name)
            assertEquals(2L, Tasks.await(fixture.root.get()).getLong("schemaVersion"))
        } finally { fixture.close() }
    }

}
