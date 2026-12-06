package com.example.ui.screens

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.ClassEntity
import com.example.data.local.LectureEntity
import com.example.data.local.AppDatabase
import kotlinx.coroutines.launch

/** Stable grouping key; a teacher UID is preferred over a display name. */
internal fun teacherFolderKey(clazz: com.example.data.local.ClassEntity, currentUid: String): String {
    if (clazz.ownerUid.isNotBlank()) return clazz.ownerUid
    if (clazz.id > 0L && currentUid.isNotBlank()) return currentUid
    val normalized = clazz.teacherName.trim().lowercase()
        .replace('ي', 'ی').replace('ك', 'ک')
        .replace(Regex("[\\u200c\\u200d]"), "")
        .replace(Regex("\\s+"), " ")
    return "name:" + normalized.ifBlank { "بدون-نام" }
}

/** A shared card is a mirror when its owner and class identity match.
 * Session counts/content are intentionally excluded: new published sessions belong
 * to this same class and are shown inside the owned class, not as a second card.
 */
internal fun isPublishedMirrorOfOwnedClass(
    shared: ClassEntity, owned: ClassEntity
): Boolean {
    if (shared.id >= 0L || !shared.isPublished || owned.id <= 0L) return false
    if (shared.ownerUid.isBlank() || owned.ownerUid.isBlank() || shared.ownerUid != owned.ownerUid) return false
    fun norm(value: String) = value.trim().lowercase()
        .replace('ي', 'ی').replace('ك', 'ک').replace('ى', 'ی')
        .replace(Regex("[\\u200c\\u200d]"), "")
        .replace(Regex("\\s+"), " ")
    val sameTextIdentity =
        listOf(shared.name, shared.teacherName, shared.term).map(::norm) ==
            listOf(owned.name, owned.teacherName, owned.term).map(::norm)
    // Older shared-materials records may not contain classDateMillis and are
    // imported as 0. Treat that value as unknown, but never ignore a conflict
    // when both records carry an actual class date.
    val dateCompatible = shared.classDateMillis <= 0L || owned.classDateMillis <= 0L ||
        shared.classDateMillis == owned.classDateMillis
    return sameTextIdentity && dateCompatible
}


/** Combines an owned class's local sessions with its read-only published mirror.
 * Matching copies are represented once, preferring the richer record; unmatched
 * published sessions remain visible and retain their original read-only IDs.
 */
internal fun mergePublishedMirrorSessions(
    localSessions: List<LectureEntity>,
    sharedSessions: List<LectureEntity>
): List<LectureEntity> {
    fun normalize(value: String) = value.trim().lowercase()
        .replace('ي', 'ی').replace('ك', 'ک').replace('ى', 'ی')
        .replace(Regex("[\\u200c\\u200d]"), "")
        .replace(Regex("\\s+"), " ")
    fun identity(lecture: LectureEntity) = listOf(
        normalize(lecture.title), normalize(lecture.courseName), lecture.dateMillis.toString()
    ).joinToString("|")
    fun contentScore(lecture: LectureEntity) =
        lecture.originalTranscript.length + lecture.transcript.length +
            (lecture.aiSummary?.length ?: 0) + (lecture.aiKeyPoints?.length ?: 0) +
            lecture.tags.length + (lecture.audioUrl?.length ?: 0) +
            (lecture.audioFilePath?.length ?: 0)

    // Pair copies one-to-one. Multiple independent sessions with the same title,
    // course, and date must remain separate rather than being collapsed together.
    val remainingShared = sharedSessions.toMutableList()
    val mergedLocal = localSessions.map { local ->
        val matchIndex = remainingShared.indexOfFirst { identity(it) == identity(local) }
        if (matchIndex < 0) {
            local
        } else {
            val shared = remainingShared.removeAt(matchIndex)
            if (contentScore(shared) > contentScore(local)) shared else local
        }
    }
    return mergedLocal + remainingShared
}

private const val UNFILED_TEACHERS_KEY = "__unfiled_teachers__"

private data class TeacherFolderRow(
    val key: String,
    val title: String,
    val classes: List<ClassEntity>,
    val unfiled: Boolean = false
)

private fun teacherFolderPrefs(context: Context, uid: String) =
    context.getSharedPreferences("teacher_folders_local_$uid", Context.MODE_PRIVATE)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeacherFoldersScreen(
    viewModel: MainViewModel,
    userRole: UserRole,
    onOpenTeacher: (String, String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val uid = AuthPreferences.currentUid(context).orEmpty().ifBlank { "local" }
    val prefs = remember(uid) { teacherFolderPrefs(context, uid) }
    val allClasses by viewModel.repository.allClasses.collectAsState(initial = emptyList())
    val allCourses by viewModel.repository.allCoursesDetailed.collectAsState(initial = emptyList())
    val allLectures by viewModel.repository.allLectures.collectAsState(initial = emptyList())
    val syncStatus by viewModel.studentMaterialsSyncStatus.collectAsState()
    val canManage = userRole == UserRole.TEACHER || AuthPreferences.isPrimaryTeacher(context)
    val studentReady = canManage || (
        syncStatus != "مطالب آنلاین هنوز بررسی نشده‌اند." &&
        !syncStatus.contains("در حال دریافت") &&
        !syncStatus.contains("دریافت خودکار مطالب انجام نشد")
    )
    LaunchedEffect(userRole) {
        if (userRole == UserRole.STUDENT) viewModel.startStudentMaterialsSync()
        else viewModel.syncPublishedMaterialsForTeacher()
    }

    var hiddenKeys by remember(uid) { mutableStateOf(prefs.getStringSet("hidden_keys", emptySet())?.toSet().orEmpty()) }
    var deletedKeys by remember(uid) { mutableStateOf(prefs.getStringSet("deleted_keys", emptySet())?.toSet().orEmpty()) }
    var showHidden by remember { mutableStateOf(false) }
    var folderToDelete by remember { mutableStateOf<TeacherFolderRow?>(null) }
    val scope = rememberCoroutineScope()

    val visibleClasses = remember(allClasses, allCourses, allLectures, canManage, studentReady, uid) {
        if (!canManage) {
            if (studentReady) allClasses.filter { it.id < 0L && it.isPublished }
            else emptyList()
        } else {
            val owned = allClasses.filter { it.id > 0L && (it.ownerUid == uid || it.ownerUid.isBlank()) }
            val foreignPositive = allClasses.filter { it.id > 0L && it.ownerUid.isNotBlank() && it.ownerUid != uid }
            val shared = allClasses.filter { candidate -> candidate.id < 0L && candidate.isPublished &&
                owned.none { local -> isPublishedMirrorOfOwnedClass(candidate, local) }
            }
            owned + foreignPositive + shared
        }
    }

    val rows = remember(visibleClasses, deletedKeys, hiddenKeys, showHidden, uid) {
        val groups = visibleClasses.groupBy { teacherFolderKey(it, uid) }
        val teacherRows = groups.entries
            .filter { it.key !in deletedKeys }
            .map { (key, classes) ->
                TeacherFolderRow(
                    key = key,
                    title = classes.firstOrNull { it.teacherName.isNotBlank() }?.teacherName
                        ?: if (key == uid) "کلاس‌های من" else key.removePrefix("name:"),
                    classes = classes
                )
            }
            .toMutableList()

        // Always provide the signed-in teacher a route to create their first class.
        // This is a virtual folder, so it cannot be deleted like a real teacher group.
        if (canManage && uid.isNotBlank() && teacherRows.none { it.key == uid }) {
            teacherRows.add(
                TeacherFolderRow(
                    key = uid,
                    title = AuthPreferences.currentName(context).ifBlank { "کلاس‌های من" },
                    classes = emptyList()
                )
            )
        }
        val visibleTeacherRows = teacherRows
            .filter { showHidden || it.key !in hiddenKeys }
            .sortedBy { it.title.lowercase() }
        val unfiledClasses = visibleClasses.filter { teacherFolderKey(it, uid) in deletedKeys }
        val result = visibleTeacherRows.toMutableList()
        if (unfiledClasses.isNotEmpty()) {
            result.add(0, TeacherFolderRow(UNFILED_TEACHERS_KEY, "بدون پوشه", unfiledClasses, true))
        }
        result
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("پوشه‌های استادان", fontWeight = FontWeight.Bold)
                        Text(
                            if (canManage) "کلاس‌های خود و مطالب منتشرشده" else "استادان و کلاس‌های منتشرشده",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "بازگشت")
                    }
                },
                actions = {
                    if (canManage) {
                        TextButton(onClick = {
                            onOpenTeacher(uid, AuthPreferences.currentName(context).ifBlank { "کلاس‌های من" })
                        }) {
                            Text("کلاس جدید +")
                        }
                    }
                    TextButton(onClick = { showHidden = !showHidden }) {
                        Text(if (showHidden) "پنهان‌ها" else "نمایش پنهان‌ها")
                    }
                }
            )
        }
    ) { padding ->
        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (!studentReady && !canManage) "در حال دریافت فهرست استادان…" else "هنوز پوشه‌ای برای نمایش وجود ندارد.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(rows, key = { it.key }) { row ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenTeacher(row.key, row.title) }.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(row.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${row.classes.size} کلاس",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!row.unfiled) {
                                IconButton(onClick = {
                                    if (row.key in hiddenKeys) {
                                        hiddenKeys = hiddenKeys - row.key
                                    } else {
                                        hiddenKeys = hiddenKeys + row.key
                                    }
                                    prefs.edit().putStringSet("hidden_keys", hiddenKeys).apply()
                                }) {
                                    Icon(
                                        if (row.key in hiddenKeys) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                        contentDescription = if (row.key in hiddenKeys) "نمایش پوشه" else "پنهان‌کردن پوشه"
                                    )
                                }
                                if (row.key != uid) {
                                    IconButton(onClick = { folderToDelete = row }) {
                                        Icon(Icons.Default.Delete, contentDescription = "حذف پوشه")
                                    }
                                }
                            }
                        }
                    }
                }
                if (deletedKeys.isNotEmpty()) {
                    item {
                        OutlinedButton(
                            onClick = {
                                deletedKeys = emptySet()
                                prefs.edit().putStringSet("deleted_keys", emptySet()).apply()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("بازگردانی پوشه‌های حذف‌شده") }
                    }
                }
            }
        }
    }

    folderToDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { folderToDelete = null },
            title = { Text("حذف پوشهٔ «${row.title}»؟") },
            text = {
                Text("فقط پوشه حذف می‌شود؛ کلاس‌ها، جلسات، متن‌ها و فایل‌های صوتی باقی می‌مانند و در «بدون پوشه» نمایش داده می‌شوند. این کار انتشار کلاس را تغییر نمی‌دهد.")
            },
            confirmButton = {
                TextButton(onClick = {
                    // A folder deletion only changes placement; it never deletes classes or sessions.
                    scope.launch {
                        val classDao = AppDatabase.getDatabase(context).classDao()
                        row.classes
                            .filter { it.id > 0L && (it.ownerUid == uid || it.ownerUid.isBlank()) }
                            .forEach { clazz -> classDao.update(clazz.copy(folderId = null)) }
                    }
                    deletedKeys = deletedKeys + row.key
                    hiddenKeys = hiddenKeys - row.key
                    prefs.edit()
                        .putStringSet("deleted_keys", deletedKeys)
                        .putStringSet("hidden_keys", hiddenKeys)
                        .apply()
                    folderToDelete = null
                }) { Text("حذف پوشه") }
            },
            dismissButton = { TextButton(onClick = { folderToDelete = null }) { Text("انصراف") } }
        )
    }
}
