package com.example.ui.screens

import com.example.data.local.ClassEntity
import org.junit.Assert.assertFalse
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
    fun `recognizes same class even when published session count differs`() {
        val owned = ClassEntity(
            id = 20L, name = "خارج فقه", teacherName = "استاد معتمدی",
            term = "1405", ownerUid = "teacher-uid"
        )
        val shared = owned.copy(id = -20L)
        assertTrue(isPublishedMirrorOfOwnedClass(shared, owned))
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
}
