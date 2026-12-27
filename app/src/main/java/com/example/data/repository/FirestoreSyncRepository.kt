package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.AppDatabase
import com.example.data.local.ClassDao
import com.example.data.local.ClassEntity
import com.example.data.local.CourseDao
import com.example.data.local.CourseEntity
import com.example.data.local.LectureDao
import com.example.data.local.LectureEntity
import com.example.data.local.TeacherFolderDao
import com.example.data.local.TeacherFolderEntity
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import org.json.JSONObject
import java.util.UUID
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Private cloud backup for one authenticated teacher.
 *
 * Version 1 used one large document with three arrays. Version 2 stores one
 * class/course/lecture per document to avoid Firestore's 1 MiB document limit.
 * The root document is updated last, so an interrupted migration still leaves
 * the previous version-1 snapshot available for recovery.
 */
class FirestoreSyncRepository(
    private val lectureDao: LectureDao,
    private val classDao: ClassDao,
    private val courseDao: CourseDao,
    private val database: AppDatabase,
    private val teacherFolderDao: TeacherFolderDao? = null,
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    private companion object {
        const val SCHEMA_VERSION = 4L
        const val PREVIOUS_SCHEMA_VERSION = 3L
        const val SCHEMA_TWO_VERSION = 2L
        const val LEGACY_SCHEMA_VERSION = 1L
        const val TEACHER_DATA = "teacher_data"
        const val SHARED_MATERIALS = "shared_materials"
        const val RECORDS = "records"
    }

    suspend fun restoreFromCloud(uid: String): Boolean {
        val root = firestore.collection(TEACHER_DATA).document(uid)
        val snapshot = root.get().awaitResult()
        if (!snapshot.exists()) return false

        return when (snapshot.getLong("schemaVersion")) {
            LEGACY_SCHEMA_VERSION -> {
                // Validate and restore the old snapshot before migrating it.
                restoreSnapshot(snapshot, requireAllCollections = true, privateOwnerUid = uid)
                uploadSnapshot(uid)
                true
            }
            SCHEMA_VERSION -> {
                restoreRecordDocuments(uid, requireManifest = true, chunkedManifest = true)
                true
            }
            PREVIOUS_SCHEMA_VERSION -> {
                restoreRecordDocuments(uid, requireManifest = true)
                true
            }
            SCHEMA_TWO_VERSION -> {
                restoreRecordDocuments(uid, requireManifest = false)
                true
            }
            else -> throw IllegalStateException(
                "نسخه پشتیبان ابری قابل‌شناسایی نیست؛ برای جلوگیری از حذف اطلاعات، بازیابی متوقف شد."
            )
        }
    }

    /**
     * Older shared documents are read-only fallback sources. They are imported
     * only if they contain all three expected arrays, then migrated privately.
     */
    suspend fun restoreLegacySharedMaterials(uid: String): Boolean {
        val snapshot = firestore.collection(SHARED_MATERIALS).document(uid).get().awaitResult()
        if (!snapshot.exists()) return false
        LegacyBackupShape.validate(snapshot.data)

        // If a legacy document exists but cannot be restored, propagate the error.
        // The caller must not create a new private snapshot over an unreadable backup.
        restoreSnapshot(snapshot, requireAllCollections = true, privateOwnerUid = null)
        return true
    }

    suspend fun uploadSnapshot(uid: String) {
        // Shared published records are imported with negative IDs. They belong to
        // their original teachers and must never enter this account's private backup.
        val allPositiveClasses = classDao.getAllForBackup().filter { it.id > 0L }
        check(allPositiveClasses.none { it.ownerUid.isBlank() }) {
            "چند کلاس هنوز مالک مشخصی ندارند؛ برای جلوگیری از انتساب اشتباه، پشتیبان‌گیری خصوصی متوقف شد و اطلاعات محلی حفظ شد."
        }
        val classes = allPositiveClasses.filter { it.ownerUid == uid }
        val ownedClassIds = classes.map { it.id }.toSet()
        val courses = courseDao.getAllForBackup().filter {
            it.id > 0L && it.classId in ownedClassIds
        }
        val lectures = lectureDao.getAllForBackup()
            .filter { it.id > 0L && it.classId in ownedClassIds }

        val root = firestore.collection(TEACHER_DATA).document(uid)
        val records = root.collection(RECORDS)
        val snapshotId = UUID.randomUUID().toString()
        val classIds = classes.map { it.id }.toSet()
        val courseById = courses.associateBy { it.id }
        check(courses.all { it.classId in classIds }) {
            "ارتباط یکی از درس‌ها با کلاس مالک معتبر نیست؛ پشتیبان ابری تغییر نکرد."
        }
        check(lectures.all { lecture ->
            val classId = lecture.classId
            classId != null && classId in classIds &&
                (lecture.courseId == null || courseById[lecture.courseId]?.classId == classId)
        }) {
            "ارتباط یکی از جلسات با کلاس یا درس معتبر نیست؛ پشتیبان ابری تغییر نکرد."
        }

        // Keep folder metadata as individual records too; the root manifest stays small.
        val folderRows = teacherFolderDao?.observeFoldersForBackup()?.filter { it.ownerUid == uid }.orEmpty()
        val folderIds = folderRows.map { it.id }.toSet()
        check(folderRows.all { it.id > 0L } && folderIds.size == folderRows.size &&
            folderRows.all { it.parentFolderId == null || it.parentFolderId in folderIds } &&
            classes.all { it.folderId == null || it.folderId in folderIds }
        ) {
            "ساختار پوشه‌ها یا ارتباط کلاس‌ها با پوشه‌ها معتبر نیست؛ پشتیبان ابری تغییر نکرد."
        }

        // Every generation gets immutable document IDs. An interrupted upload can
        // never overwrite the generation still referenced by the root manifest.
        val desired = linkedMapOf<String, Map<String, Any?>>()
        classes.forEach {
            desired["${snapshotId}__class_${it.id}"] = mapOf("recordType" to "class") + it.toCloudMap()
        }
        courses.forEach {
            desired["${snapshotId}__course_${it.id}"] = mapOf("recordType" to "course") + it.toCloudMap()
        }
        lectures.forEach { lecture ->
            val lectureData = lecture.toCloudMap().toMutableMap()
            val externalTextFields = linkedMapOf<String, Int>()
            fun lectureDocumentBytes(): Int = JSONObject(
                mapOf("recordType" to "lecture") + lectureData + ("snapshotId" to snapshotId)
            ).toString().toByteArray(Charsets.UTF_8).size

            // Externalize the largest text fields only when needed, keeping the
            // parent lecture comfortably below Firestore's 1 MiB document ceiling.
            val textCandidates = LectureTextChunks.allowedFields.mapNotNull { field ->
                (lectureData[field] as? String)?.takeIf { it.isNotEmpty() }?.let { value ->
                    field to value.toByteArray(Charsets.UTF_8).size
                }
            }.sortedByDescending { it.second }

            for ((field, _) in textCandidates) {
                if (lectureDocumentBytes() <= 600_000) break
                val value = lectureData[field] as? String ?: continue
                val parts = LectureTextChunks.split(lecture.id, field, value)
                externalTextFields[field] = parts.size
                lectureData[field] = ""
                parts.forEach { part ->
                    val chunkId = LectureTextChunks.documentId(
                        snapshotId, lecture.id, field, part.index
                    )
                    desired[chunkId] = mapOf(
                        "recordType" to "lecture_text",
                        "snapshotId" to snapshotId,
                        "lectureId" to part.lectureId,
                        "field" to part.field,
                        "chunkIndex" to part.index,
                        "content" to part.content
                    )
                }
            }
            if (externalTextFields.isNotEmpty()) {
                lectureData["externalTextFields"] = externalTextFields
            }
            desired["${snapshotId}__lecture_${lecture.id}"] =
                mapOf("recordType" to "lecture") + lectureData
        }
        folderRows.forEach {
            desired["${snapshotId}__folder_${it.id}"] = mapOf("recordType" to "folder") + it.toCloudMap()
        }
        val snapshotRecords = desired.mapValues { (_, data) -> data + ("snapshotId" to snapshotId) }
        val manifestChunks = PrivateBackupManifest.chunkRecordIds(snapshotId, snapshotRecords.keys.toList())
        val manifestRecords = manifestChunks.mapIndexed { index, ids ->
            "${snapshotId}__manifest_${index}" to mapOf<String, Any?>(
                "recordType" to "manifest",
                "snapshotId" to snapshotId,
                "chunkIndex" to index,
                "recordIds" to ids
            )
        }.toMap()

        // Preflight every document before writing anything. Firestore's document
        // limit is 1 MiB; keep a safety margin for metadata and serialization overhead.
        (snapshotRecords + manifestRecords).forEach { (id, data) ->
            val bytes = JSONObject(data).toString().toByteArray(Charsets.UTF_8).size
            check(bytes < 850_000) {
                "رکورد $id برای یک سند ابری بیش از حد بزرگ است؛ هیچ تغییری در پشتیبان ابری انجام نشد."
            }
        }

        val rootData = mapOf<String, Any?>(
            "schemaVersion" to SCHEMA_VERSION,
            "ownerUid" to uid,
            "recordCount" to snapshotRecords.size,
            "snapshotId" to snapshotId,
            "manifestChunkCount" to manifestRecords.size,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        val rootBytes = JSONObject(rootData).toString().toByteArray(Charsets.UTF_8).size
        check(rootBytes < 850_000) {
            "اطلاعات پوشه‌ها برای سند اصلی پشتیبان بیش از حد بزرگ است؛ هیچ تغییری در پشتیبان ابری انجام نشد."
        }

        // Non-destructive backup: upsert current records, but never delete cloud-only
        // records automatically. A local omission may be caused by an incomplete restore.
        val writeEntries = (snapshotRecords + manifestRecords).entries.toList()
        FirestoreBatchSizer.chunk(writeEntries, estimatedBytes = { (_, data) ->
            JSONObject(data).toString().toByteArray(Charsets.UTF_8).size
        }).forEach { chunk ->
            val batch = firestore.batch()
            chunk.forEach { (id, data) ->
                batch.set(records.document(id), data)
            }
            batch.commit().awaitResult()
        }

        // Commit the version marker only after all individual records were written.
        root.set(rootData).awaitResult()
    }

    private suspend fun restoreRecordDocuments(
        uid: String,
        requireManifest: Boolean,
        chunkedManifest: Boolean = false
    ) {
        val rootSnapshot = firestore.collection(TEACHER_DATA).document(uid).get().awaitResult()
        val rootOwnerUid = rootSnapshot.getString("ownerUid")
        check(rootOwnerUid == uid) {
            "مالک پشتیبان ابری با حساب فعلی مطابقت ندارد؛ اطلاعات محلی دست‌نخورده باقی ماند."
        }
        val expectedRecordCount = rootSnapshot.getLong("recordCount")
            ?: throw IllegalStateException(
                "تعداد رکوردهای پشتیبان مشخص نیست؛ برای جلوگیری از بازیابی ناقص، اطلاعات محلی دست‌نخورده باقی ماند."
            )
        check(expectedRecordCount >= 0L) {
            "تعداد رکوردهای پشتیبان معتبر نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
        }

        val records = firestore.collection(TEACHER_DATA)
            .document(uid)
            .collection(RECORDS)
        val snapshotId = rootSnapshot.getString("snapshotId")
        // Generation-tagged backups are queried by their manifest ID so older,
        // intentionally retained generations do not inflate every restore read.
        val allDocuments = if (!snapshotId.isNullOrBlank()) {
            records.whereEqualTo("snapshotId", snapshotId).get().awaitResult().documents
        } else {
            // Schema-v2 compatibility has no generation tag and must inspect all
            // documents to reject ambiguous stale-record collections.
            records.get().awaitResult().documents
        }
        if (requireManifest) {
            check(!snapshotId.isNullOrBlank()) {
                "نسل جدید پشتیبان فاقد شناسهٔ نسل است؛ اطلاعات محلی دست‌نخورده باقی ماند."
            }
        }
        val documents = if (chunkedManifest) {
            check(!snapshotId.isNullOrBlank()) {
                "نسل جدید پشتیبان فاقد شناسهٔ نسل است؛ اطلاعات محلی دست‌نخورده باقی ماند."
            }
            val manifestDocs = allDocuments.filter { it.getString("recordType") == "manifest" }
            val recordDocs = allDocuments.filter { it.getString("recordType") != "manifest" }
            val chunkCount = rootSnapshot.getLong("manifestChunkCount")
                ?: throw IllegalStateException("تعداد بخش‌های فهرست پشتیبان مشخص نیست.")
            val chunks = manifestDocs.map { doc ->
                val data = doc.data ?: throw IllegalStateException("یکی از بخش‌های فهرست پشتیبان خالی است.")
                val index = (data["chunkIndex"] as? Number)?.toInt()
                    ?: throw IllegalStateException("شمارهٔ بخش فهرست پشتیبان معتبر نیست.")
                check(doc.id == "${snapshotId}__manifest_${index}") {
                    "شناسهٔ سند فهرست پشتیبان معتبر نیست."
                }
                val rawIds = data["recordIds"] as? List<*>
                    ?: throw IllegalStateException("فهرست شناسه‌های یک بخش پشتیبان ناقص است.")
                PrivateBackupManifest.Chunk(index, rawIds.map {
                    it as? String ?: throw IllegalStateException("شناسه‌ای در فهرست پشتیبان معتبر نیست.")
                })
            }
            val expectedIds = PrivateBackupManifest.validateChunked(
                snapshotId = snapshotId,
                expectedRecordCount = expectedRecordCount,
                expectedManifestChunkCount = chunkCount,
                chunks = chunks,
                actualSnapshotIds = recordDocs.associate { it.id to (it.getString("snapshotId") ?: "") }
            )
            val byId = recordDocs.associateBy { it.id }
            expectedIds.map { id ->
                byId[id] ?: throw IllegalStateException(
                    "رکورد $id از نسل پشتیبان دریافت نشد؛ اطلاعات محلی دست‌نخورده باقی ماند."
                )
            }
        } else if (!snapshotId.isNullOrBlank()) {
            val rawIds = rootSnapshot.get("recordIds") as? List<*>
                ?: throw IllegalStateException(
                    "فهرست شناسه‌های نسل پشتیبان ناقص است؛ اطلاعات محلی دست‌نخورده باقی ماند."
                )
            val expectedIds = rawIds.map {
                it as? String ?: throw IllegalStateException(
                    "شناسه‌ای در فهرست پشتیبان معتبر نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
                )
            }
            PrivateBackupManifest.validate(
                snapshotId = snapshotId,
                expectedRecordCount = expectedRecordCount,
                expectedRecordIds = expectedIds,
                actualSnapshotIds = allDocuments.associate { it.id to (it.getString("snapshotId") ?: "") }
            )
            val byId = allDocuments.associateBy { it.id }
            expectedIds.map { id ->
                byId[id] ?: throw IllegalStateException(
                    "رکورد $id از نسل پشتیبان دریافت نشد؛ اطلاعات محلی دست‌نخورده باقی ماند."
                )
            }
        } else {
            // Compatibility path for schema-v2 backups created before snapshot manifests.
            check(allDocuments.size.toLong() == expectedRecordCount) {
                "تعداد رکوردهای پشتیبان قدیمی با مقدار ثبت‌شده برابر نیست؛ چون نسل دقیق رکوردها قابل تشخیص نیست، اطلاعات محلی دست‌نخورده باقی ماند."
            }
            allDocuments
        }

        val classes = mutableListOf<ClassEntity>()
        val courses = mutableListOf<CourseEntity>()
        val lectures = mutableListOf<LectureEntity>()
        val rawFolders = if (chunkedManifest) emptyList<Any?>() else rootSnapshot.get("folders") as? List<*>
            ?: if (!snapshotId.isNullOrBlank()) {
                throw IllegalStateException(
                    "فهرست پوشه‌های این نسل پشتیبان موجود نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
                )
            } else emptyList<Any?>()
        val folders = rawFolders.map { value ->
            (value as? Map<*, *>)?.asStringMap()?.toFolderEntity()
                ?: throw IllegalStateException(
                    "ساختار یکی از پوشه‌های پشتیبان معتبر نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
                )
        }.toMutableList()

        // Schema 4 may externalize long lecture text into independently bounded
        // records. Validate the complete reference/chunk set before any Room write.
        val restoredLectureText = if (chunkedManifest) {
            val references = documents
                .filter { it.getString("recordType") == "lecture" }
                .associate { lectureDoc ->
                    val data = lectureDoc.data
                        ?: throw IllegalStateException("یکی از رکوردهای جلسه خالی است.")
                    val lectureId = (data["id"] as? Number)?.toLong()
                        ?: throw IllegalStateException("شناسه جلسه برای متن چندبخشی معتبر نیست.")
                    val rawReferences = data["externalTextFields"] as? Map<*, *> ?: emptyMap<Any, Any>()
                    val fieldCounts = rawReferences.entries.associate { (rawField, rawCount) ->
                        val field = rawField as? String
                            ?: throw IllegalStateException("نام فیلد متن چندبخشی معتبر نیست.")
                        val count = (rawCount as? Number)?.toInt()
                            ?: throw IllegalStateException("تعداد بخش‌های متن جلسه معتبر نیست.")
                        field to count
                    }
                    lectureId to fieldCounts
                }
            val textChunks = documents
                .filter { it.getString("recordType") == "lecture_text" }
                .map { chunkDoc ->
                    val data = chunkDoc.data
                        ?: throw IllegalStateException("یکی از بخش‌های متن جلسه خالی است.")
                    val lectureId = (data["lectureId"] as? Number)?.toLong()
                        ?: throw IllegalStateException("شناسه جلسه در بخش متن معتبر نیست.")
                    val field = data["field"] as? String
                        ?: throw IllegalStateException("نام فیلد در بخش متن معتبر نیست.")
                    val index = (data["chunkIndex"] as? Number)?.toInt()
                        ?: throw IllegalStateException("شماره بخش متن جلسه معتبر نیست.")
                    check(chunkDoc.id == LectureTextChunks.documentId(snapshotId!!, lectureId, field, index)) {
                        "شناسه سند بخش متن جلسه با محتوای آن تطبیق ندارد."
                    }
                    val content = data["content"] as? String
                        ?: throw IllegalStateException("محتوای بخش متن جلسه معتبر نیست.")
                    LectureTextChunks.Chunk(lectureId, field, index, content)
                }
            LectureTextChunks.validateAndAssemble(snapshotId!!, references, textChunks)
        } else emptyMap()

        documents.filter { it.getString("recordType") != "lecture_text" }.forEach { document ->
            val data = document.data ?: throw IllegalStateException(
                "یکی از رکوردهای پشتیبان ابری خالی است؛ اطلاعات محلی دست‌نخورده باقی ماند."
            )
            when (data["recordType"] as? String) {
                "class" -> {
                    val entity = data.toClassEntity()
                    val expectedDocumentId = if (snapshotId.isNullOrBlank()) {
                        "class_${entity.id}"
                    } else "${snapshotId}__class_${entity.id}"
                    check(document.id == expectedDocumentId) {
                        "شناسه سند کلاس با محتوای آن تطبیق ندارد؛ اطلاعات محلی دست‌نخورده باقی ماند."
                    }
                    classes += entity
                }
                "course" -> {
                    val entity = data.toCourseEntity()
                    val expectedDocumentId = if (snapshotId.isNullOrBlank()) {
                        "course_${entity.id}"
                    } else "${snapshotId}__course_${entity.id}"
                    check(document.id == expectedDocumentId) {
                        "شناسه سند درس با محتوای آن تطبیق ندارد؛ اطلاعات محلی دست‌نخورده باقی ماند."
                    }
                    courses += entity
                }
                "lecture" -> {
                    val lectureId = (data["id"] as? Number)?.toLong()
                        ?: throw IllegalStateException("شناسه جلسه در پشتیبان معتبر نیست.")
                    val restoredData = if (chunkedManifest) {
                        data.toMutableMap().apply {
                            restoredLectureText.filterKeys { it.first == lectureId }.forEach { (key, value) ->
                                this[key.second] = value
                            }
                            remove("externalTextFields")
                        }
                    } else data
                    val entity = restoredData.toLectureEntity()
                    val expectedDocumentId = if (snapshotId.isNullOrBlank()) {
                        "lecture_${entity.id}"
                    } else "${snapshotId}__lecture_${entity.id}"
                    check(document.id == expectedDocumentId) {
                        "شناسه سند جلسه با محتوای آن تطبیق ندارد؛ اطلاعات محلی دست‌نخورده باقی ماند."
                    }
                    lectures += entity
                }
                "folder" -> {
                    val entity = data.toFolderEntity()
                    check(document.id == "${snapshotId}__folder_${entity.id}") {
                        "شناسه سند پوشه با محتوای آن تطبیق ندارد؛ اطلاعات محلی دست‌نخورده باقی ماند."
                    }
                    folders += entity
                }
                else -> throw IllegalStateException(
                    "نوع یکی از رکوردهای پشتیبان ابری معتبر نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
                )
            }
        }
        validateAndMergeLocalData(classes, courses, lectures, privateOwnerUid = uid, folders = folders)
    }

    private suspend fun restoreSnapshot(
        snapshot: DocumentSnapshot,
        requireAllCollections: Boolean,
        privateOwnerUid: String?
    ) {
        if (privateOwnerUid != null) {
            check(snapshot.getString("ownerUid") == privateOwnerUid) {
                "مالک پشتیبان ابری با حساب فعلی مطابقت ندارد؛ اطلاعات محلی دست‌نخورده باقی ماند."
            }
        }
        val rawClasses = snapshot.get("classes") as? List<*>
        val rawCourses = snapshot.get("courses") as? List<*>
        val rawLectures = snapshot.get("lectures") as? List<*>

        if (requireAllCollections &&
            (rawClasses == null || rawCourses == null || rawLectures == null)
        ) {
            throw IllegalStateException(
                "ساختار اطلاعات ابری کامل نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
            )
        }

        val classes = rawClasses.orEmpty().map {
            (it as? Map<*, *>)?.asStringMap()?.toClassEntity()
                ?: throw IllegalStateException("رکورد کلاس در پشتیبان ابری معتبر نیست.")
        }
        val courses = rawCourses.orEmpty().map {
            (it as? Map<*, *>)?.asStringMap()?.toCourseEntity()
                ?: throw IllegalStateException("رکورد درس در پشتیبان ابری معتبر نیست.")
        }
        val lectures = rawLectures.orEmpty().map {
            (it as? Map<*, *>)?.asStringMap()?.toLectureEntity()
                ?: throw IllegalStateException("رکورد جلسه در پشتیبان ابری معتبر نیست.")
        }
        validateAndMergeLocalData(classes, courses, lectures, privateOwnerUid = privateOwnerUid)
    }

    private suspend fun validateAndMergeLocalData(
        incomingClasses: List<ClassEntity>,
        courses: List<CourseEntity>,
        lectures: List<LectureEntity>,
        privateOwnerUid: String?,
        folders: List<TeacherFolderEntity> = emptyList()
    ) {
        // Validate and insert under one SQLite transaction to prevent a local-write race.
        database.withTransaction {
        val classes = incomingClasses.map { item ->
            if (privateOwnerUid == null) item
            else {
                check(item.ownerUid == privateOwnerUid) {
                    "مالک یکی از کلاس‌های پشتیبان مشخص نیست یا با حساب فعلی مطابقت ندارد؛ اطلاعات محلی دست‌نخورده باقی ماند."
                }
                item
            }
        }

        check(classes.all { it.id > 0L } && courses.all { it.id > 0L } && lectures.all { it.id > 0L }) {
            "شناسه یکی از رکوردهای پشتیبان ابری معتبر نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
        }
        check(classes.map { it.id }.distinct().size == classes.size &&
            courses.map { it.id }.distinct().size == courses.size &&
            lectures.map { it.id }.distinct().size == lectures.size
        ) {
            "پشتیبان ابری دارای شناسه تکراری است؛ اطلاعات محلی دست‌نخورده باقی ماند."
        }

        val classById = classes.associateBy { it.id }
        val courseById = courses.associateBy { it.id }
        check(courses.all { it.classId in classById }) {
            "یکی از درس‌ها به کلاس موجود در پشتیبان متصل نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
        }
        check(lectures.all { lecture ->
            val classId = lecture.classId
            classId != null && classId in classById &&
                (lecture.courseId == null ||
                    courseById[lecture.courseId]?.classId == classId)
        }) {
            "ارتباط یکی از جلسات با کلاس یا درس معتبر نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
        }

        if (folders.isNotEmpty()) {
            check(privateOwnerUid != null) {
                "پوشه‌های پشتیبان فقط در بازیابی خصوصی قابل واردکردن هستند."
            }
            check(folders.all { it.id > 0L && it.ownerUid == privateOwnerUid } &&
                folders.map { it.id }.distinct().size == folders.size
            ) {
                "مالکیت یا شناسهٔ یکی از پوشه‌های پشتیبان معتبر نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
            }
            val folderIds = folders.map { it.id }.toSet()
            check(folders.groupBy { Triple(it.ownerUid, it.parentFolderId, it.name) }
                .values.all { it.size == 1 }) {
                "پشتیبان ابری شامل پوشه‌های هم‌نام در یک مسیر است؛ اطلاعات محلی دست‌نخورده باقی ماند."
            }
            check(folders.all {
                it.name.isNotBlank() &&
                    it.parentFolderId != it.id &&
                    (it.parentFolderId == null || it.parentFolderId in folderIds)
            }) {
                "نام یا ارتباط والد یکی از پوشه‌های پشتیبان معتبر نیست؛ اطلاعات محلی دست‌نخورده باقی ماند."
            }
            val folderById = folders.associateBy { it.id }
            folders.forEach { start ->
                val visited = mutableSetOf<Long>()
                var cursor: Long? = start.id
                while (cursor != null) {
                    check(visited.add(cursor)) {
                        "ساختار پوشه‌های پشتیبان دارای چرخه است؛ اطلاعات محلی دست‌نخورده باقی ماند."
                    }
                    cursor = folderById[cursor]?.parentFolderId
                }
            }
        }
        if (privateOwnerUid != null) {
            val folderIds = folders.map { it.id }.toSet()
            check(classes.all { it.folderId == null || it.folderId in folderIds }) {
                "یکی از کلاس‌ها به پوشهٔ ناموجود یا مالک نامشخص متصل است؛ اطلاعات محلی دست‌نخورده باقی ماند."
            }
            folders.forEach { incoming ->
                val samePath = teacherFolderDao?.findByOwnerParentAndName(
                    incoming.ownerUid, incoming.parentFolderId, incoming.name
                ).orEmpty()
                check(samePath.size <= 1 && samePath.all { it.id == incoming.id }) {
                    "در گوشی پوشه‌ای با همین نام و مسیر اما شناسه‌ای متفاوت وجود دارد؛ برای جلوگیری از اتصال اشتباه کلاس‌ها، بازیابی متوقف شد."
                }
                val existing = teacherFolderDao?.getById(incoming.id)
                if (existing != null) {
                    check(existing.ownerUid == privateOwnerUid) {
                        "شناسهٔ یکی از پوشه‌ها در گوشی متعلق به حساب دیگری است؛ بازیابی متوقف شد."
                    }
                    check(
                        existing.name == incoming.name &&
                            existing.parentFolderId == incoming.parentFolderId
                    ) {
                        "شناسهٔ یکی از پوشه‌ها در گوشی به پوشه‌ای با نام یا والد متفاوت تعلق دارد؛ برای جلوگیری از اتصال اشتباه کلاس‌ها، بازیابی متوقف شد."
                    }
                }
            }
        }

        // Detect cross-owner and relationship collisions before any local write.
        classes.forEach { incoming ->
            val existing = classDao.getById(incoming.id)
            if (existing != null && privateOwnerUid != null) {
                check(existing.ownerUid == privateOwnerUid) {
                    "شناسهٔ یکی از کلاس‌ها در گوشی متعلق به حساب دیگری است؛ بازیابی متوقف شد."
                }
            }
        }
        courses.forEach { incoming ->
            val existing = courseDao.getById(incoming.id)
            if (existing != null) {
                check(existing.classId == incoming.classId) {
                    "شناسهٔ یکی از درس‌ها در گوشی به کلاس دیگری تعلق دارد؛ بازیابی متوقف شد."
                }
            }
        }
        lectures.forEach { incoming ->
            val existing = lectureDao.getLectureById(incoming.id)
            if (existing != null) {
                check(existing.classId == incoming.classId && existing.courseId == incoming.courseId) {
                    "شناسهٔ یکی از جلسات در گوشی به کلاس یا درس دیگری تعلق دارد؛ بازیابی متوقف شد."
                }
            }
        }

        // All validation and additive inserts share the same transaction.
        if (classes.isNotEmpty()) classDao.insertMissingFromBackup(classes)
        if (courses.isNotEmpty()) courseDao.insertMissingFromBackup(courses)
        if (lectures.isNotEmpty()) lectureDao.insertMissingFromBackup(lectures)
        if (folders.isNotEmpty()) teacherFolderDao?.insertMissingFromBackup(folders)
        }
    }

    private fun ClassEntity.toCloudMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "teacherName" to teacherName,
        "description" to description,
        "term" to term,
        "classDateMillis" to classDateMillis,
        "isPublished" to isPublished,
        "createdAtMillis" to createdAtMillis,
        "ownerUid" to ownerUid,
        "folderId" to folderId
    )

    private fun CourseEntity.toCloudMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "classId" to classId,
        "name" to name,
        "teacherName" to teacherName,
        "description" to description,
        "createdAtMillis" to createdAtMillis
    )

    private fun LectureEntity.toCloudMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "title" to title,
        "courseName" to courseName,
        "professorName" to professorName,
        "classId" to classId,
        "courseId" to courseId,
        "dateMillis" to dateMillis,
        "audioUrl" to audioUrl,
        "audioDurationMs" to audioDurationMs,
        "transcript" to transcript,
        "originalTranscript" to originalTranscript,
        "aiSummary" to aiSummary,
        "aiKeyPoints" to aiKeyPoints,
        "aiQuizJson" to aiQuizJson,
        "tags" to tags,
        "isFavorite" to isFavorite,
        "isPublished" to isPublished,
        "lastEditedMillis" to lastEditedMillis,
        "sortOrder" to sortOrder
    )

    private fun Map<String, Any?>.toClassEntity() = ClassEntity(
        id = number("id"),
        name = text("name"),
        teacherName = text("teacherName"),
        description = text("description"),
        term = text("term"),
        classDateMillis = number("classDateMillis", System.currentTimeMillis()),
        isPublished = this["isPublished"] as? Boolean ?: false,
        createdAtMillis = number("createdAtMillis", System.currentTimeMillis()),
        ownerUid = text("ownerUid"),
        folderId = nullableNumber("folderId")
    )

    private fun Map<String, Any?>.toCourseEntity() = CourseEntity(
        id = number("id"),
        classId = number("classId"),
        name = text("name"),
        teacherName = text("teacherName"),
        description = text("description"),
        createdAtMillis = number("createdAtMillis", System.currentTimeMillis())
    )

    private fun Map<String, Any?>.toLectureEntity() = LectureEntity(
        id = number("id"),
        title = text("title"),
        courseName = text("courseName"),
        professorName = text("professorName"),
        classId = nullableNumber("classId"),
        courseId = nullableNumber("courseId"),
        dateMillis = number("dateMillis", System.currentTimeMillis()),
        audioFilePath = null,
        audioUrl = nullableText("audioUrl"),
        audioDurationMs = number("audioDurationMs"),
        transcript = text("transcript"),
        originalTranscript = text("originalTranscript").ifBlank { text("transcript") },
        aiSummary = nullableText("aiSummary"),
        aiKeyPoints = nullableText("aiKeyPoints"),
        aiQuizJson = nullableText("aiQuizJson"),
        tags = text("tags"),
        isFavorite = this["isFavorite"] as? Boolean ?: false,
        isPublished = this["isPublished"] as? Boolean ?: false,
        lastEditedMillis = number("lastEditedMillis", System.currentTimeMillis()),
        sortOrder = number("sortOrder").toInt()
    )

    private fun TeacherFolderEntity.toCloudMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "ownerUid" to ownerUid,
        "name" to name,
        "parentFolderId" to parentFolderId,
        "createdAtMillis" to createdAtMillis
    )

    private fun Map<String, Any?>.toFolderEntity() = TeacherFolderEntity(
        id = number("id"),
        ownerUid = text("ownerUid"),
        name = text("name"),
        parentFolderId = nullableNumber("parentFolderId"),
        createdAtMillis = number("createdAtMillis", System.currentTimeMillis())
    )

    private fun Map<*, *>.asStringMap(): Map<String, Any?>? {
        if (keys.any { it !is String }) return null
        return entries.associate { (key, value) -> key as String to value }
    }

    private fun Map<String, Any?>.text(key: String): String = this[key] as? String ?: ""
    private fun Map<String, Any?>.nullableText(key: String): String? = this[key] as? String
    private fun Map<String, Any?>.number(key: String, default: Long = 0L): Long =
        (this[key] as? Number)?.toLong() ?: default
    private fun Map<String, Any?>.nullableNumber(key: String): Long? =
        (this[key] as? Number)?.toLong()

    private suspend fun <T> Task<T>.awaitResult(): T =
        suspendCancellableCoroutine { continuation ->
            addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    continuation.resume(task.result)
                } else {
                    continuation.resumeWithException(
                        task.exception ?: IllegalStateException("درخواست Firebase ناموفق بود.")
                    )
                }
            }
        }
}
