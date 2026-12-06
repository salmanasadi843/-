package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.data.local.LectureEntity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClassSessionsScreen(
    classId: Long,
    viewModel: MainViewModel,
    userRole: UserRole,
    onOpenSession: (Long) -> Unit,
    onNewSession: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val allLectures by viewModel.repository.allLectures.collectAsState(initial = emptyList())
    val allCourses by viewModel.repository.allCoursesDetailed.collectAsState(initial = emptyList())
    val allClasses by viewModel.repository.allClasses.collectAsState(initial = emptyList())
    var className by remember { mutableStateOf("کلاس") }
    var teacherName by remember { mutableStateOf("") }
    var classOwnerUid by remember { mutableStateOf("") }
    val currentOwnerUid = AuthPreferences.currentUid(context).orEmpty()
    var showDeleteDialog by remember { mutableStateOf<LectureEntity?>(null) }
    var moveSessionDialog by remember { mutableStateOf<LectureEntity?>(null) }
    val destinationClasses = remember(allClasses, classId, currentOwnerUid) {
        allClasses.filter {
            it.id > 0L && it.id != classId && it.ownerUid == currentOwnerUid &&
                currentOwnerUid.isNotBlank()
        }.sortedBy { it.name }
    }
    val canManageSessions = (userRole == UserRole.TEACHER || AuthPreferences.isPrimaryTeacher(context)) &&
        classId > 0L && classOwnerUid == currentOwnerUid && currentOwnerUid.isNotBlank()

    LaunchedEffect(classId) {
        viewModel.repository.getClass(classId)?.let {
            className = it.name
            teacherName = it.teacherName
            classOwnerUid = it.ownerUid
        }
    }

    val currentClass = remember(allClasses, classId) {
        allClasses.firstOrNull { it.id == classId }
    }
    val mirrorClasses = remember(allClasses, currentClass) {
        val owned = currentClass
        if (owned == null || owned.id <= 0L || owned.ownerUid.isBlank()) emptyList()
        else allClasses.filter { isPublishedMirrorOfOwnedClass(it, owned) }
    }
    val mirrorClassIds = remember(mirrorClasses) { mirrorClasses.map { it.id }.toSet() }
    val localCourseIdsForClass = remember(allCourses, classId) {
        allCourses.filter { it.classId == classId }.map { it.id }.toSet()
    }
    val sharedCourseIdsForClass = remember(allCourses, mirrorClassIds) {
        allCourses.filter { it.classId in mirrorClassIds }.map { it.id }.toSet()
    }
    val localSessions = remember(allLectures, classId, localCourseIdsForClass) {
        allLectures.filter {
            it.classId == classId || (it.classId == null && it.courseId in localCourseIdsForClass)
        }
    }
    val sharedSessions = remember(allLectures, mirrorClassIds, sharedCourseIdsForClass) {
        allLectures.filter {
            it.classId in mirrorClassIds ||
                (it.classId == null && it.courseId in sharedCourseIdsForClass)
        }
    }
    fun sessionIdentity(lecture: LectureEntity): String {
        fun norm(value: String) = value.trim().lowercase()
            .replace('ي', 'ی').replace('ك', 'ک').replace('ى', 'ی')
            .replace(Regex("[\\u200c\\u200d]"), "")
            .replace(Regex("\\s+"), " ")
        return listOf(norm(lecture.title), norm(lecture.courseName), lecture.dateMillis.toString())
            .joinToString("|")
    }
    fun contentScore(lecture: LectureEntity): Int =
        lecture.originalTranscript.length + lecture.transcript.length +
            (lecture.aiSummary?.length ?: 0) + (lecture.aiKeyPoints?.length ?: 0) +
            lecture.tags.length + (lecture.audioUrl?.length ?: 0) +
            (lecture.audioFilePath?.length ?: 0)
    val classSessions = remember(localSessions, sharedSessions) {
        val remainingShared = sharedSessions.groupBy(::sessionIdentity)
            .mapValues { (_, copies) -> copies.maxByOrNull(::contentScore)!! }
            .toMutableMap()
        val mergedLocal = localSessions.map { local ->
            val shared = remainingShared.remove(sessionIdentity(local))
            if (shared != null && contentScore(shared) > contentScore(local)) shared else local
        }
        mergedLocal + remainingShared.values
    }
    fun isLocalSession(lecture: LectureEntity): Boolean =
        lecture.classId == classId ||
            (lecture.classId == null && lecture.courseId in localCourseIdsForClass)
    val manageableSessions = remember(classSessions, classId, localCourseIdsForClass) {
        classSessions.filter(::isLocalSession)
    }
    // Keep legacy date-based order unless a manual order was saved locally.
    val sessions = if (classSessions.any { it.sortOrder != 0 }) {
        classSessions.sortedWith(
            compareBy<LectureEntity> { if (it.sortOrder == 0) Int.MAX_VALUE else it.sortOrder }
                .thenByDescending { it.dateMillis }
        )
    } else {
        classSessions.sortedByDescending { it.dateMillis }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(className, fontWeight = FontWeight.Bold)
                        if (teacherName.isNotBlank()) {
                            Text("استاد: " + teacherName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "بازگشت") }
                }
            )
        },
        floatingActionButton = {
            if (canManageSessions) {
                ExtendedFloatingActionButton(
                    onClick = onNewSession,
                    icon = { Icon(Icons.Default.Add, null) },
                    text = { Text("جلسه جدید") },
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary
                )
            }
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column {
                    Text("جلسات کلاس", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        if (sessions.isEmpty()) "هنوز جلسه‌ای ثبت نشده است." else sessions.size.toString() + " جلسه — جدیدترین جلسه در ابتدا",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (sessions.isEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth(), RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.CalendarToday, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(42.dp))
                            Spacer(Modifier.height(12.dp))
                            Text(if (canManageSessions) "جلسه اول را ایجاد کنید" else "هنوز جلسه‌ای برای مطالعه وجود ندارد", fontWeight = FontWeight.Bold)
                            if (canManageSessions) {
                                Spacer(Modifier.height(5.dp))
                                Text("عنوان و تاریخ جلسه را ثبت کنید و سپس صوت و متن را اضافه کنید.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            items(sessions, key = { it.id }) { lecture ->
                Card(
                    Modifier.fillMaxWidth().clickable { onOpenSession(lecture.id) },
                    RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(1.dp)
                ) {
                    Row(Modifier.fillMaxWidth().padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(Modifier.size(50.dp), RoundedCornerShape(15.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("جلسه", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Spacer(Modifier.width(13.dp))
                        Column(Modifier.weight(1f)) {
                            Text(lecture.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(5.dp))
                            Text(PersianDateUtils.format(lecture.dateMillis), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (lecture.audioFilePath != null || !lecture.audioUrl.isNullOrBlank()) {
                                Spacer(Modifier.height(5.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.AudioFile, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("صوت موجود", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        val canManageLecture = canManageSessions && isLocalSession(lecture)
                        if (canManageLecture) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                IconButton(
                                    enabled = manageableSessions.indexOfFirst { it.id == lecture.id } > 0,
                                    onClick = {
                                        val reordered = manageableSessions.toMutableList()
                                        val index = reordered.indexOfFirst { it.id == lecture.id }
                                        if (index > 0) {
                                            val previous = reordered[index - 1]
                                            reordered[index - 1] = reordered[index]
                                            reordered[index] = previous
                                            viewModel.reorderClassSessions(classId, reordered.map { it.id })
                                        }
                                    }
                                ) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "افزایش اولویت جلسه") }
                                IconButton(
                                    enabled = manageableSessions.indexOfFirst { it.id == lecture.id } < manageableSessions.lastIndex,
                                    onClick = {
                                        val reordered = manageableSessions.toMutableList()
                                        val index = reordered.indexOfFirst { it.id == lecture.id }
                                        if (index in 0 until reordered.lastIndex) {
                                            val next = reordered[index + 1]
                                            reordered[index + 1] = reordered[index]
                                            reordered[index] = next
                                            viewModel.reorderClassSessions(classId, reordered.map { it.id })
                                        }
                                    }
                                ) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "کاهش اولویت جلسه") }
                                TextButton(
                                    onClick = { moveSessionDialog = lecture },
                                    enabled = destinationClasses.isNotEmpty()
                                ) { Text("انتقال") }
                                IconButton(onClick = { showDeleteDialog = lecture }) {
                                    Icon(Icons.Default.Delete, contentDescription = "حذف جلسه")
                                }
                            }
                        }
                        } else if (canManageSessions) {
                            Text(
                                "جلسه منتشرشده • فقط مشاهده",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                }
            }
        }
    }

    moveSessionDialog?.let { lecture ->
        AlertDialog(
            onDismissRequest = { moveSessionDialog = null },
            title = { Text("انتقال جلسه به کلاس دیگر") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("جلسه «${lecture.title}» به کدام کلاس منتقل شود؟")
                    if (destinationClasses.isEmpty()) {
                        Text(
                            "کلاس مقصد دیگری برای این استاد وجود ندارد.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        destinationClasses.forEach { target ->
                            TextButton(
                                onClick = {
                                    viewModel.moveLectureToClass(lecture.id, target.id) {
                                        moveSessionDialog = null
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(target.name, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                    Text(
                        "متن اصلی، متن ویرایش‌شده، خلاصه، نکات، آزمونک و پیوند صوتی جلسه حفظ می‌شود.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { moveSessionDialog = null }) { Text("انصراف") }
            }
        )
    }

    showDeleteDialog?.let { lecture ->
        AlertDialog(
            onDismissRequest = { showDeleteDialog = null },
            title = { Text("حذف جلسه") },
            text = { Text("آیا جلسه «" + lecture.title + "» حذف شود؟") },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteLecture(lecture.id) { showDeleteDialog = null } }) {
                    Text("حذف", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { showDeleteDialog = null }) { Text("انصراف") } }
        )
    }
}
