package com.example.ui.screens

import com.example.data.local.ClassEntity
import com.example.data.local.CourseEntity
import com.example.data.local.LectureEntity

/**
 * Read-only diagnostics for possible duplicate local classes.
 *
 * This helper never deletes, merges, or changes records. A match is deliberately
 * strict: owner and class metadata, every course, and every lecture field must match.
 * Empty classes and legacy rows without a stable owner UID are excluded because
 * their identity cannot be established safely.
 */
internal object ClassDuplicateDiagnostics {

    private data class Signature(
        val ownerUid: String,
        val classFields: List<String>,
        val courses: List<List<String>>,
        val lectures: List<List<String>>
    )

    fun findExactContentCandidates(
        classes: List<ClassEntity>,
        courses: List<CourseEntity>,
        lectures: List<LectureEntity>
    ): List<List<Long>> {
        val signatures = classes
            .filter { it.id > 0L && it.ownerUid.isNotBlank() }
            .mapNotNull { clazz ->
                val classCourses = courses.filter { it.classId == clazz.id }
                val classLectures = lectures.filter { it.classId == clazz.id }
                if (classCourses.isEmpty() && classLectures.isEmpty()) return@mapNotNull null

                val signature = Signature(
                    ownerUid = normalize(clazz.ownerUid),
                    classFields = listOf(
                        normalize(clazz.name),
                        normalize(clazz.teacherName),
                        normalize(clazz.description),
                        normalize(clazz.term),
                        clazz.classDateMillis.toString(),
                        clazz.isPublished.toString()
                    ),
                    courses = classCourses.map {
                        listOf(normalize(it.name), normalize(it.teacherName), normalize(it.description))
                    }.sortedBy { it.joinToString("|") },
                    lectures = classLectures.map {
                        listOf(
                            normalize(it.title),
                            normalize(it.courseName),
                            normalize(it.professorName),
                            it.dateMillis.toString(),
                            it.audioFilePath.orEmpty(),
                            it.audioUrl.orEmpty(),
                            it.audioDurationMs.toString(),
                            normalize(it.originalTranscript),
                            normalize(it.transcript),
                            normalize(it.aiSummary.orEmpty()),
                            normalize(it.aiKeyPoints.orEmpty()),
                            normalize(it.aiQuizJson.orEmpty()),
                            normalize(it.tags),
                            it.isFavorite.toString(),
                            it.isPublished.toString(),
                            it.lastEditedMillis.toString(),
                            it.sortOrder.toString()
                        )
                    }.sortedBy { it.joinToString("|") }
                )
                signature to clazz.id
            }

        return signatures
            .groupBy({ it.first }, { it.second })
            .values
            .filter { it.size > 1 }
            .map { it.sorted() }
            .sortedBy { it.first() }
    }

    private fun normalize(value: String): String = value.trim().lowercase()
        .replace('ي', 'ی')
        .replace('ك', 'ک')
        .replace('ى', 'ی')
        .replace(Regex("[\\u200c\\u200d]"), "")
        .replace(Regex("\\s+"), " ")
}
