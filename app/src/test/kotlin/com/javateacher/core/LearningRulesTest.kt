package com.javateacher.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearningRulesTest {
    private val today = LocalDate.of(2026, 12, 3)
    private val course = fixtureCourse()

    @Test
    fun untouchedCourseHasNoQuizAccuracyAndShowsSevenDays() {
        val stats = LearningRules.statistics(LearningState(course), today)
        assertEquals(0, stats.todayAttempts)
        assertEquals(0, stats.quizTotal)
        assertEquals(Mastery(0, 7), stats.topicProgress["t1a"])
        assertEquals((6L downTo 0L).map(today::minusDays), stats.activity.keys.toList())
    }

    @Test
    fun priorityReturnsWrongQuestionAfterThreeOtherQuestionsAndDefersSecondError() {
        var state = LearningRules.startStudy(LearningState(course), today, "t1a", TaskFormat.QUIZ)
        val firstStep = state.session!!.step!!
        state = LearningRules.answer(state, today, firstStep.id, selectedOption = 1)
        assertEquals("t1a-0", firstStep.taskId)
        assertFalse(LearningRules.isDue(state.reviews.getValue(firstStep.taskId), state, today))
        assertEquals(state, LearningRules.answer(state, today, firstStep.id, selectedOption = 0))

        for (index in 1..3) {
            state = LearningRules.continueStudy(state, today)
            assertEquals("t1a-$index", state.session!!.step!!.taskId)
            state = answerQuiz(state, option = 0)
            assertEquals(index == 3, LearningRules.isDue(state.reviews.getValue(firstStep.taskId), state, today))
        }
        state = LearningRules.continueStudy(state, today)
        assertEquals(firstStep.taskId, state.session!!.step!!.taskId)
        assertNotEquals(firstStep.id, state.session!!.step!!.id)
        state = answerQuiz(state, option = 1)
        val retry = state.reviews.getValue(firstStep.taskId)
        assertFalse(LearningRules.isDue(retry, state, today))
        assertTrue(LearningRules.isDue(retry, state, today.plusDays(1)))
        assertEquals(5, LearningRules.statistics(state, today).todayAttempts)
    }

    @Test
    fun endingStudyDefersPendingReviewAndCorrectAnswerRemovesIt() {
        var state = LearningRules.startStudy(LearningState(course), today, taskId = "t1a-0")
        state = answerQuiz(state, option = 1)
        state = LearningRules.endStudy(state)
        assertNull(state.reviews.getValue("t1a-0").sessionId)
        assertFalse(LearningRules.isDue(state.reviews.getValue("t1a-0"), state, today))
        val tomorrow = today.plusDays(1)
        state = LearningRules.startStudy(state, tomorrow, reviewsOnly = true)
        state = answerQuiz(state, option = 0, date = tomorrow)
        assertEquals(TaskStatus.CORRECT, state.statuses["t1a-0"])
        assertTrue(state.reviews.isEmpty())
        assertEquals(1, LearningRules.statistics(state, tomorrow).todayAttempts)
    }

    @Test
    fun revealsDoNotCountAndSelfRatingsHaveSeparateTotals() {
        var state = LearningRules.startStudy(LearningState(course), today, taskId = "t1a-card")
        val cardStep = state.session!!.step!!.id
        state = LearningRules.reveal(state, cardStep)
        assertEquals(0, LearningRules.statistics(state, today).todayAttempts)
        state = LearningRules.answer(state, today, cardStep, rating = Rating.INCORRECT)
        state = LearningRules.startStudy(state, today, taskId = "t1a-free")
        val freeStep = state.session!!.step!!.id
        state = LearningRules.draft(state, freeStep, "Объяснение")
        state = LearningRules.reveal(state, freeStep)
        state = LearningRules.answer(state, today, freeStep, rating = Rating.PARTIAL)

        val stats = LearningRules.statistics(state, today)
        assertEquals(0, stats.quizTotal)
        assertEquals(1, stats.cardForgotten)
        assertEquals(1, stats.freePartial)
        assertEquals(2, stats.todayAttempts)
        assertEquals("Объяснение", state.attempts.last().draft)
        assertTrue(state.attempts.all { it.selfRated })
    }

    @Test
    fun diagnosticAdaptsToEachTopicAndStopsAtSecondStageBelowThreshold() {
        val random = Random(15)
        var state = LearningRules.startDiagnostic(LearningState(course), random)
        val expected = listOf(Difficulty.BASIC, Difficulty.ADVANCED, Difficulty.BASIC, Difficulty.BASIC)
        for ((index, difficulty) in expected.withIndex()) {
            val item = course.diagnostics.first { it.id == state.diagnostic!!.questionId }
            assertEquals(difficulty, item.difficulty)
            assertEquals(if (index < 2) "t1a" else "t1b", item.topicId)
            state = LearningRules.answerDiagnostic(state, item.id, if (index == 2) 1 else 0, random)
        }
        assertEquals("l2", state.diagnostic!!.levelId)
        repeat(4) {
            val id = state.diagnostic!!.questionId!!
            state = LearningRules.answerDiagnostic(state, id, 1, random)
        }
        assertEquals("l2", state.lastDiagnostic!!.recommendedLevelId)
        assertEquals(8, state.lastDiagnostic!!.answers.map { it.questionId }.toSet().size)
        assertTrue(state.attempts.isEmpty())

        val previousQuestions = state.lastDiagnostic!!.answers.map { it.questionId }.toSet()
        state = LearningRules.startDiagnostic(state, Random(15))
        assertFalse(state.diagnostic!!.questionId in previousQuestions)
    }

    @Test
    fun explicitPracticeFormatFiltersDueReviewsButMixedKeepsGlobalPriority() {
        val reviews = listOf(
            Review("t1a-0", today.minusDays(2).toString()),
            Review("t1b-card", today.minusDays(1).toString()),
            Review("removed", today.minusDays(3).toString()),
        ).associateBy { it.taskId }
        val state = LearningState(course, reviews = reviews,
            statuses = reviews.keys.associateWith { TaskStatus.REVIEW })
        assertEquals(2, LearningRules.dueReviews(state, today).size)
        val cardStudy = LearningRules.startStudy(state, today, "t1a", TaskFormat.CARD)
        assertEquals("t1b-card", cardStudy.session!!.step!!.taskId)
        val cardOnly = LearningRules.startStudy(state.copy(reviews = reviews - "t1b-card"), today,
            "t1a", TaskFormat.CARD)
        assertEquals("t1a-card", cardOnly.session!!.step!!.taskId)
        val mixed = LearningRules.startStudy(state, today, "t1a")
        assertEquals("t1a-0", mixed.session!!.step!!.taskId)
    }

    @Test
    fun reminderRequiresAnEnabledSettingScheduledTimeAndActiveDueReview() {
        val enabled = Settings(reminderEnabled = true, reminderHour = 19)
        val now = today.atTime(LocalTime.of(19, 0)).atZone(ZoneId.of("Europe/Moscow"))
        val due = Review("t1a-0", today.toString())
        val state = LearningState(course, settings = enabled, reviews = mapOf(due.taskId to due))
        assertNull(LearningRules.claimReminder(state.copy(settings = enabled.copy(reminderEnabled = false)), now))
        assertNull(LearningRules.claimReminder(state, now.minusMinutes(1)))
        assertNull(LearningRules.claimReminder(state.copy(reviews = emptyMap()), now))
        assertNull(LearningRules.claimReminder(state.copy(reviews = mapOf("removed" to due.copy(taskId = "removed"))), now))
        assertNull(LearningRules.claimReminder(state.copy(reviews = mapOf(due.taskId to due.copy(availableDate = today.plusDays(1).toString()))), now))

        val claimed = checkNotNull(LearningRules.claimReminder(state, now))
        assertEquals(today.toString(), claimed.settings.lastReminderDate)
        assertNull(LearningRules.claimReminder(claimed, now.plusHours(1)))
        assertTrue(LearningRules.claimReminder(claimed, now.plusDays(1)) != null)
        assertTrue(LearningRules.claimReminder(state.copy(settings = enabled.copy(lastReminderDate = "9999-12-31")), now) != null)
    }

    @Test
    fun completedDiagnosticRecordsFingerprintsAndAllStagesMustPass() {
        val random = Random(42)
        var state = LearningRules.startDiagnostic(LearningState(course), random)
        repeat(LearningRules.DIAGNOSTIC_LEVEL_COUNT * LearningRules.DIAGNOSTIC_QUESTIONS_PER_LEVEL) {
            val id = state.diagnostic!!.questionId!!
            state = LearningRules.answerDiagnostic(state, id, 0, random)
        }
        val result = checkNotNull(state.lastDiagnostic)
        assertTrue(result.passedAll)
        assertEquals(course.releaseVersion, result.courseReleaseVersion)
        assertEquals("l4", result.recommendedLevelId)
        assertTrue(result.answers.all { answer ->
            answer.questionFingerprint == PortableFiles.fingerprint(course.diagnostics.first { it.id == answer.questionId })
        })
        assertFalse(LearningRules.diagnosticStagePassed(result.answers.take(3)))
    }

    @Test
    fun reviewCounterStopsGrowingAfterUnlocking() {
        val started = LearningRules.startStudy(LearningState(course), today, taskId = "t1a-4")
        val session = checkNotNull(started.session)
        val completed = setOf("t1a-1", "t1a-2", "t1a-3")
        val review = Review("t1a-0", today.plusDays(1).toString(), session.id, completed)
        val state = started.copy(reviews = mapOf(review.taskId to review),
            session = session.copy(completedTaskIds = completed.toList() + review.taskId))
        val answered = answerQuiz(state, option = 0)
        val unlocked = answered.reviews.getValue(review.taskId)
        assertEquals(completed, unlocked.otherCompletedIds)
        assertTrue(LearningRules.isDue(unlocked, answered, today))
    }

    @Test
    fun historicalAndInconsistentAttemptsDoNotInflateCurrentMastery() {
        val result = answerQuiz(LearningRules.startStudy(LearningState(course), today, taskId = "t1a-0"), option = 0)
        val verified = result.attempts.single()
        val legacy = verified.copy(stepId = "legacy", taskFingerprint = null, courseReleaseVersion = null)
        val incompatible = verified.copy(stepId = "invalid", selectedOption = 1)
        val changedTask = course.tasks.first { it.id == "t1a-1" }
        val historical = verified.copy(stepId = "historical", taskId = changedTask.id,
            taskFingerprint = PortableFiles.fingerprint(changedTask.copy(prompt = "Old prompt")))
        val current = result.copy(attempts = listOf(verified, legacy, incompatible, historical),
            statuses = mapOf(verified.taskId to TaskStatus.CORRECT, historical.taskId to TaskStatus.CORRECT))
        val statistics = LearningRules.statistics(current, today)
        assertEquals(1, statistics.quizCorrect)
        assertEquals(1, statistics.quizTotal)
        assertEquals(3, statistics.unverifiedAttempts)
        assertEquals(4, statistics.todayAttempts)
        assertEquals(Mastery(0, 7), statistics.topicProgress["t1a"])
        assertEquals(TaskStatus.CORRECT, current.statuses[historical.taskId])
        val refreshed = LearningRules.statistics(current.copy(attempts = current.attempts + verified.copy(stepId = "refresh")), today)
        assertEquals(Mastery(1, 7), refreshed.topicProgress["t1a"])
    }

    private fun answerQuiz(state: LearningState, option: Int, date: LocalDate = today): LearningState =
        LearningRules.answer(state, date, state.session!!.step!!.id, selectedOption = option)
}

internal fun fixtureCourse(): Course {
    val levels = (1..4).map { Level("l$it", "Уровень $it", it) }
    val topics = (1..4).flatMap { level ->
        listOf("a", "b").mapIndexed { index, suffix ->
            Topic("t$level$suffix", "l$level", "Тема", index + 1, listOf(TheoryBlock("Теория")))
        }
    }
    val tasks = topics.flatMap { topic ->
        (0..4).map { index ->
            Task("${topic.id}-$index", topic.id, TaskFormat.QUIZ, "Вопрос", options = listOf("Да", "Нет"),
                correctOption = 0, explanation = "Объяснение")
        } + listOf(
            Task("${topic.id}-card", topic.id, TaskFormat.CARD, "Карточка", answer = "Ответ", explanation = "Объяснение"),
            Task("${topic.id}-free", topic.id, TaskFormat.FREE, "Вопрос", answer = "Эталон",
                criteria = listOf("Критерий"), explanation = "Объяснение"),
        )
    }
    val diagnostics = topics.flatMap { topic ->
        (0..5).map { index ->
            DiagnosticQuestion(
                id = "d-${topic.id}-$index",
                topicId = topic.id,
                levelId = topic.levelId,
                difficulty = if (index < 3) Difficulty.BASIC else Difficulty.ADVANCED,
                prompt = "Вопрос диагностики",
                options = listOf("Да", "Нет"),
                correctOption = 0,
                explanation = "Объяснение",
            )
        }
    }
    return Course(1, 1, levels, topics, tasks, diagnostics)
}
