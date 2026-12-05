package com.example.ui.screens

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.data.local.ClassEntity
import com.example.data.local.CourseEntity
import com.example.data.local.LectureEntity
import java.io.File

/**
 * Creates and shares a privacy-conscious, read-only inventory of local classes.
 * It intentionally excludes transcripts, audio paths, quiz content, and account UIDs.
 */
internal object ClassDuplicateReport {
    fun create(
        classes: List<ClassEntity>,
        courses: List<CourseEntity>,
        lectures: List<LectureEntity>,
        ownerUid: String
    ): String {
        val included = classes
            .filter { it.id > 0L && (it.ownerUid == ownerUid || it.ownerUid.isBlank()) }
            .sortedBy { it.id }
        val candidates = ClassDuplicateDiagnostics.findExactContentCandidates(
            included, courses, lectures
        )
        val courseIdsByClass = included.associate { clazz ->
            clazz.id to courses.filter { it.classId == clazz.id }.map { it.id }.toSet()
        }
        fun linkedLectures(clazz: ClassEntity): List<LectureEntity> {
            val courseIds = courseIdsByClass[clazz.id].orEmpty()
            return lectures.filter { lecture ->
                lecture.classId == clazz.id ||
                    (lecture.classId == null && lecture.courseId != null && lecture.courseId in courseIds)
            }.distinctBy { it.id }
        }
        return buildString {
            appendLine("گزارش تشخیصی کلاس‌های محلی درس‌یار")
            appendLine("این گزارش فقط‌خواندنی است؛ هیچ داده‌ای حذف یا ویرایش نشده است.")
            appendLine("تعداد کلاس‌های محلی: ${included.size}")
            appendLine("تعداد دوره‌ها: ${courses.count { course -> included.any { it.id == course.classId } }}")
            appendLine("تعداد جلسات مرتبط با کلاس‌ها: ${included.sumOf { linkedLectures(it).size }}")
            appendLine("نکته: جلسات هم با classId و هم با courseId شمارش می‌شوند؛ هر جلسه فقط یک بار.")
            appendLine()
            appendLine("فهرست کلاس‌ها:")
            included.forEach { clazz ->
                val classCourses = courses.filter { it.classId == clazz.id }
                val classLectures = linkedLectures(clazz)
                appendLine(
                    "شناسه: ${clazz.id} | عنوان: ${clazz.name} | استاد: ${clazz.teacherName} | نیمسال: ${clazz.term} | دوره: ${classCourses.size} | جلسه مرتبط: ${classLectures.size} | پوشه: ${clazz.folderId ?: "ریشه"} | انتشار: ${if (clazz.isPublished) "فعال" else "غیرفعال"} | مالکیت: ${if (clazz.ownerUid.isBlank()) "قدیمی/نامشخص" else "ثبت‌شده"}"
                )
                appendLine("  شناسه دوره‌ها: ${classCourses.joinToString(",") { it.id.toString() }.ifBlank { "ندارد" }}")
                appendLine("  شناسه جلسات: ${classLectures.joinToString(",") { it.id.toString() }.ifBlank { "ندارد" }}")
                appendLine("  اتصال جلسات: ${classLectures.joinToString(" ؛ ") { lecture ->
                    "${lecture.id}->class:${lecture.classId ?: "-"},course:${lecture.courseId ?: "-"}"
                }.ifBlank { "ندارد" }}")
            }
            appendLine()
            appendLine("گروه‌های دارای تطابق کامل محتوا:")
            if (candidates.isEmpty()) {
                appendLine("موردی با تطابق کامل و مالکیت قابل‌تشخیص پیدا نشد.")
            } else {
                candidates.forEach { ids -> appendLine(ids.joinToString(" ، ")) }
                appendLine("توجه: این موارد فقط نامزد بررسی‌اند و به معنی مجوز حذف یا ادغام نیستند.")
            }
            appendLine()
            appendLine("این گزارش شناسه‌های محلی و ارتباط جلسات را نشان می‌دهد؛ متن جلسات، فایل‌های صوتی و شناسه حساب‌ها در آن درج نمی‌شوند.")
        }
    }

    fun share(context: Context, report: String) {
        require(report.isNotBlank()) { "گزارش خالی است." }
        val directory = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(directory, "darsyar-class-diagnostics-${System.currentTimeMillis()}.txt")
        file.writeText(report, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "گزارش تشخیصی کلاس‌های درس‌یار")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = android.content.ClipData.newUri(context.contentResolver, file.name, uri)
        }
        context.startActivity(Intent.createChooser(intent, "اشتراک گزارش تشخیصی"))
    }
}
