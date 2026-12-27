package com.example.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LectureTextChunksTest {
    @Test
    fun splitsAndReconstructsPersianAndEmojiWithoutBreakingCodePoints() {
        val original = ("متن فارسی 🌱📚 " + "آزمون🙂").repeat(400)
        val chunks = LectureTextChunks.split(42L, "transcript", original, maxBytes = 128)
        assertEquals(original, chunks.joinToString("") { it.content })
        assertEquals(chunks.indices.toList(), chunks.map { it.index })
        assertEquals(original, LectureTextChunks.validateAndAssemble(
            "snap-1",
            mapOf(42L to mapOf("transcript" to chunks.size)),
            chunks
        )[42L to "transcript"])
        assert(chunks.all { it.content.toByteArray(Charsets.UTF_8).size <= 128 })
    }

    @Test
    fun validatesExactChunkSetAndRejectsMissingChunk() {
        val parts = LectureTextChunks.split(7L, "originalTranscript", "متن طولانی".repeat(80), 64)
        assertThrows(IllegalArgumentException::class.java) {
            LectureTextChunks.validateAndAssemble(
                "snap-2",
                mapOf(7L to mapOf("originalTranscript" to parts.size)),
                parts.dropLast(1)
            )
        }
    }

    @Test
    fun rejectsUnsupportedFieldsAndDuplicateChunks() {
        assertThrows(IllegalArgumentException::class.java) {
            LectureTextChunks.split(1L, "audioUrl", "not text")
        }
        val parts = LectureTextChunks.split(9L, "aiSummary", "خلاصه".repeat(80), 64)
        assertThrows(IllegalArgumentException::class.java) {
            LectureTextChunks.validateAndAssemble(
                "snap-3",
                mapOf(9L to mapOf("aiSummary" to parts.size)),
                parts + parts.first()
            )
        }
    }

    @Test
    fun rejectsOversizedChunkDuringRestoreValidation() {
        val oversized = "x".repeat(LectureTextChunks.DEFAULT_MAX_CHUNK_BYTES + 1)
        assertThrows(IllegalArgumentException::class.java) {
            LectureTextChunks.validateAndAssemble(
                "snap-large",
                mapOf(5L to mapOf("transcript" to 1)),
                listOf(LectureTextChunks.Chunk(5L, "transcript", 0, oversized))
            )
        }
    }

    @Test
    fun buildsStableDocumentIds() {
        assertEquals(
            "snap__lecture_text_12_transcript_3",
            LectureTextChunks.documentId("snap", 12L, "transcript", 3)
        )
    }
}
