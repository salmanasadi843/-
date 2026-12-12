package com.example.data.local

/**
 * Rejects truncated portable-backup documents before missing arrays can be
 * interpreted as valid empty collections. Version 1 predates folder export.
 */
internal object PortableBackupShape {
    fun validate(
        version: Int,
        hasClasses: Boolean,
        hasCourses: Boolean,
        hasLectures: Boolean,
        hasFolders: Boolean
    ) {
        require(version in 1..2) { "Unsupported portable backup version." }
        require(hasClasses && hasCourses && hasLectures) {
            "فایل پشتیبان ناقص است؛ آرایهٔ کلاس‌ها، درس‌ها یا جلسات وجود ندارد و بازیابی متوقف شد."
        }
        if (version >= 2) {
            require(hasFolders) {
                "فایل پشتیبان نسخهٔ جدید فاقد فهرست پوشه‌هاست؛ بازیابی متوقف شد."
            }
        }
    }
}
