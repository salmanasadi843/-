package com.example.data.repository

import org.junit.Assert.assertThrows
import org.junit.Test

class PrivateBackupManifestTest {
    @Test
    fun acceptsCompleteLegacyBackupShape() {
        LegacyBackupShape.validate(
            mapOf("classes" to emptyList<Any>(), "courses" to emptyList<Any>(), "lectures" to emptyList<Any>())
        )
    }

    @Test
    fun rejectsMissingLegacyBackupData() {
        assertThrows(IllegalStateException::class.java) {
            LegacyBackupShape.validate(null)
        }
    }

    @Test
    fun rejectsLegacyBackupMissingCollection() {
        assertThrows(IllegalStateException::class.java) {
            LegacyBackupShape.validate(mapOf("classes" to emptyList<Any>(), "lectures" to emptyList<Any>()))
        }
    }

    @Test
    fun rejectsLegacyBackupCollectionWithWrongType() {
        assertThrows(IllegalStateException::class.java) {
            LegacyBackupShape.validate(
                mapOf("classes" to emptyList<Any>(), "courses" to "invalid", "lectures" to emptyList<Any>())
            )
        }
    }


    @Test
    fun acceptsExactSnapshotManifest() {
        PrivateBackupManifest.validate(
            snapshotId = "generation-1",
            expectedRecordCount = 2,
            expectedRecordIds = listOf("class_1", "lecture_2"),
            actualSnapshotIds = mapOf(
                "class_1" to "generation-1",
                "lecture_2" to "generation-1"
            )
        )
    }

    @Test
    fun rejectsMissingRecord() {
        assertThrows(IllegalArgumentException::class.java) {
            PrivateBackupManifest.validate(
                "generation-1", 2, listOf("class_1", "lecture_2"),
                mapOf("class_1" to "generation-1")
            )
        }
    }

    @Test
    fun rejectsUnexpectedRecord() {
        assertThrows(IllegalArgumentException::class.java) {
            PrivateBackupManifest.validate(
                "generation-1", 1, listOf("class_1"),
                mapOf("class_1" to "generation-1", "class_legacy" to "generation-1")
            )
        }
    }

    @Test
    fun rejectsDuplicateManifestIds() {
        assertThrows(IllegalArgumentException::class.java) {
            PrivateBackupManifest.validate(
                "generation-1", 2, listOf("class_1", "class_1"),
                mapOf("class_1" to "generation-1")
            )
        }
    }

    @Test
    fun rejectsWrongSnapshotGeneration() {
        assertThrows(IllegalArgumentException::class.java) {
            PrivateBackupManifest.validate(
                "generation-1", 1, listOf("class_1"),
                mapOf("class_1" to "generation-old")
            )
        }
    }

    @Test
    fun rejectsCountMismatch() {
        assertThrows(IllegalArgumentException::class.java) {
            PrivateBackupManifest.validate(
                "generation-1", 3, listOf("class_1", "lecture_2"),
                mapOf("class_1" to "generation-1", "lecture_2" to "generation-1")
            )
        }
    }
}
