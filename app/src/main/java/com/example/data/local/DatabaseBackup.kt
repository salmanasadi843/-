package com.example.data.local

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Portable JSON backup for all textual lesson data.
 * Audio binaries are deliberately excluded; audioUrl is retained.
 */
object DatabaseBackup {
    fun export(context: Context, uri: Uri) {
        val db = AppDatabase.getDatabase(context)
        val lectures = kotlinx.coroutines.runBlocking { db.lectureDao().getAllForBackup() }
        val classes = kotlinx.coroutines.runBlocking { db.classDao().getAllForBackup() }
        val courses = kotlinx.coroutines.runBlocking { db.courseDao().getAllForBackup() }
        val folders = kotlinx.coroutines.runBlocking {
            db.teacherFolderDao().observeFoldersForBackup()
        }

        val root = JSONObject()
            .put("format", "darsyar-backup")
            .put("version", 2)
            .put("createdAt", System.currentTimeMillis())
            .put("lectures", JSONArray().apply { lectures.forEach { put(it.toJson()) } })
            .put("classes", JSONArray().apply { classes.forEach { put(it.toJson()) } })
            .put("courses", JSONArray().apply { courses.forEach { put(it.toJson()) } })
            .put("folders", JSONArray().apply { folders.forEach { put(it.toJson()) } })

        context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
            it.write(root.toString(2))
        } ?: error("فایل پشتیبان برای نوشتن باز نشد.")
    }

    fun import(context: Context, uri: Uri): String {
        val text = context.contentResolver.openInputStream(uri)?.use { input ->
            BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
        } ?: error("فایل پشتیبان خوانده نشد.")
        val root = JSONObject(text)
        require(root.optString("format") == "darsyar-backup") { "این فایل، پشتیبان معتبر درس‌یار نیست." }
        val backupVersion = root.optInt("version")
        require(backupVersion in 1..2) { "نسخه فایل پشتیبان پشتیبانی نمی‌شود." }
        PortableBackupShape.validate(
            version = backupVersion,
            hasClasses = root.optJSONArray("classes") != null,
            hasCourses = root.optJSONArray("courses") != null,
            hasLectures = root.optJSONArray("lectures") != null,
            hasFolders = root.optJSONArray("folders") != null
        )

        val lectures = root.optJSONArray("lectures").toEntitiesTyped { it.toLecture() }
        val classes = root.optJSONArray("classes").toEntitiesTyped { it.toClassEntity() }
        val courses = root.optJSONArray("courses").toEntitiesTyped { it.toCourse() }
        val folders = root.optJSONArray("folders").toEntitiesTyped { it.toFolder() }
        PortableBackupValidator.validate(classes, courses, lectures, folders)
        val db = AppDatabase.getDatabase(context)
        val inserted = kotlinx.coroutines.runBlocking {
            db.withTransaction {
            require(folders.groupBy { Triple(it.ownerUid, it.parentFolderId, it.name) }
                .values.all { it.size == 1 }) {
                "فایل پشتیبان شامل پوشه‌های هم‌نام در یک مسیر است؛ بازیابی متوقف شد."
            }
            val existingFolders = db.teacherFolderDao().observeFoldersForBackup()
            folders.forEach { incoming ->
                val samePath = existingFolders.filter {
                    it.ownerUid == incoming.ownerUid &&
                        it.parentFolderId == incoming.parentFolderId &&
                        it.name == incoming.name
                }
                require(samePath.all { it.id == incoming.id }) {
                    "در گوشی پوشه‌ای با همین نام و مسیر اما شناسه‌ای متفاوت وجود دارد؛ بازیابی متوقف شد."
                }
                val sameId = existingFolders.firstOrNull { it.id == incoming.id }
                require(sameId == null || (
                    sameId.ownerUid == incoming.ownerUid &&
                        sameId.name == incoming.name &&
                        sameId.parentFolderId == incoming.parentFolderId
                )) {
                    "شناسهٔ یکی از پوشه‌های پشتیبان در گوشی به مسیر دیگری تعلق دارد؛ بازیابی متوقف شد."
                }
            }
            classes.forEach { incoming ->
                val existing = db.classDao().getById(incoming.id)
                require(existing == null || (
                    existing.ownerUid == incoming.ownerUid && existing.folderId == incoming.folderId
                )) {
                    "شناسهٔ یکی از کلاس‌های پشتیبان در گوشی متعلق به مالک یا پوشهٔ دیگری است؛ بازیابی متوقف شد."
                }
            }
            courses.forEach { incoming ->
                val existing = db.courseDao().getById(incoming.id)
                require(existing == null || existing.classId == incoming.classId) {
                    "شناسهٔ یکی از درس‌های پشتیبان در گوشی به کلاس دیگری تعلق دارد؛ بازیابی متوقف شد."
                }
            }
            lectures.forEach { incoming ->
                val existing = db.lectureDao().getLectureById(incoming.id)
                require(existing == null || (
                    existing.classId == incoming.classId && existing.courseId == incoming.courseId
                )) {
                    "شناسهٔ یکی از جلسات پشتیبان در گوشی به کلاس یا درس دیگری تعلق دارد؛ بازیابی متوقف شد."
                }
            }
                // Additive restore: existing local rows are never cleared or replaced.
                val folderResults = db.teacherFolderDao().insertMissingFromBackup(folders)
                val classResults = db.classDao().insertMissingFromBackup(classes)
                val courseResults = db.courseDao().insertMissingFromBackup(courses)
                val lectureResults = db.lectureDao().insertMissingFromBackup(lectures)
                listOf(folderResults.count { it != -1L }, classResults.count { it != -1L }, courseResults.count { it != -1L }, lectureResults.count { it != -1L })
            }
        }
        return "بازیابی افزایشی انجام شد؛ اطلاعات قبلی پاک یا جایگزین نشد. افزوده‌شده: ${inserted[3]} جلسه، ${inserted[1]} کلاس، ${inserted[2]} درس و ${inserted[0]} پوشه. موارد دارای شناسه تکراری نادیده گرفته شدند."
    }

    private fun JSONArray?.toEntities(convert: (JSONObject) -> Any): List<Any> {
        if (this == null) return emptyList()
        return (0 until length()).map { convert(getJSONObject(it)) }
    }

    private inline fun <reified T> JSONArray?.toEntitiesTyped(convert: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        return (0 until length()).map { convert(getJSONObject(it)) }
    }

    private fun LectureEntity.toJson() = JSONObject()
        .put("id", id).put("title", title).put("courseName", courseName)
        .put("professorName", professorName).put("classId", classId ?: JSONObject.NULL)
        .put("courseId", courseId ?: JSONObject.NULL).put("dateMillis", dateMillis)
        .put("audioUrl", audioUrl ?: JSONObject.NULL).put("audioDurationMs", audioDurationMs)
        .put("transcript", transcript).put("originalTranscript", originalTranscript).put("aiSummary", aiSummary ?: JSONObject.NULL)
        .put("aiKeyPoints", aiKeyPoints ?: JSONObject.NULL).put("aiQuizJson", aiQuizJson ?: JSONObject.NULL)
        .put("tags", tags).put("isFavorite", isFavorite).put("isPublished", isPublished).put("lastEditedMillis", lastEditedMillis).put("sortOrder", sortOrder)

    private fun JSONObject.toLecture() = LectureEntity(
        id = optLong("id"), title = getString("title"), courseName = optString("courseName"),
        professorName = optString("professorName"), classId = optNullableLong("classId"),
        courseId = optNullableLong("courseId"), dateMillis = optLong("dateMillis"),
        audioFilePath = null, audioUrl = optNullableString("audioUrl"),
        audioDurationMs = optLong("audioDurationMs"), transcript = optString("transcript"),
        originalTranscript = optString("originalTranscript", optString("transcript")),
        aiSummary = optNullableString("aiSummary"), aiKeyPoints = optNullableString("aiKeyPoints"),
        aiQuizJson = optNullableString("aiQuizJson"), tags = optString("tags"),
        isFavorite = optBoolean("isFavorite"), isPublished = optBoolean("isPublished", true), lastEditedMillis = optLong("lastEditedMillis", System.currentTimeMillis()),
        sortOrder = optInt("sortOrder", 0)
    )

    private fun ClassEntity.toJson() = JSONObject()
        .put("id", id).put("name", name).put("teacherName", teacherName)
        .put("description", description).put("term", term)
        .put("classDateMillis", classDateMillis).put("isPublished", isPublished).put("createdAtMillis", createdAtMillis)
        .put("ownerUid", ownerUid).put("folderId", folderId ?: JSONObject.NULL)

    private fun JSONObject.toClassEntity() = ClassEntity(
        id = optLong("id"), name = getString("name"), teacherName = optString("teacherName"),
        description = optString("description"), term = optString("term"),
        classDateMillis = optLong("classDateMillis"), isPublished = optBoolean("isPublished", true),
        createdAtMillis = optLong("createdAtMillis"), ownerUid = optString("ownerUid"),
        folderId = optNullableLong("folderId")
    )

    private fun CourseEntity.toJson() = JSONObject()
        .put("id", id).put("classId", classId).put("name", name)
        .put("teacherName", teacherName).put("description", description)
        .put("createdAtMillis", createdAtMillis)

    private fun JSONObject.toCourse() = CourseEntity(
        id = optLong("id"), classId = optLong("classId"), name = getString("name"),
        teacherName = optString("teacherName"), description = optString("description"),
        createdAtMillis = optLong("createdAtMillis")
    )

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key) || !has(key)) null else optString(key)

    private fun TeacherFolderEntity.toJson() = JSONObject()
        .put("id", id).put("ownerUid", ownerUid).put("name", name)
        .put("parentFolderId", parentFolderId ?: JSONObject.NULL).put("createdAtMillis", createdAtMillis)

    private fun JSONObject.toFolder() = TeacherFolderEntity(
        id = optLong("id"), ownerUid = optString("ownerUid"), name = optString("name"),
        parentFolderId = optNullableLong("parentFolderId"), createdAtMillis = optLong("createdAtMillis")
    )

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (isNull(key) || !has(key)) null else optLong(key)
}
