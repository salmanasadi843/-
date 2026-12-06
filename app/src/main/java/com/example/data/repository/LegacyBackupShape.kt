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
        check(
            data["classes"] is List<*> &&
                data["courses"] is List<*> &&
                data["lectures"] is List<*>
        ) {
            "ساختار پشتیبان قدیمی ناقص است؛ اطلاعات محلی حفظ شد و پشتیبان ابری جایگزین نشد."
        }
    }
}
