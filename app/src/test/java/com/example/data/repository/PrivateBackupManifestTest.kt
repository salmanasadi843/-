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
    fun acceptsSchemaOnePrivateBackupFixture() {
        LegacyBackupShape.validate(
            mapOf(
                "schemaVersion" to 1L,
                "ownerUid" to "teacher-1",
                "classes" to listOf(mapOf("id" to 11L, "ownerUid" to "teacher-1")),
                "courses" to listOf(mapOf("id" to 21L, "classId" to 11L)),
                "lectures" to listOf(mapOf("id" to 31L, "classId" to 11L, "courseId" to 21L))
            )
        )
    }

    @Test
    fun rejectsLegacyBackupWithMalformedRecordInsteadOfTreatingItAsEmpty() {
        assertThrows(IllegalStateException::class.java) {
            LegacyBackupShape.validate(
                mapOf(
                    "classes" to listOf(mapOf("name" to "فقه")),
                    "courses" to emptyList<Any>(),
                    "lectures" to emptyList<Any>()
                )
            )
        }
    }

    @Test
    fun rejectsLegacyCourseWithoutClassReference() {
        assertThrows(IllegalStateException::class.java) {
            LegacyBackupShape.validate(
                mapOf(
                    "classes" to listOf(mapOf("id" to 11L)),
                    "courses" to listOf(mapOf("id" to 21L)),
                    "lectures" to emptyList<Any>()
                )
            )
        }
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
