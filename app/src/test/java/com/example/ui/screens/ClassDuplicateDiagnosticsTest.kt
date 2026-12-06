package com.example.ui.screens

import com.example.data.local.ClassEntity
import com.example.data.local.CourseEntity
import com.example.data.local.LectureEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassDuplicateDiagnosticsTest {

    @Test
    fun `reports only positive id classes with identical complete content`() {
        val classes = listOf(
            ClassEntity(id = 10, name = "فقه", teacherName = "استاد الف", ownerUid = "teacher-1", classDateMillis = 100),
            ClassEntity(id = 20, name = "فقه", teacherName = "استاد الف", ownerUid = "teacher-1", classDateMillis = 100),
            ClassEntity(id = -30, name = "فقه", teacherName = "استاد الف", ownerUid = "teacher-1", classDateMillis = 100)
        )
        val courses = listOf(
            CourseEntity(id = 1, classId = 10, name = "بیع", teacherName = "استاد الف"),
            CourseEntity(id = 2, classId = 20, name = "بیع", teacherName = "استاد الف")
        )
        val lectures = listOf(
            LectureEntity(id = 1, title = "جلسه اول", courseName = "بیع", professorName = "استاد الف", classId = 10, dateMillis = 500, transcript = "متن درس"),
            LectureEntity(id = 2, title = "جلسه اول", courseName = "بیع", professorName = "استاد الف", classId = 20, dateMillis = 500, transcript = "متن درس")
        )

        assertEquals(
            listOf(listOf(10L, 20L)),
            ClassDuplicateDiagnostics.findExactContentCandidates(classes, courses, lectures)
        )
    }

    @Test
    fun `does not match same named classes with different content or owners`() {
        val classes = listOf(
            ClassEntity(id = 1, name = "اصول", teacherName = "استاد", ownerUid = "teacher-1", classDateMillis = 100),
            ClassEntity(id = 2, name = "اصول", teacherName = "استاد", ownerUid = "teacher-1", classDateMillis = 100),
            ClassEntity(id = 3, name = "اصول", teacherName = "استاد", ownerUid = "teacher-2", classDateMillis = 100)
        )
        val courses = listOf(
            CourseEntity(id = 1, classId = 1, name = "الفاظ"),
            CourseEntity(id = 2, classId = 2, name = "اصول عملیه"),
            CourseEntity(id = 3, classId = 3, name = "الفاظ")
        )

        assertTrue(
            ClassDuplicateDiagnostics.findExactContentCandidates(classes, courses, emptyList()).isEmpty()
        )
    }

    @Test
    fun `does not group legacy classes without stable owner uid`() {
        val classes = listOf(
            ClassEntity(id = 11, name = "فقه", teacherName = "استاد", ownerUid = ""),
            ClassEntity(id = 12, name = "فقه", teacherName = "استاد", ownerUid = "")
        )
        val courses = listOf(
            CourseEntity(id = 1, classId = 11, name = "بیع"),
            CourseEntity(id = 2, classId = 12, name = "بیع")
        )

        assertTrue(
            ClassDuplicateDiagnostics.findExactContentCandidates(classes, courses, emptyList()).isEmpty()
        )
    }

    @Test
    fun `does not classify empty same named classes as duplicates`() {
        val classes = listOf(
            ClassEntity(id = 1, name = "اخلاق", teacherName = "استاد", ownerUid = "teacher-1"),
            ClassEntity(id = 2, name = "اخلاق", teacherName = "استاد", ownerUid = "teacher-1")
        )

        assertTrue(
            ClassDuplicateDiagnostics.findExactContentCandidates(classes, emptyList(), emptyList()).isEmpty()
        )
    }
}
