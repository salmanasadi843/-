package com.example.data.repository

/**
 * Validates the exact record set committed by a private backup generation.
 * Manifest data is stored in bounded immutable documents rather than one
 * potentially oversized root document.
 */
internal object PrivateBackupManifest {
    const val MAX_MANIFEST_DOCUMENT_BYTES = 200_000

    data class Chunk(val index: Int, val recordIds: List<String>)

    fun chunkRecordIds(
        snapshotId: String,
        recordIds: List<String>,
        maxBytes: Int = MAX_MANIFEST_DOCUMENT_BYTES
    ): List<List<String>> {
        require(snapshotId.isNotBlank())
        require(maxBytes > 256)
        require(recordIds.all { it.isNotBlank() })
        require(recordIds.distinct().size == recordIds.size)

        val result = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        // Include a conservative allowance for Firestore field names and metadata.
        var currentBytes = 256
        recordIds.forEach { id ->
            val itemBytes = id.toByteArray(Charsets.UTF_8).size + 8
            require(itemBytes + 256 <= maxBytes) { "A manifest record ID is too large." }
            if (current.isNotEmpty() && currentBytes + itemBytes > maxBytes) {
                result += current
                current = mutableListOf()
                currentBytes = 256
            }
            current += id
            currentBytes += itemBytes
        }
        if (current.isNotEmpty()) result += current
        return result
    }

    fun validateChunked(
        snapshotId: String,
        expectedRecordCount: Long,
        expectedManifestChunkCount: Long,
        chunks: List<Chunk>,
        actualSnapshotIds: Map<String, String>
    ): List<String> {
        require(snapshotId.isNotBlank()) { "Snapshot ID is missing." }
        require(expectedRecordCount >= 0L) { "Record count cannot be negative." }
        require(expectedManifestChunkCount >= 0L) { "Manifest chunk count cannot be negative." }
        require(chunks.size.toLong() == expectedManifestChunkCount) {
            "Manifest chunk count does not match the root document."
        }
        require(chunks.map { it.index }.distinct().size == chunks.size) {
            "Manifest contains duplicate chunk indexes."
        }
        require(chunks.map { it.index }.sorted() == chunks.indices.toList()) {
            "Manifest chunk indexes are incomplete."
        }
        val ids = chunks.sortedBy { it.index }.flatMap { it.recordIds }
        require(ids.all { it.isNotBlank() }) { "Manifest contains a blank record ID." }
        require(ids.distinct().size == ids.size) { "Manifest contains duplicate record IDs." }
        require(ids.size.toLong() == expectedRecordCount) {
            "Manifest record count does not match its chunks."
        }
        require(actualSnapshotIds.keys == ids.toSet()) {
            "The received record set does not match the manifest."
        }
        require(actualSnapshotIds.values.all { it == snapshotId }) {
            "A record belongs to a different backup generation."
        }
        return ids
    }

    fun validate(
        snapshotId: String,
        expectedRecordCount: Long,
        expectedRecordIds: List<String>,
        actualSnapshotIds: Map<String, String>
    ) {
        require(snapshotId.isNotBlank()) { "Snapshot ID is missing." }
        require(expectedRecordCount >= 0L) { "Record count cannot be negative." }
        require(expectedRecordCount == expectedRecordIds.size.toLong()) {
            "Manifest record count does not match its ID list."
        }
        require(expectedRecordIds.all { it.isNotBlank() }) {
            "Manifest contains a blank record ID."
        }
        require(expectedRecordIds.distinct().size == expectedRecordIds.size) {
            "Manifest contains duplicate record IDs."
        }
        require(actualSnapshotIds.keys == expectedRecordIds.toSet()) {
            "The received record set does not match the manifest."
        }
        require(actualSnapshotIds.values.all { it == snapshotId }) {
            "A record belongs to a different backup generation."
        }
    }
}
