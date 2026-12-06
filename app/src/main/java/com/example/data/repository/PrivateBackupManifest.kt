package com.example.data.repository

/**
 * Validates the exact record set committed by a private backup generation.
 * Older Firestore documents may remain in the collection; only IDs in the
 * root manifest and tagged with the current snapshot ID are part of this restore.
 */
internal object PrivateBackupManifest {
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
