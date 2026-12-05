package com.example.ui.screens

import com.example.data.local.ClassEntity
import com.example.data.local.LectureEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PublishedClassMirrorTest {

    @Test
    fun `recognizes an exact published mirror of an owned class`() {
        val owned = ClassEntity(
            id = 10L,
            name = "خارج فقه",
            teacherName = "استاد معتمدی",
            term = "1405"
        )
        val shared = owned.copy(id = -10L)

        val ownedLecture = LectureEntity(
            id = 1L,
            title = "جلسه اول",
            courseName = "بیع",
            professorName = "استاد معتمدی",
            classId = owned.id,
            dateMillis = 100L,
            isPublished = true
        )
        val sharedLecture = ownedLecture.copy(id = 2L, classId = shared.id)

        assertTrue(
            isPublishedMirrorOfOwnedClass(
                shared = shared,
                owned = owned,
                courses = emptyList(),
                lectures = listOf(ownedLecture, sharedLecture)
            )
        )
    }

    @Test
    fun `does not hide a shared class when its published sessions differ`() {
        val owned = ClassEntity(
            id = 20L,
            name = "خارج فقه",
            teacherName = "استاد معتمدی",
            term = "1405"
        )
        val shared = owned.copy(id = -20L)

        val ownedLecture = LectureEntity(
            id = 3L,
            title = "جلسه اول",
            courseName = "بیع",
            professorName = "استاد معتمدی",
            classId = owned.id,
            dateMillis = 100L,
            isPublished = true
        )
        val sharedLecture = ownedLecture.copy(id = 4L, classId = shared.id)
        val newerSharedLecture = LectureEntity(
            id = 5L,
            title = "جلسه دوم",
            courseName = "بیع",
            professorName = "استاد معتمدی",
            classId = shared.id,
            dateMillis = 200L,
            isPublished = true
        )

        assertFalse(
            isPublishedMirrorOfOwnedClass(
                shared = shared,
                owned = owned,
                courses = emptyList(),
                lectures = listOf(ownedLecture, sharedLecture, newerSharedLecture)
            )
        )
    }
}
