package com.javateacher.ui

import android.Manifest
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.javateacher.TeacherViewModel
import com.javateacher.core.*
import java.time.LocalDate

@Composable
internal fun SettingsPage(
    model: TeacherViewModel,
    state: LearningState,
    onMarks: () -> Unit,
    onLevel: () -> Unit,
    onDiagnostic: () -> Unit,
    onReset: () -> Unit,
) {
    val context = LocalContext.current
    val settings = state.settings
    val course = state.course
    val restore by model.restorePending.collectAsStateWithLifecycle()
    val unlockPending by model.unlockPending.collectAsStateWithLifecycle()
    val unlockBusy by model.unlockBusy.collectAsStateWithLifecycle()
    val unlockError by model.unlockError.collectAsStateWithLifecycle()
    val olderCourse by model.olderCoursePending.collectAsStateWithLifecycle()
    var reset by rememberSaveable { mutableStateOf(false) }
    var exportPrompt by rememberSaveable { mutableStateOf(false) }
    var encryptedExport by rememberSaveable { mutableStateOf(false) }
    var archivePrompt by rememberSaveable { mutableStateOf(false) }
    var editGoal by rememberSaveable { mutableStateOf(false) }
    var editTime by rememberSaveable { mutableStateOf(false) }
    var notificationsEnabled by remember { mutableStateOf(context.notificationsEnabled()) }
    LifecycleResumeEffect(context) {
        notificationsEnabled = context.notificationsEnabled()
        onPauseOrDispose {}
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsEnabled = granted && context.notificationsEnabled()
    }
    val openCourse = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::importCourse) }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::stageRestore) }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json"), model::finishExport)
    val saveEncryptedBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream"), model::finishExport)
    val saveArchive = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(model::exportArchive) }
    val fileTypes = arrayOf("application/json", "text/plain", "application/octet-stream")

    Page {
        if (course != null) {
            Heading("Обучение")
            SettingsGroup(1) {
                SettingsRow("Дневная цель", "${settings.dailyGoal} попыток") { editGoal = true }
                SettingsDivider()
                SettingsRow("Уровень", course.levels.find { it.id == settings.levelId }?.title ?: "Выберите уровень", onClick = onLevel)
                SettingsDivider()
                SettingsRow("Входная диагностика", when {
                    state.diagnostic?.finished == false -> "Продолжить тест"
                    state.lastDiagnostic != null || state.diagnostic?.finished == true -> "Результат и повторное прохождение"
                    else -> "Определить свой уровень"
                }, onClick = onDiagnostic)
                SettingsDivider()
                SettingsRow("Заметки и отмеченные вопросы", onClick = onMarks)
            }

            Heading("Напоминания")
            SettingsGroup(2) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(
                        value = settings.reminderEnabled,
                        role = Role.Switch,
                        onValueChange = { enable ->
                            model.changeReminder(enable)
                            notificationsEnabled = context.notificationsEnabled()
                            if (enable && !notificationsEnabled && Build.VERSION.SDK_INT >= 33) {
                                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                    ).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Напоминать о повторении", style = MaterialTheme.typography.titleMedium)
                        Text("Уведомление приходит, когда есть доступные задания.", style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(
                        checked = settings.reminderEnabled,
                        onCheckedChange = null,
                    )
                }
                if (settings.reminderEnabled && !notificationsEnabled) {
                    Text(
                        "Android блокирует уведомления. Очередь доступна в разделе «Повторение».",
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                SettingsDivider()
                SettingsRow("Время напоминания", "%02d:%02d".format(russian, settings.reminderHour, settings.reminderMinute)) {
                    editTime = true
                }
            }
        }

        Heading("Файлы")
        course?.let { Muted("Выпуск курса: ${it.releaseVersion}") }
        if (state.backupArchiveOnly) {
            Text("Старая история превышает безопасный предел резервной копии. Доступен архивный JSON для сохранения всех данных; прямое восстановление большого архива в приложении не поддерживается.", color = MaterialTheme.colorScheme.error)
        } else if (state.backupNearLimit) {
            Text("Объём прогресса приближается к пределу резервной копии. Сохраните копию заранее и при необходимости удалите ненужные заметки. Не сбрасывайте прогресс без резервной копии.",
                color = MaterialTheme.colorScheme.error)
        }
        SettingsGroup(3) {
            SettingsRow("Импортировать курс") { openCourse.launch(fileTypes) }
            SettingsDivider()
            if (state.backupArchiveOnly) {
                SettingsRow("Экспортировать архив истории", enabled = course != null) { archivePrompt = true }
            } else {
                SettingsRow("Экспортировать прогресс", enabled = course != null) { exportPrompt = true }
            }
            SettingsDivider()
            SettingsRow("Восстановить прогресс", enabled = course != null) { openBackup.launch(fileTypes) }
        }
        if (course == null) Muted("Загрузите курс, чтобы сохранить или восстановить прогресс.")
        HorizontalDivider(Modifier.padding(top = 8.dp))
        TextButton(onClick = { reset = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Сбросить локальный прогресс", color = MaterialTheme.colorScheme.error)
        }
    }

    if (exportPrompt) {
        AlertDialog(
            onDismissRequest = { exportPrompt = false },
            title = { Text("Защита резервной копии") },
            text = { Text("Копия включает ваши ответы, заметки и историю обучения. Обычный JSON читается любым редактором и не защищает данные. Вы можете сохранить его в приватном месте или зашифровать паролем.") },
            confirmButton = { TextButton(onClick = { exportPrompt = false; encryptedExport = true }) { Text("С паролем") } },
            dismissButton = { TextButton(onClick = {
                exportPrompt = false
                model.prepareExport(null)
                saveBackup.launch("java-teacher-${LocalDate.now()}.json")
            }) { Text("Открытый JSON") } },
        )
    }
    if (encryptedExport) {
        PasswordDialog("Пароль резервной копии", confirm = true, onDismiss = { encryptedExport = false }) { password ->
            encryptedExport = false
            model.prepareExport(password)
            saveEncryptedBackup.launch("java-teacher-${LocalDate.now()}.jtb")
        }
    }
    if (archivePrompt) {
        AlertDialog(
            onDismissRequest = { archivePrompt = false },
            title = { Text("Сохранить архив истории") },
            text = { Text("Архив содержит все данные в открытом JSON. Храните файл приватно. Архив слишком велик для безопасного восстановления напрямую на устройстве; не удаляйте исходный прогресс, пока не подготовите совместимую копию.") },
            confirmButton = { TextButton(onClick = {
                archivePrompt = false
                saveArchive.launch("java-teacher-archive-${LocalDate.now()}.json")
            }) { Text("Сохранить архив") } },
            dismissButton = { TextButton(onClick = { archivePrompt = false }) { Text("Отмена") } },
        )
    }
    if (unlockPending) {
        PasswordDialog("Открыть зашифрованную копию", confirm = false, busy = unlockBusy, error = unlockError,
            onDismiss = model::dismissRestore, onSave = model::unlockBackup)
    }
    olderCourse?.let { preview ->
        AlertDialog(
            onDismissRequest = model::dismissOlderCourse,
            title = { Text("Переключиться на предыдущий выпуск?") },
            text = { Text("Установлен выпуск ${preview.installedRelease}, а выбран файл выпуска ${preview.importedRelease}. Прогресс по известным ID сохранится; содержимое и доступность заданий могут измениться. Позднее можно повторно импортировать новый выпуск.") },
            confirmButton = { TextButton(onClick = model::confirmOlderCourse) { Text("Переключить выпуск") } },
            dismissButton = { TextButton(onClick = model::dismissOlderCourse) { Text("Отмена") } },
        )
    }

    if (editGoal) GoalDialog(settings.dailyGoal, { editGoal = false }) {
        model.changeDailyGoal(it)
        editGoal = false
    }
    if (editTime) {
        val theme = if (isSystemInDarkTheme()) android.R.style.Theme_Material_Dialog_Alert
            else android.R.style.Theme_Material_Light_Dialog_Alert
        DisposableEffect(context, theme) {
            val dialog = TimePickerDialog(
                context, theme,
                { _, hour, minute -> model.changeReminderTime(hour, minute) },
                settings.reminderHour, settings.reminderMinute, true,
            )
            dialog.setOnDismissListener { editTime = false }
            dialog.show()
            onDispose {
                dialog.setOnDismissListener(null)
                dialog.dismiss()
            }
        }
    }
    restore?.let { preview ->
        AlertDialog(
            onDismissRequest = model::dismissRestore,
            title = { Text("Восстановить прогресс?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Файл заменит текущий прогресс, заметки и настройки на этом устройстве.")
                    if (preview.differentRelease || preview.missingTaskCount > 0) {
                        Text(
                            "Копия сделана с выпуском ${preview.courseReleaseVersion}. Недоступных заданий: " +
                                "${preview.missingTaskCount}. История сохранится. Для практики понадобится соответствующий курс.",
                        )
                    }
                    if (preview.unverifiedHistoryCount > 0) {
                        Text("Исторических записей без подтверждения текущим курсом: ${preview.unverifiedHistoryCount}. Они будут сохранены как история, а не как независимо проверенные ответы.")
                    }
                }
            },
            confirmButton = { TextButton(onClick = model::confirmRestore) { Text("Восстановить") } },
            dismissButton = { TextButton(onClick = model::dismissRestore) { Text("Отмена") } },
        )
    }
    if (reset) {
        AlertDialog(
            onDismissRequest = { reset = false },
            title = { Text("Сбросить прогресс?") },
            text = { Text("Попытки, очередь, диагностика, заметки и настройки будут удалены. Курс останется доступен.") },
            confirmButton = {
                TextButton(onClick = {
                    model.run(onSuccess = { reset = false; onReset() }) { resetProgress() }
                }) { Text("Сбросить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { reset = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun PasswordDialog(title: String, confirm: Boolean, busy: Boolean = false, error: String? = null,
    onDismiss: () -> Unit, onSave: (CharArray) -> Unit) {
    // Never place passwords in rememberSaveable or in a persisted UI route.
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    val valid = password.length in 8..1024 && (!confirm || password == repeated)
    fun submit() {
        val value = password.toCharArray()
        password = ""
        repeated = ""
        onSave(value)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(password, { password = it.take(1024) }, enabled = !busy, label = { Text("Пароль") },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true)
                if (confirm) {
                    OutlinedTextField(repeated, { repeated = it.take(1024) }, label = { Text("Повторите пароль") },
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true, isError = repeated.isNotEmpty() && repeated != password)
                    Muted("Используйте длинный уникальный пароль, не менее 8 символов. Без него восстановление невозможно.")
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = ::submit, enabled = valid && !busy) { Text(if (confirm) "Создать копию" else "Открыть") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun SettingsGroup(tone: Int, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = levelTone(tone), contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun SettingsRow(title: String, detail: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val ink = LocalContentColor.current
    CompositionLocalProvider(LocalContentColor provides ink.copy(alpha = if (enabled) 1f else 0.38f)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
            Chevron()
        }
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = LocalContentColor.current.copy(alpha = 0.14f))
}

private fun Context.notificationsEnabled() = getSystemService(NotificationManager::class.java).areNotificationsEnabled()

@Composable
private fun GoalDialog(goal: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var value by rememberSaveable { mutableStateOf(goal.toString()) }
    val updated = value.toIntOrNull()?.takeIf { it in 1..1000 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Дневная цель") },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.filter(Char::isDigit).take(4) },
                label = { Text("Попыток в день") },
                supportingText = { Text("От 1 до 1000") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                isError = updated == null,
            )
        },
        confirmButton = { TextButton(onClick = { updated?.let(onSave) }, enabled = updated != null) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun MarksPage(course: Course, state: LearningState, onNote: (String) -> Unit, onTask: (Task) -> Unit) {
    val tasks = course.tasks.associateBy { it.id }
    val marks = state.notes.filterValues { it.marked || it.text.isNotBlank() }.entries.toList()
    LazyPage {
        if (marks.isEmpty()) item { Muted("Здесь появятся заметки и вопросы с отметкой, поставленной во время практики.") }
        items(marks, key = { it.key }) { (id, note) ->
            val task = tasks[id]
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(task?.prompt ?: "Задание из другого выпуска", style = MaterialTheme.typography.titleMedium)
                if (note.marked) Muted("Отмеченный вопрос")
                if (note.text.isNotBlank()) Text(note.text, maxLines = 4)
                if (task != null) SecondaryAction("Открыть вопрос") { onTask(task) }
                else Muted("Задание недоступно в текущем выпуске курса.")
                SecondaryAction("Редактировать заметку") { onNote(id) }
                HorizontalDivider()
            }
        }
    }
}

@Composable
internal fun NotePage(
    model: TeacherViewModel,
    course: Course,
    state: LearningState,
    id: String,
    onBack: () -> Unit,
) {
    val task = course.tasks.find { it.id == id }
    val note = state.notes[id]
    if (task == null && note == null) {
        MissingTask(onBack)
        return
    }
    var text by rememberSaveable(id) { mutableStateOf(note?.text.orEmpty()) }
    var marked by rememberSaveable(id) { mutableStateOf(note?.marked == true) }
    var saving by remember { mutableStateOf(false) }
    Page {
        Title(task?.prompt ?: "Задание из другого выпуска")
        OutlinedTextField(value = text, onValueChange = { if (!saving) text = it.take(LearningRules.MAX_NOTE_LENGTH) },
            modifier = Modifier.fillMaxWidth(), enabled = !saving, label = { Text("Заметка") }, minLines = 4, maxLines = 12)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(marked, enabled = !saving, role = Role.Switch, onValueChange = { if (!saving) marked = it }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Отметить вопрос", modifier = Modifier.weight(1f))
            Switch(
                checked = marked, onCheckedChange = null, enabled = !saving,
            )
        }
        PrimaryAction("Сохранить заметку", enabled = !saving) {
            if (!saving) {
                saving = true
                val submittedText = text
                val submittedMark = marked
                model.run(onSuccess = onBack, onComplete = { saving = false }) { saveNote(id, submittedText, submittedMark) }
            }
        }
    }
}
