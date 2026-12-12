package com.example.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.local.AppDatabase
import com.example.data.local.ClassEntity
import com.example.data.local.LectureEntity
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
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
                repeat(90_000) { append("متن فارسی آزمون بازیابی جلسه؛ ") }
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
}
