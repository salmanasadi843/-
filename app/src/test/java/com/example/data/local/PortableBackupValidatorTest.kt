package com.example.data.local

import org.junit.Assert.assertThrows
import org.junit.Test

class PortableBackupValidatorTest {
    private val validClass = ClassEntity(id = 1, name = "فقه", ownerUid = "teacher-a", folderId = 10)
    private val validFolder = TeacherFolderEntity(id = 10, ownerUid = "teacher-a", name = "دروس")
    private val validCourse = CourseEntity(id = 2, classId = 1, name = "بیع")
    private val validLecture = LectureEntity(id = 3, title = "جلسه اول", courseName = "بیع",
        professorName = "استاد", classId = 1, courseId = 2)

    @Test
    fun `accepts a complete portable backup`() {
        PortableBackupValidator.validate(
            listOf(validClass), listOf(validCourse), listOf(validLecture), listOf(validFolder)
        )
    }

    @Test
    fun `rejects a class whose folder is missing`() {
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupValidator.validate(listOf(validClass), listOf(validCourse), listOf(validLecture), emptyList())
        }
    }

    @Test
    fun `rejects a course whose class is missing`() {
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupValidator.validate(emptyList(), listOf(validCourse), emptyList(), emptyList())
        }
    }

    @Test
    fun `rejects a lecture linked to a different course class`() {
        val otherClass = ClassEntity(id = 4, name = "اصول")
        val mismatchedCourse = CourseEntity(id = 5, classId = 4, name = "اصول")
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupValidator.validate(
                listOf(validClass, otherClass), listOf(mismatchedCourse),
                listOf(validLecture.copy(courseId = 5)), listOf(validFolder)
            )
        }
    }

    @Test
    fun `rejects cyclic folder hierarchy`() {
        val first = validFolder.copy(parentFolderId = 11)
        val second = validFolder.copy(id = 11, name = "زیرپوشه", parentFolderId = 10)
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupValidator.validate(listOf(validClass.copy(folderId = null)), emptyList(), emptyList(), listOf(first, second))
        }
    }

    @Test
    fun `rejects duplicate folder paths even when IDs differ`() {
        val duplicatePath = validFolder.copy(id = 11)
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupValidator.validate(
                listOf(validClass.copy(folderId = null)), emptyList(), emptyList(),
                listOf(validFolder, duplicatePath)
            )
        }
    }

    @Test
    fun `rejects a class linked to a folder owned by another teacher`() {
        val foreignFolder = validFolder.copy(ownerUid = "teacher-b")
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupValidator.validate(
                listOf(validClass), emptyList(), emptyList(), listOf(foreignFolder)
            )
        }
    }

    @Test
    fun `rejects duplicate folder IDs`() {
        val duplicateId = validFolder.copy(name = "پوشه دیگر")
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupValidator.validate(
                listOf(validClass), emptyList(), emptyList(), listOf(validFolder, duplicateId)
            )
        }
    }


    @Test
    fun `rejects a child folder whose parent belongs to another teacher`() {
        val foreignChild = validFolder.copy(id = 11, ownerUid = "teacher-b", parentFolderId = 10)
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupValidator.validate(
                listOf(validClass), emptyList(), emptyList(), listOf(validFolder, foreignChild)
            )
        }
    }

}
