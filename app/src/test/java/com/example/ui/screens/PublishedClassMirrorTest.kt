package com.example.ui.screens

import com.example.data.local.ClassEntity
import com.example.data.local.LectureEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PublishedClassMirrorTest {
    @Test
    fun `recognizes a published mirror when class identity matches`() {
        val owned = ClassEntity(
            id = 10L, name = "خارج فقه", teacherName = "استاد معتمدی",
            term = "1405", ownerUid = "teacher-uid"
        )
        val shared = owned.copy(id = -10L)
        assertTrue(isPublishedMirrorOfOwnedClass(shared, owned))
    }

    @Test
    fun `matches class identity regardless of published session count`() {
        val owned = ClassEntity(
            id = 20L, name = "خارج فقه", teacherName = "استاد معتمدی",
            term = "1405", ownerUid = "teacher-uid"
        )
        val shared = owned.copy(id = -20L)
        assertTrue(isPublishedMirrorOfOwnedClass(shared, owned))
    }

    @Test
    fun `matches legacy mirror when published class date is missing`() {
        val owned = ClassEntity(
            id = 31L, name = "خارج فقه", teacherName = "استاد معتمدی",
            term = "1405", classDateMillis = 1_700_000_000_000L,
            ownerUid = "teacher-uid"
        )
        val legacyShared = owned.copy(id = -31L, classDateMillis = 0L)
        assertTrue(isPublishedMirrorOfOwnedClass(legacyShared, owned))
    }

    @Test
    fun `does not match classes when both known dates differ`() {
        val owned = ClassEntity(
            id = 32L, name = "خارج فقه", teacherName = "استاد معتمدی",
            term = "1405", classDateMillis = 1_700_000_000_000L,
            ownerUid = "teacher-uid"
        )
        val differentClass = owned.copy(id = -32L, classDateMillis = 1_710_000_000_000L)
        assertFalse(isPublishedMirrorOfOwnedClass(differentClass, owned))
    }

    @Test
    fun `does not hide a same named class published by another teacher`() {
        val owned = ClassEntity(
            id = 30L, name = "خارج فقه", teacherName = "استاد معتمدی",
            term = "1405", ownerUid = "teacher-a"
        )
        val shared = owned.copy(id = -30L, ownerUid = "teacher-b")
        assertFalse(isPublishedMirrorOfOwnedClass(shared, owned))
    }

    @Test
    fun `does not treat an unpublished shared class as a mirror`() {
        val owned = ClassEntity(
            id = 40L, name = "خارج فقه", teacherName = "استاد معتمدی",
            term = "1405", ownerUid = "teacher-uid"
        )
        val shared = owned.copy(id = -40L, isPublished = false)
        assertFalse(isPublishedMirrorOfOwnedClass(shared, owned))
    }
    @Test
    fun `keeps newly published sessions and prefers richer mirror copies`() {
        val local = LectureEntity(
            id = 1L, title = "جلسه اول", courseName = "بیع",
            professorName = "استاد معتمدی", classId = 10L,
            dateMillis = 100L, transcript = "متن کوتاه"
        )
        val richerSharedCopy = local.copy(
            id = -1L, classId = -10L, transcript = "متن کامل‌تر و مفصل‌تر"
        )
        val independentSameTitleSession = local.copy(
            id = -3L, classId = -10L, transcript = "جلسه مستقل هم‌عنوان"
        )
        val newSharedSession = LectureEntity(
            id = -2L, title = "جلسه دوم", courseName = "بیع",
            professorName = "استاد معتمدی", classId = -10L,
            dateMillis = 200L
        )

        val result = mergePublishedMirrorSessions(
            localSessions = listOf(local),
            sharedSessions = listOf(richerSharedCopy, independentSameTitleSession, newSharedSession)
        )

        assertEquals(3, result.size)
        assertEquals(-1L, result.first { it.id == -1L }.id)
        assertTrue(result.any { it.id == -3L })
        assertTrue(result.any { it.id == -2L })
    }

}
