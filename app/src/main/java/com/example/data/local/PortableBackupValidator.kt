package com.example.data.local

/**
 * Validates portable-backup relationships before any Room write.
 * Negative IDs remain valid for previously imported shared records; zero is never valid.
 */
internal object PortableBackupValidator {
    fun validate(
        classes: List<ClassEntity>,
        courses: List<CourseEntity>,
        lectures: List<LectureEntity>,
        folders: List<TeacherFolderEntity>
    ) {
        require(classes.none { it.id == 0L } && courses.none { it.id == 0L } &&
            lectures.none { it.id == 0L } && folders.all { it.id > 0L }) {
            "فایل پشتیبان دارای شناسه نامعتبر است؛ هیچ اطلاعاتی تغییر نکرد."
        }
        require(classes.map { it.id }.distinct().size == classes.size &&
            courses.map { it.id }.distinct().size == courses.size &&
            lectures.map { it.id }.distinct().size == lectures.size &&
            folders.map { it.id }.distinct().size == folders.size) {
            "فایل پشتیبان دارای شناسه تکراری است؛ بازیابی متوقف شد."
        }

        val folderById = folders.associateBy { it.id }
        require(folders.all { folder ->
            folder.name.isNotBlank() &&
                folder.ownerUid.isNotBlank() &&
                folder.parentFolderId != folder.id &&
                (folder.parentFolderId == null || folderById[folder.parentFolderId]?.ownerUid == folder.ownerUid)
        }) {
            "ساختار یا مالکیت یکی از پوشه‌های پشتیبان معتبر نیست؛ بازیابی متوقف شد."
        }
        require(folders.groupBy { Triple(it.ownerUid, it.parentFolderId, it.name) }
            .values.all { it.size == 1 }) {
            "فایل پشتیبان شامل پوشه‌های هم‌نام در یک مسیر است؛ بازیابی متوقف شد."
        }
        folders.forEach { start ->
            val visited = mutableSetOf<Long>()
            var cursor: Long? = start.id
            while (cursor != null) {
                require(visited.add(cursor)) {
                    "ساختار پوشه‌های پشتیبان دارای چرخه است؛ بازیابی متوقف شد."
                }
                cursor = folderById[cursor]?.parentFolderId
            }
        }

        val classById = classes.associateBy { it.id }
        val courseById = courses.associateBy { it.id }
        require(classes.all { item ->
            val folderId = item.folderId
            folderId == null || folderById[folderId]?.let { folder ->
                item.ownerUid.isBlank() || folder.ownerUid == item.ownerUid
            } == true
        }) {
            "یکی از کلاس‌ها به پوشه ناموجود یا متعلق به مالک دیگری متصل است؛ بازیابی متوقف شد."
        }
        require(courses.all { it.classId in classById }) {
            "یکی از درس‌ها به کلاسی که در فایل پشتیبان وجود ندارد متصل است؛ بازیابی متوقف شد."
        }
        require(lectures.all { lecture ->
            val classId = lecture.classId
            val courseId = lecture.courseId
            (classId == null || classId in classById) &&
                (courseId == null || courseById[courseId]?.let { course ->
                    classId == null || course.classId == classId
                } == true)
        }) {
            "ارتباط یکی از جلسات با کلاس یا درس معتبر نیست؛ بازیابی متوقف شد."
        }
    }
}
