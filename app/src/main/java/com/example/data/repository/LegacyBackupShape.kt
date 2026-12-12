package com.example.data.repository

/**
 * Validates the old single-document backup shape before any local import or
 * private upload is attempted. A present but malformed backup must fail closed.
 */
internal object LegacyBackupShape {
    fun validate(data: Map<String, Any?>?) {
        check(data != null) {
            "پشتیبان قدیمی موجود است اما محتوای آن خالی است؛ برای جلوگیری از جایگزینی اطلاعات ابری، پشتیبان‌گیری متوقف شد."
        }
        val classes = data["classes"] as? List<*>
        val courses = data["courses"] as? List<*>
        val lectures = data["lectures"] as? List<*>
        check(classes != null && courses != null && lectures != null) {
            "ساختار پشتیبان قدیمی ناقص است؛ اطلاعات محلی حفظ شد و پشتیبان ابری جایگزین نشد."
        }
        check(classes.all { it.hasNumericId() } &&
            courses.all { it.hasNumericId() && (it as Map<*, *>)["classId"] is Number } &&
            lectures.all { it.hasNumericId() }
        ) {
            "یکی از رکوردهای پشتیبان قدیمی شناسه یا ساختار معتبر ندارد؛ بازیابی و جایگزینی پشتیبان متوقف شد."
        }
    }

    private fun Any?.hasNumericId(): Boolean {
        val record = this as? Map<*, *> ?: return false
        return record.keys.all { it is String } && record["id"] is Number
    }
}
