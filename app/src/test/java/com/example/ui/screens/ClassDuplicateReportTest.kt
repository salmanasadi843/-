package com.example.ui.screens

import com.example.data.local.ClassEntity
import com.example.data.local.CourseEntity
import com.example.data.local.LectureEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassDuplicateReportTest {
    @Test
    fun `report includes only current teacher and legacy classes without private content`() {
        val classes = listOf(
            ClassEntity(id = 1, name = "فقه", teacherName = "استاد", ownerUid = "me"),
            ClassEntity(id = 2, name = "اصول", teacherName = "استاد دیگر", ownerUid = "other"),
            ClassEntity(id = 3, name = "اخلاق", teacherName = "استاد", ownerUid = "")
        )
        val courses = listOf(
            CourseEntity(id = 1, classId = 1, name = "بیع"),
            CourseEntity(id = 2, classId = 2, name = "الفاظ"),
            CourseEntity(id = 3, classId = 3, name = "اخلاق")
        )
        val lectures = listOf(
            LectureEntity(id = 1, title = "جلسه اول", courseName = "بیع", professorName = "استاد", classId = 1, transcript = "متن محرمانه")
        )

        val report = ClassDuplicateReport.create(classes, courses, lectures, "me")

        assertTrue(report.contains("شناسه: 1"))
        assertTrue(report.contains("شناسه: 3"))
        assertFalse(report.contains("شناسه: 2"))
        assertFalse(report.contains("متن محرمانه"))
        assertFalse(report.contains("ownerUid"))
        assertTrue(report.contains("هیچ داده‌ای حذف یا ویرایش نشده"))
    }
}
