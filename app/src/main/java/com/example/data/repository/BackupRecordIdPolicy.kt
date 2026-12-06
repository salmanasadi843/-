package com.example.data.repository

/**
 * Private backup rows use positive local IDs. Legacy shared-feed rows use
 * deterministic negative IDs so they cannot collide with a teacher's own rows.
 * Keep the two namespaces separate and reject mixed-sign snapshots.
 */
internal object BackupRecordIdPolicy {
    fun validate(
        privateOwnerUid: String?,
        classIds: List<Long>,
        courseIds: List<Long>,
        lectureIds: List<Long>
    ) {
        val ids = classIds + courseIds + lectureIds
        val valid = if (privateOwnerUid == null) {
            ids.all { it < 0L }
        } else {
            ids.all { it > 0L }
        }
        check(valid) {
            "شناسه‌های پشتیبان با نوع دادهٔ خصوصی یا اشتراکی سازگار نیستند؛ اطلاعات محلی دست‌نخورده باقی ماند."
        }
    }
}
