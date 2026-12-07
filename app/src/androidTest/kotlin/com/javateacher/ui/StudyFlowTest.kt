package com.javateacher.ui

import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.javateacher.MainActivity
import com.javateacher.core.LearningRepository
import com.javateacher.core.TaskFormat
import com.javateacher.reminder.OPEN_REVIEWS
import com.javateacher.reminder.REVIEW_LAUNCHER
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class StudyFlowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private lateinit var repository: LearningRepository

    @Before
    fun resetStudy() {
        repository = LearningRepository.open(compose.activity)
        runBlocking {
            repository.initialize()
            repository.resetProgress()
        }
        awaitText("Начать с основ")
    }

    @Test
    fun quizEvaluationSurvivesRecreation() {
        val course = checkNotNull(repository.snapshot.value.course)
        val level = course.levels.minBy { it.order }
        val topic = course.topics.filter { it.levelId == level.id }.minBy { it.order }
        val quiz = course.tasks.first { it.topicId == topic.id && it.format == TaskFormat.QUIZ }

        activateAndOpenTopic(topic.title)
        tap("Все задания темы")
        tap(quiz.prompt)
        tap(quiz.options[checkNotNull(quiz.correctOption)])
        tap("Проверить ответ")
        awaitText("Автоматическая оценка")
        compose.activityRule.scenario.recreate()
        awaitText("Автоматическая оценка")
        compose.onNodeWithText("Автоматическая оценка").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun freeAnswerDraftSurvivesRecreationAndCanBeRated() {
        val course = checkNotNull(repository.snapshot.value.course)
        val level = course.levels.minBy { it.order }
        val topic = course.topics.filter { it.levelId == level.id }.minBy { it.order }
        val free = course.tasks.first { it.topicId == topic.id && it.format == TaskFormat.FREE }
        val draft = "Сначала проверю тип операнда."

        activateAndOpenTopic(topic.title)
        tap("Все задания темы")
        tap(free.prompt)
        awaitText("Ваш ответ")
        compose.onNode(hasText("Ваш ответ")).performScrollTo().performTextInput(draft)
        compose.activityRule.scenario.recreate()
        awaitText(draft)
        tap("Сравнить с эталоном")
        tap("Частично верно")
        awaitText("Следующее задание")
        compose.onNodeWithText("Частично верно").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun immediateRevealAndNoteNavigationFlushLatestDraft() {
        val course = checkNotNull(repository.snapshot.value.course)
        val level = course.levels.minBy { it.order }
        val topic = course.topics.filter { it.levelId == level.id }.minBy { it.order }
        val free = course.tasks.first { it.topicId == topic.id && it.format == TaskFormat.FREE }
        activateAndOpenTopic(topic.title)
        tap("Все задания темы")
        tap(free.prompt)
        awaitText("Ваш ответ")
        compose.onNode(hasText("Ваш ответ")).performScrollTo().performTextInput("первый")
        tap("Добавить заметку")
        awaitText("Сохранить заметку")
        assertEquals("первый", repository.snapshot.value.session?.step?.draft)
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        awaitText("Ваш ответ")
        compose.onNode(hasText("Ваш ответ")).performScrollTo().performTextReplacement("первый_второй")
        tap("Сравнить с эталоном")
        tap("Верно")
        awaitText("Следующее задание")
        assertEquals("первый_второй", repository.snapshot.value.attempts.last().draft)
    }

    @Test
    fun unmarkedNotesAreAccessibleFromSettings() {
        val course = checkNotNull(repository.snapshot.value.course)
        val task = course.tasks.first()
        runBlocking {
            repository.chooseLevel(course.levels.first().id)
            repository.saveNote(task.id, "Моя заметка без отметки", marked = false)
        }
        tap("Настройки", scroll = false)
        tap("Заметки и отмеченные вопросы")
        awaitText("Моя заметка без отметки")
        tap("Редактировать заметку")
        awaitText("Сохранить заметку")
    }

    @Test
    fun reviewNavigationRequiresPrivateNotificationAlias() {
        tap("Начать с основ")
        awaitText("Продолжить")
        compose.activityRule.scenario.onActivity { activity ->
            val alias = ComponentName(activity, REVIEW_LAUNCHER)
            assertFalse(activity.packageManager.getActivityInfo(alias, 0).exported)
            // An exported launcher Intent with the same action is not a valid notification launch.
            activity.startActivity(Intent(activity, MainActivity::class.java).setAction(OPEN_REVIEWS)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        awaitText("Продолжить")
        compose.activityRule.scenario.onActivity { activity ->
            activity.startActivity(Intent().setClassName(activity, REVIEW_LAUNCHER).setAction(OPEN_REVIEWS)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        awaitText("Сейчас повторять нечего.")
    }

    @Test
    fun reviewTabResumesAStudyWithAnUnlockedSessionReview() {
        val course = checkNotNull(repository.snapshot.value.course)
        val topic = course.topics.first { candidate -> course.tasks.count {
            it.topicId == candidate.id && it.format == TaskFormat.QUIZ
        } >= 4 }
        val originalId = runBlocking {
            repository.chooseLevel(topic.levelId)
            repository.startStudy(topicId = topic.id, format = TaskFormat.QUIZ)
            val initial = checkNotNull(repository.snapshot.value.session?.step)
            val quiz = course.tasks.first { it.id == initial.taskId }
            val wrong = quiz.options.indices.first { it != quiz.correctOption }
            repository.answer(initial.id, selectedOption = wrong)
            repeat(3) {
                repository.continueStudy()
                val next = checkNotNull(repository.snapshot.value.session?.step)
                repository.answer(next.id, selectedOption = course.tasks.first { it.id == next.taskId }.correctOption)
            }
            initial.taskId
        }

        val previousSession = repository.snapshot.value.session?.id
        tap("Повтор", scroll = false)
        tap("Продолжить занятие")
        tap("Следующее задание")
        compose.waitUntil(10_000) { repository.snapshot.value.session?.step?.taskId == originalId }
        assertEquals(previousSession, repository.snapshot.value.session?.id)
    }

    private fun activateAndOpenTopic(topic: String) {
        tap("Начать с основ")
        awaitText("Продолжить")
        tap("Темы", scroll = false)
        tap(topic)
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(text: String, scroll: Boolean = true) {
        if (scroll && compose.onAllNodesWithTag("lazy-page").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("lazy-page").performScrollToNode(hasText(text))
            compose.onNodeWithText(text).performClick()
            return
        }
        awaitText(text)
        val target = compose.onNodeWithText(text)
        if (scroll) target.performScrollTo()
        target.performClick()
    }
}
