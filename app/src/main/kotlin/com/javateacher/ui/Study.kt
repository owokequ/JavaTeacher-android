package com.javateacher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.javateacher.TeacherViewModel
import com.javateacher.core.*

@Composable
internal fun StudyPage(
    model: TeacherViewModel,
    state: LearningState,
    course: Course,
    onCatalog: () -> Unit,
    onNextTopic: (String) -> Unit,
    onNote: (String) -> Unit,
) {
    val session = state.session
    val current = session?.step
    val task = course.tasks.find { it.id == current?.taskId }
    val sessionTopic = course.topics.find { it.id == session?.topicId }
    val taskTopic = course.topics.find { it.id == task?.topicId }
    val levelOrder = course.levels.associate { it.id to it.order }
    val topics = course.topics.sortedWith(compareBy({ levelOrder[it.levelId] }, { it.order }))
    val nextTopic = sessionTopic?.let { topics.getOrNull(topics.indexOf(it) + 1) }
    val pendingDraft by model.pendingDraft.collectAsStateWithLifecycle()
    val draftFailed by model.draftFailed.collectAsStateWithLifecycle()
    val actionActive by model.actionActive.collectAsStateWithLifecycle()
    var endPrompt by rememberSaveable { mutableStateOf(false) }
    if (endPrompt) {
        AlertDialog(
            onDismissRequest = { endPrompt = false },
            title = { Text("Завершить занятие?") },
            text = { Text("Незакрытые повторения из этого занятия можно будет выполнить со следующего дня.") },
            confirmButton = {
                TextButton(onClick = {
                    model.run(onSuccess = { endPrompt = false }) { endStudy() }
                }) { Text("Завершить") }
            },
            dismissButton = { TextButton(onClick = { endPrompt = false }) { Text("Продолжить") } },
        )
    }

    Page(current?.id ?: session?.finished) {
        when {
            session?.finished == true -> {
                StudySummary(2) {
                    Mascot(Modifier.width(112.dp))
                    Title("Занятие завершено")
                    Text("Разобрано заданий: ${session.completedTaskIds.distinct().size}")
                }
                nextTopic?.let { PrimaryAction("Следующая тема: ${it.title}") { onNextTopic(it.id) } }
                SecondaryAction("Открыть каталог", onClick = onCatalog)
            }
            current == null || task == null -> {
                StudySummary(3) {
                    Title("Следующее задание")
                    Text("Откройте следующее доступное задание.")
                }
                PrimaryAction("Продолжить") { model.run { continueStudy() } }
                SecondaryAction("Открыть каталог", onClick = onCatalog)
            }
            else -> key(current.id) {
                val note = state.notes[task.id]
                StudySummary(task.format.ordinal + 1) {
                    Prompt(task.prompt, task.jdk)
                    Text(
                        listOfNotNull(taskTopic?.title, task.format.label(), (state.statuses[task.id] ?: TaskStatus.NEW).label())
                            .joinToString(" · "),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                task.code?.let { CodeBlock(it) }
                if (current.phase == StepPhase.RESULT) {
                    ResultContent(task, current)
                    PrimaryAction("Следующее задание") { model.run { continueStudy() } }
                } else {
                    when (task.format) {
                        TaskFormat.QUIZ -> {
                            var option by rememberSaveable { mutableStateOf<Int?>(null) }
                            OptionList(task.options, option) { option = it }
                            PrimaryAction("Проверить ответ", option != null) {
                                val selected = option ?: return@PrimaryAction
                                model.run { answer(current.id, selectedOption = selected) }
                            }
                        }
                        TaskFormat.CARD -> if (current.phase == StepPhase.QUESTION) {
                            PrimaryAction("Открыть ответ") { model.run { reveal(current.id) } }
                        } else {
                            AnswerContent(task)
                            Heading("Самопроверка")
                            PrimaryAction("Вспомнил") { model.run { answer(current.id, rating = Rating.CORRECT) } }
                            SecondaryAction("Не вспомнил") { model.run { answer(current.id, rating = Rating.INCORRECT) } }
                        }
                        TaskFormat.FREE -> {
                            val draft = pendingDraft?.takeIf { it.stepId == current.id }?.text ?: current.draft
                            if (current.phase == StepPhase.QUESTION) {
                                OutlinedTextField(
                                    value = draft,
                                    onValueChange = { value -> model.updateDraft(current.id, value) },
                                    enabled = !actionActive,
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Ваш ответ") },
                                    minLines = 4,
                                    maxLines = 12,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                                )
                                if (draftFailed && pendingDraft?.stepId == current.id) {
                                    Text("Черновик не сохранён. Уменьшите его или повторите попытку. Можно отказаться только от несохранённых изменений.", color = MaterialTheme.colorScheme.error)
                                    SecondaryAction("Отменить несохранённые изменения", enabled = !actionActive, onClick = model::discardUnsavedDraft)
                                }
                                PrimaryAction("Сравнить с эталоном", draft.isNotBlank() && !actionActive) { model.run { reveal(current.id) } }
                            } else {
                                if (current.draft.isNotBlank()) {
                                    Heading("Ваш ответ")
                                    CodeBlock(current.draft)
                                }
                                AnswerContent(task)
                                Heading("Самопроверка")
                                PrimaryAction("Верно") { model.run { answer(current.id, rating = Rating.CORRECT) } }
                                SecondaryAction("Частично верно") { model.run { answer(current.id, rating = Rating.PARTIAL) } }
                                SecondaryAction("Неверно") { model.run { answer(current.id, rating = Rating.INCORRECT) } }
                            }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(top = 8.dp))
                SecondaryAction(if (note?.marked == true) "Снять отметку" else "Отметить вопрос") {
                    model.run { saveNote(task.id, note?.text.orEmpty(), note?.marked != true) }
                }
                SecondaryAction(if (note?.text.isNullOrBlank()) "Добавить заметку" else "Редактировать заметку") {
                    onNote(task.id)
                }
                TextButton(onClick = { endPrompt = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Завершить занятие")
                }
            }
        }
    }
}

@Composable
private fun ResultContent(task: Task, step: StudyStep) {
    val requester = remember(step.id) { BringIntoViewRequester() }
    var positioned by remember(requester) { mutableStateOf(false) }
    LaunchedEffect(requester, positioned) {
        if (positioned) requester.bringIntoView()
    }

    val correct = step.rating == Rating.CORRECT
    val title = when (task.format) {
        TaskFormat.QUIZ -> if (correct) "Верно" else "Неверно"
        TaskFormat.CARD -> if (correct) "Вспомнил" else "Не вспомнил"
        TaskFormat.FREE -> when (step.rating) {
            Rating.CORRECT -> "Верно"
            Rating.PARTIAL -> "Частично верно"
            else -> "Неверно"
        }
    }
    StudySummary(
        tone = if (correct) 2 else if (step.rating == Rating.PARTIAL) 1 else 0,
        modifier = Modifier
            .bringIntoViewRequester(requester)
            .onGloballyPositioned { positioned = true }
            .semantics { liveRegion = LiveRegionMode.Polite }
            .then(entranceMotion(lift = 5.dp)),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(if (task.format == TaskFormat.QUIZ) "Автоматическая оценка" else "Самопроверка")
    }
    if (task.format == TaskFormat.QUIZ) {
        step.selectedOption?.let { selected ->
            task.options.getOrNull(selected)?.let {
                Heading("Ваш ответ")
                ReadingText(it)
            }
        }
        task.correctOption?.let { index ->
            task.options.getOrNull(index)?.let {
                Heading("Правильный вариант")
                ReadingText(it)
            }
        }
    } else if (task.format == TaskFormat.FREE && step.draft.isNotBlank()) {
        Heading("Ваш ответ")
        CodeBlock(step.draft)
    }
    AnswerContent(task)
}

@Composable
private fun AnswerContent(task: Task) {
    task.answer?.let {
        Heading(if (task.format == TaskFormat.FREE) "Эталон" else "Ответ")
        ReadingText(it)
    }
    if (task.criteria.isNotEmpty()) Heading("Критерии")
    task.criteria.forEach { criterion -> ReadingText("• $criterion") }
    Heading("Объяснение")
    ReadingText(task.explanation)
}

@Composable
private fun Prompt(text: String, jdk: String?) {
    Text(text, style = MaterialTheme.typography.headlineSmall)
    jdk?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun OptionList(options: List<String>, selected: Int?, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, text ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (selected == index) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .selectable(selected == index, role = Role.RadioButton, onClick = { onSelect(index) })
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected == index, onClick = null)
                    Column(Modifier.weight(1f)) { ReadingText(text) }
                }
            }
        }
    }
}

@Composable
internal fun DiagnosticPage(
    model: TeacherViewModel,
    state: LearningState,
    course: Course,
    onLevel: () -> Unit,
    onAccept: (String) -> Unit,
) {
    val session = state.diagnostic
    val lastSession = state.lastDiagnostic
    val result = session?.takeIf { it.finished } ?: if (session == null) lastSession else null
    val question = course.diagnostics.find { it.id == session?.questionId }
    val index = course.levels.sortedBy { it.order }.indexOfFirst { it.id == session?.levelId }
    Page(question?.id ?: result?.id) {
        when {
            result != null -> {
                val verified = remember(course, result) { PortableFiles.isVerifiedDiagnostic(course, result) }
                val recommendation = course.levels.find { it.id == result.recommendedLevelId }
                val recommendedIndex = course.levels.sortedBy { it.order }.indexOfFirst { it.id == recommendation?.id }
                StudySummary(recommendedIndex.coerceAtLeast(0)) {
                    Title("Результат диагностики")
                    if (!verified) Muted("Исторический результат: ответы нельзя подтвердить по установленному выпуску курса. Пройдите диагностику заново для актуальной рекомендации.")
                    recommendation?.let { Text("${if (verified) "Рекомендуемый" else "Ранее рекомендованный"} уровень: ${it.title}", style = MaterialTheme.typography.titleLarge) }
                    if (verified && result.passedAll) Text("Пройдены все ступени. Начните с углублённой практики.")
                    if (verified) recommendation?.let { PrimaryAction("Начать с этого уровня") { onAccept(it.id) } }
                }
                SecondaryAction("Выбрать другой уровень", onClick = onLevel)
                SecondaryAction("Пройти заново") { model.run { startDiagnostic() } }
                Heading("Разбор по темам")
                course.topics.sortedBy { it.order }.forEach { topic ->
                    val answers = result.answers.filter { it.topicId == topic.id }
                    Text(topic.title, style = MaterialTheme.typography.titleMedium)
                    if (answers.isEmpty()) Muted("Тема не проверялась")
                    else {
                        val correct = answers.count { it.correct }
                        Muted("Верно: $correct из ${answers.size}${if (correct < answers.size) " · Есть ошибки" else ""}")
                        if (verified) answers.filterNot { it.correct }.forEach { answer ->
                            course.diagnostics.find { it.id == answer.questionId }?.let { missed ->
                                ReadingText(missed.prompt)
                                ReadingText(missed.explanation)
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
            question != null -> key(question.id) {
                var selected by rememberSaveable { mutableStateOf<Int?>(null) }
                val step = session?.answers.orEmpty().count { it.levelId == question.levelId } + 1
                StudySummary(index.coerceAtLeast(0)) {
                    Text(
                        "Ступень ${index + 1} из ${course.levels.size} · Вопрос $step из ${LearningRules.DIAGNOSTIC_QUESTIONS_PER_LEVEL}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(LearningRules.DIAGNOSTIC_QUESTIONS_PER_LEVEL) { position ->
                            val color = if (position < step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            Box(Modifier.weight(1f).height(5.dp).background(color, RoundedCornerShape(3.dp)))
                        }
                    }
                }
                Prompt(question.prompt, question.jdk)
                question.code?.let { CodeBlock(it) }
                OptionList(question.options, selected) { selected = it }
                PrimaryAction("Подтвердить ответ", selected != null) {
                    val choice = selected ?: return@PrimaryAction
                    model.run { answerDiagnostic(question.id, choice) }
                }
            }
            else -> {
                StudySummary(3) {
                    Title("Определите свой уровень")
                    Text("Начните с ${LearningRules.DIAGNOSTIC_QUESTIONS_PER_LEVEL} вопросов по основам. " +
                        "Для следующей ступени нужно верных ответов: ${LearningRules.DIAGNOSTIC_REQUIRED_CORRECT}.")
                    Text("Тест сохраняется, если вы выйдете. Его результаты не меняют учебную статистику.")
                }
                PrimaryAction("Начать диагностику") { model.run { startDiagnostic() } }
            }
        }
    }
}

@Composable
private fun StudySummary(
    tone: Int,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        color = levelTone(tone),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
            content = content,
        )
    }
}
