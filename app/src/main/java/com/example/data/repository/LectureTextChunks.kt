package com.example.data.repository

/**
 * Splits oversized lecture text into immutable Firestore records without
 * breaking UTF-16 surrogate pairs. Only explicitly supported text fields may
 * be externalized from a lecture record.
 */
internal object LectureTextChunks {
    const val DEFAULT_MAX_CHUNK_BYTES = 150_000

    val allowedFields: Set<String> = setOf(
        "transcript",
        "originalTranscript",
        "aiSummary",
        "aiKeyPoints",
        "aiQuizJson"
    )

    data class Chunk(
        val lectureId: Long,
        val field: String,
        val index: Int,
        val content: String
    )

    fun split(
        lectureId: Long,
        field: String,
        value: String,
        maxBytes: Int = DEFAULT_MAX_CHUNK_BYTES
    ): List<Chunk> {
        require(lectureId > 0L)
        require(field in allowedFields) { "Unsupported lecture text field." }
        require(maxBytes > 0)

        if (value.isEmpty()) return emptyList()
        val result = mutableListOf<Chunk>()
        var start = 0
        var index = 0
        var bytes = 0
        var offset = 0
        while (offset < value.length) {
            val codePoint = value.codePointAt(offset)
            val charCount = Character.charCount(codePoint)
            val piece = value.substring(offset, offset + charCount)
            val pieceBytes = piece.toByteArray(Charsets.UTF_8).size
            require(pieceBytes <= maxBytes) { "A Unicode code point exceeds the chunk limit." }
            if (bytes > 0 && bytes + pieceBytes > maxBytes) {
                result += Chunk(lectureId, field, index++, value.substring(start, offset))
                start = offset
                bytes = 0
            }
            bytes += pieceBytes
            offset += charCount
        }
        result += Chunk(lectureId, field, index, value.substring(start))
        return result
    }

    fun documentId(snapshotId: String, lectureId: Long, field: String, index: Int): String {
        require(snapshotId.isNotBlank())
        require(lectureId > 0L)
        require(field in allowedFields)
        require(index >= 0)
        return "${snapshotId}__lecture_text_${lectureId}_${field}_${index}"
    }

    /**
     * Validates that the received chunks are exactly those referenced by the
     * lecture records, then returns reconstructed text keyed by lecture/field.
     */
    fun validateAndAssemble(
        snapshotId: String,
        references: Map<Long, Map<String, Int>>,
        chunks: List<Chunk>
    ): Map<Pair<Long, String>, String> {
        require(snapshotId.isNotBlank())
        require(references.keys.all { it > 0L })
        references.forEach { (_, fields) ->
            require(fields.keys.all { it in allowedFields })
            require(fields.values.all { it > 0 })
        }
        val expected = buildSet {
            references.forEach { (lectureId, fields) ->
                fields.forEach { (field, count) ->
                    repeat(count) { index -> add(documentId(snapshotId, lectureId, field, index)) }
                }
            }
        }
        val actual = chunks.map { chunk ->
            require(chunk.lectureId > 0L && chunk.field in allowedFields && chunk.index >= 0)
            require(chunk.content.toByteArray(Charsets.UTF_8).size <= DEFAULT_MAX_CHUNK_BYTES) {
                "Lecture text chunk exceeds the configured document payload limit."
            }
            documentId(snapshotId, chunk.lectureId, chunk.field, chunk.index)
        }
        require(actual.distinct().size == actual.size) { "Duplicate lecture text chunk." }
        require(actual.toSet() == expected) { "Lecture text chunks do not match lecture references." }

        return chunks.groupBy { it.lectureId to it.field }.mapValues { (_, parts) ->
            val ordered = parts.sortedBy { it.index }
            require(ordered.map { it.index } == ordered.indices.toList()) {
                "Lecture text chunk indexes are incomplete."
            }
            ordered.joinToString(separator = "") { it.content }
        }
    }
}
