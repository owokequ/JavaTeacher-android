package com.javateacher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.javateacher.core.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal val russian = Locale.forLanguageTag("ru-RU")
private val shortDate = DateTimeFormatter.ofPattern("d MMMM", russian)

internal fun TaskFormat.label() = when (this) {
    TaskFormat.QUIZ -> "Квиз"
    TaskFormat.CARD -> "Карточка"
    TaskFormat.FREE -> "Свободный ответ"
}

internal fun TaskStatus.label() = when (this) {
    TaskStatus.NEW -> "Новый"
    TaskStatus.REVIEW -> "На повторение"
    TaskStatus.CORRECT -> "Отвечен верно"
}

@Composable
internal fun WelcomePage(onBasics: () -> Unit, onDiagnostic: () -> Unit, onLevel: () -> Unit, onSettings: () -> Unit) {
    Page {
        Surface(color = levelTone(1), contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(26.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Mascot(Modifier.align(Alignment.CenterHorizontally).width(168.dp))
                Title("Практикуйте Java")
                Text("Курс Java 25 с примерами и задачами. Выберите, с чего начать.")
            }
        }
        PrimaryAction("Начать с основ", onClick = onBasics)
        SecondaryAction("Определить свой уровень", onClick = onDiagnostic)
        SecondaryAction("Выбрать уровень", onClick = onLevel)
        TextButton(onClick = onSettings, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Настройки и резервная копия")
        }
    }
}

@Composable
internal fun LevelPage(course: Course, currentLevel: String?, onChoose: (String) -> Unit) {
    Page {
        Text("Все темы курса можно открывать вручную.")
        course.levels.sortedBy { it.order }.forEachIndexed { index, level ->
            Surface(
                onClick = { onChoose(level.id) },
                shape = RoundedCornerShape(20.dp),
                color = levelTone(index),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LevelNumber(index)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(level.title, style = MaterialTheme.typography.titleLarge)
                        Text(
                            course.topics.filter { it.levelId == level.id }.sortedBy { it.order }.joinToString(" · ") { it.title },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (currentLevel == level.id) Text("Текущий уровень", style = MaterialTheme.typography.labelLarge)
                    }
                    Chevron()
                }
            }
        }
    }
}

@Composable
internal fun HomePage(
    state: LearningState,
    course: Course,
    statistics: Statistics,
    onContinue: () -> Unit,
    onReview: () -> Unit,
) {
    val session = state.session
    val currentTopic = course.topics.find { it.id == session?.topicId }
    val startLevel = course.levels.find { it.id == state.settings.levelId }
    Page {
        Surface(color = levelTone(1), contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (session?.reviewsOnly == true) Title("Повторение")
                        else Title(currentTopic?.title ?: startLevel?.title ?: "Практика Java")
                        Text(
                            when {
                                session?.finished == true && statistics.dueReviews > 0 -> "Есть задания для повторения."
                                session?.finished == true -> "Можно посмотреть итог занятия."
                                session?.step != null -> "Занятие сохранено."
                                else -> "Откройте следующее задание."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Mascot(Modifier.width(88.dp))
                }
                PrimaryAction("Продолжить", onClick = onContinue)
            }
        }
        Surface(color = levelTone(0), contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OptionIcon(NavGlyph.Stats)
                    Text("Дневная цель", style = MaterialTheme.typography.titleLarge)
                }
                Text("${statistics.todayAttempts} из ${statistics.dailyGoal} попыток")
                LinearProgressIndicator(
                    progress = { (statistics.todayAttempts.toFloat() / statistics.dailyGoal.coerceAtLeast(1)).coerceAtMost(1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp),
                )
                if (statistics.todayAttempts >= statistics.dailyGoal) Text("Цель выполнена")
            }
        }
        Heading("Повторение")
        LessonRow("Открыть очередь", "Доступно заданий: ${statistics.dueReviews}", onClick = onReview)
    }
}

@Composable
internal fun CatalogPage(course: Course, statistics: Statistics, onTopic: (String) -> Unit) {
    LazyPage {
        course.levels.sortedBy { it.order }.forEachIndexed { index, level ->
            item(key = "level/${level.id}") {
            Surface(
                color = levelTone(index),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.padding(top = if (index == 0) 0.dp else 12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LevelNumber(index)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(level.title, style = MaterialTheme.typography.titleLarge)
                        statistics.levelProgress[level.id]?.let { Text(it.label(), style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            }
            items(course.topics.filter { it.levelId == level.id }.sortedBy { it.order }, key = { "topic/${it.id}" }) { topic ->
                LessonRow(topic.title, statistics.topicProgress[topic.id]?.label().orEmpty()) { onTopic(topic.id) }
            }
        }
    }
}

@Composable
internal fun TopicPage(
    topic: Topic,
    mastery: Mastery?,
    onTheory: () -> Unit,
    onTasks: () -> Unit,
    onPractice: (TaskFormat?) -> Unit,
) {
    var formatName by rememberSaveable { mutableStateOf("") }
    val format = TaskFormat.entries.find { it.name == formatName }
    Page {
        Title(topic.title)
        mastery?.let { Muted(it.label()) }
        SecondaryAction("Читать теорию", onClick = onTheory)
        SecondaryAction("Все задания темы", onClick = onTasks)
        Surface(color = levelTone(2), contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Практика", style = MaterialTheme.typography.titleLarge)
                Picker(
                    "Формат", format?.label() ?: "Смешанный", listOf("" to "Смешанный") +
                        TaskFormat.entries.map { it.name to it.label() },
                ) { formatName = it }
                PrimaryAction("Начать практику") { onPractice(format) }
            }
        }
    }
}

@Composable
internal fun TheoryPage(topic: Topic) {
    LazyPage {
        item { Title(topic.title) }
        items(topic.theory) { block ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ReadingText(block.text)
                block.code?.let { CodeBlock(it) }
            }
        }
    }
}

@Composable
internal fun TasksPage(course: Course, topic: Topic, state: LearningState, onTask: (Task) -> Unit) {
    var format by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    val tasks = course.tasks.filter { task ->
        task.topicId == topic.id &&
            (format.isEmpty() || task.format.name == format) &&
            (status.isEmpty() || (state.statuses[task.id] ?: TaskStatus.NEW).name == status)
    }
    LazyPage {
        item { Title(topic.title) }
        item { Picker("Формат", TaskFormat.entries.find { it.name == format }?.label() ?: "Все форматы",
            listOf("" to "Все форматы") + TaskFormat.entries.map { it.name to it.label() }) { format = it }
        }
        item { Picker("Статус", TaskStatus.entries.find { it.name == status }?.label() ?: "Все статусы",
            listOf("" to "Все статусы") + TaskStatus.entries.map { it.name to it.label() }) { status = it }
        }
        if (tasks.isEmpty()) item { Muted("Нет заданий с такими фильтрами.") }
        items(tasks, key = { it.id }) { task ->
            LessonRow(task.prompt, "${task.format.label()} · ${(state.statuses[task.id] ?: TaskStatus.NEW).label()}") {
                onTask(task)
            }
        }
    }
}

@Composable
internal fun ReviewPage(
    course: Course,
    state: LearningState,
    statistics: Statistics,
    today: LocalDate,
    onStudy: (resume: Boolean) -> Unit,
) {
    val tasks = course.tasks.associateBy { it.id }
    val active = LearningRules.activeReviews(state).sortedBy { it.availableDate }
    val (due, waiting) = active.partition { LearningRules.isDue(it, state, today) }
    val session = state.session?.takeUnless { it.finished }
    val resume = session != null && due.any {
        it.sessionId == session.id && LocalDate.parse(it.availableDate) > today
    }
    LazyPage {
        item {
        Surface(color = levelTone(2), contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OptionIcon(NavGlyph.Review)
                Text("Доступно: ${statistics.dueReviews} · Ожидают: ${statistics.waitingReviews}", style = MaterialTheme.typography.titleLarge)
                if (due.isEmpty()) Text("Сейчас повторять нечего.")
                else PrimaryAction(if (resume) "Продолжить занятие" else "Начать повторение") { onStudy(resume) }
            }
        }
        }
        if (due.isNotEmpty()) {
            item { Heading("Доступны сейчас") }
            items(due, key = { it.taskId }) { review ->
                ReviewRow(tasks.getValue(review.taskId), "Можно повторить")
            }
        }
        if (waiting.isNotEmpty()) item { Heading("Ожидают") }
        items(waiting, key = { it.taskId }) { review ->
            val date = LocalDate.parse(review.availableDate).format(shortDate)
            val remaining = (LearningRules.REQUIRED_OTHER_TASKS - review.otherCompletedIds.size).coerceAtLeast(0)
            val availability = if (review.sessionId != null && review.sessionId == state.session?.id) {
                "После других заданий в этом занятии (осталось $remaining) или с $date"
            } else {
                "Доступно с $date"
            }
            ReviewRow(tasks.getValue(review.taskId), availability)
        }
    }
}

@Composable
internal fun StatisticsPage(course: Course, statistics: Statistics) {
    val cardCount = statistics.cardRemembered + statistics.cardForgotten
    val freeCount = statistics.freeCorrect + statistics.freePartial + statistics.freeIncorrect
    Page {
        Surface(color = levelTone(3), contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Активность за 7 дней", style = MaterialTheme.typography.titleLarge)
                ActivityChart(statistics.activity)
                if (statistics.activity.values.all { it == 0 }) {
                    Text("За последние семь дней нет попыток.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Heading("Освоение курса")
        if (statistics.unverifiedAttempts > 0) Muted("История без подтверждения текущим курсом: ${statistics.unverifiedAttempts} попыток. Они учтены в активности, но не в показателях освоения и точности.")
        course.levels.sortedBy { it.order }.forEachIndexed { index, level ->
            Surface(color = levelTone(index), contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(level.title, style = MaterialTheme.typography.titleMedium)
                    statistics.levelProgress[level.id]?.let { Text(it.label(), style = MaterialTheme.typography.labelLarge) }
                    course.topics.filter { it.levelId == level.id }.sortedBy { it.order }.forEach { topic ->
                        Text(
                            "${topic.title} · ${statistics.topicProgress[topic.id]?.label().orEmpty()}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        Heading("Подтверждённые результаты по формату")
        Text("Квизы · автоматическая оценка", style = MaterialTheme.typography.titleMedium)
        Muted(if (statistics.quizTotal == 0) "Попыток пока нет." else
            "${percentage(statistics.quizCorrect, statistics.quizTotal)} · ${statistics.quizCorrect} верных из ${statistics.quizTotal}")
        Text("Карточки · самопроверка", style = MaterialTheme.typography.titleMedium)
        Muted(if (cardCount == 0) "Попыток пока нет." else
            "Вспомнил: ${statistics.cardRemembered} · Не вспомнил: ${statistics.cardForgotten}")
        Text("Свободные ответы · самопроверка", style = MaterialTheme.typography.titleMedium)
        Muted(if (freeCount == 0) "Попыток пока нет." else
            "Верно: ${statistics.freeCorrect} · Частично: ${statistics.freePartial} · Неверно: ${statistics.freeIncorrect}")
        Heading("Повторение")
        Muted("Доступно: ${statistics.dueReviews} · Ожидают: ${statistics.waitingReviews}")
    }
}

@Composable
private fun ActivityChart(activity: Map<LocalDate, Int>) {
    val max = (activity.values.maxOrNull() ?: 0).coerceAtLeast(1)
    val today = activity.keys.maxOrNull()
    val weekday = DateTimeFormatter.ofPattern("EE", russian)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        activity.toSortedMap().forEach { (day, count) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(count.toString(), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
                Box(
                    Modifier.padding(vertical = 5.dp).fillMaxWidth().height(64.dp)
                        .background(LocalContentColor.current.copy(alpha = 0.1f), RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (count > 0) Box(
                        Modifier.fillMaxWidth().fillMaxHeight(count.toFloat() / max)
                            .background(
                                if (day == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                                RoundedCornerShape(6.dp),
                            ),
                    )
                }
                Text(day.format(weekday), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
internal fun LessonRow(title: String, detail: String, onClick: () -> Unit) {
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 4)
                if (detail.isNotEmpty()) Muted(detail)
            }
            Chevron()
        }
    }
}

@Composable
private fun LevelNumber(index: Int) {
    val ink = MaterialTheme.colorScheme.onSurface
    Surface(
        color = ink.copy(alpha = 0.1f).compositeOver(levelTone(index)),
        contentColor = ink,
        shape = RoundedCornerShape(14.dp),
    ) {
        Box(Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp).padding(7.dp), contentAlignment = Alignment.Center) {
            Text((index + 1).toString(), style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
internal fun Chevron() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(20.dp)) {
        val chevron = Path().apply {
            moveTo(center.x - 2.5.dp.toPx(), center.y - 5.dp.toPx())
            lineTo(center.x + 2.5.dp.toPx(), center.y)
            lineTo(center.x - 2.5.dp.toPx(), center.y + 5.dp.toPx())
        }
        drawPath(chevron, color, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun ReviewRow(task: Task, availability: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(task.prompt, style = MaterialTheme.typography.titleMedium)
        Muted("${task.format.label()} · $availability")
        HorizontalDivider()
    }
}

@Composable
internal fun <T> Picker(label: String, selected: String, choices: List<Pair<T, String>>, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Box {
            SecondaryAction(selected) { expanded = true }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                choices.forEach { (value, text) ->
                    DropdownMenuItem(text = { Text(text) }, onClick = {
                        expanded = false
                        onSelect(value)
                    })
                }
            }
        }
    }
}

private fun Mastery.label() = "${percentage(correct, total)} · Освоено $correct из $total"
private fun percentage(correct: Int, total: Int) = if (total == 0) "0%" else
    "${(correct.toDouble() / total * 100).roundToInt()}%"
