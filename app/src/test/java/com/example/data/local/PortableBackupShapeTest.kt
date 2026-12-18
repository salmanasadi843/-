package com.example.data.local

import org.junit.Assert.assertThrows
import org.junit.Test

class PortableBackupShapeTest {
    @Test
    fun acceptsCompleteVersionOneBackupWithoutFolders() {
        PortableBackupShape.validate(1, true, true, true, false)
    }

    @Test
    fun acceptsCompleteVersionTwoBackupWithFolders() {
        PortableBackupShape.validate(2, true, true, true, true)
    }

    @Test
    fun rejectsMissingClassesArray() {
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupShape.validate(2, false, true, true, true)
        }
    }

    @Test
    fun rejectsMissingCoursesArray() {
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupShape.validate(2, true, false, true, true)
        }
    }

    @Test
    fun rejectsMissingLecturesArray() {
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupShape.validate(2, true, true, false, true)
        }
    }

    @Test
    fun rejectsMissingFoldersArrayInVersionTwo() {
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupShape.validate(2, true, true, true, false)
        }
    }

    @Test
    fun rejectsUnsupportedVersion() {
        assertThrows(IllegalArgumentException::class.java) {
            PortableBackupShape.validate(3, true, true, true, true)
        }
    }
}
