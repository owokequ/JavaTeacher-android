package com.javateacher.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.random.Random

data class Mastery(val correct: Int, val total: Int)

data class Statistics(
    val topicProgress: Map<String, Mastery>,
    val levelProgress: Map<String, Mastery>,
    val quizCorrect: Int,
    val quizTotal: Int,
    val cardRemembered: Int,
    val cardForgotten: Int,
    val freeCorrect: Int,
    val freePartial: Int,
    val freeIncorrect: Int,
    val dailyGoal: Int,
    val todayAttempts: Int,
    val dueReviews: Int,
    val waitingReviews: Int,
    val activity: Map<LocalDate, Int>,
    val unverifiedAttempts: Int,
)

object LearningRules {
    const val REQUIRED_OTHER_TASKS = 3
    const val DIAGNOSTIC_LEVEL_COUNT = 4
    const val DIAGNOSTIC_TOPICS_PER_LEVEL = 2
    const val DIAGNOSTIC_QUESTIONS_PER_TOPIC = 2
    const val DIAGNOSTIC_QUESTIONS_PER_LEVEL = DIAGNOSTIC_TOPICS_PER_LEVEL * DIAGNOSTIC_QUESTIONS_PER_TOPIC
    const val DIAGNOSTIC_REQUIRED_CORRECT = 3

    fun statusFor(rating: Rating): TaskStatus =
        if (rating == Rating.CORRECT) TaskStatus.CORRECT else TaskStatus.REVIEW

    fun diagnosticStagePassed(answers: List<DiagnosticAnswer>): Boolean =
        answers.size == DIAGNOSTIC_QUESTIONS_PER_LEVEL && answers.count { it.correct } >= DIAGNOSTIC_REQUIRED_CORRECT

    fun activeReviews(state: LearningState): List<Review> {
        val activeIds = state.course?.tasks.orEmpty().mapTo(hashSetOf()) { it.id }
        return state.reviews.values.filter { it.taskId in activeIds }
    }

    fun dueReviews(state: LearningState, today: LocalDate): List<Review> =
        activeReviews(state).filter { isDue(it, state, today) }

    /** A successful claim must be persisted in the same transaction that reads the settings. */
    fun claimReminder(state: LearningState, now: ZonedDateTime): LearningState? {
        val settings = state.settings
        val date = now.toLocalDate()
        val scheduled = LocalTime.of(settings.reminderHour, settings.reminderMinute)
        if (!settings.reminderEnabled || now.toLocalTime() < scheduled ||
            settings.lastReminderDate == date.toString() || dueReviews(state, date).isEmpty()) return null
        return state.copy(settings = settings.copy(lastReminderDate = date.toString()))
    }

    fun isDue(review: Review, state: LearningState, today: LocalDate): Boolean =
        review.availableDate <= today.toString() ||
            (review.sessionId != null && review.sessionId == state.session?.id &&
                review.otherCompletedIds.size >= REQUIRED_OTHER_TASKS)

    fun statistics(state: LearningState, today: LocalDate): Statistics {
        val course = state.course
        val tasksByTopic = course?.tasks.orEmpty().groupBy { it.topicId }
        val topics = course?.topics.orEmpty()
        val activity = (6L downTo 0L).map(today::minusDays).associateWith { 0 }.toMutableMap()
        val activityDates = activity.keys.associateBy(LocalDate::toString)
        val counts = Array(TaskFormat.entries.size) { IntArray(Rating.entries.size) }
        val tasks = course?.tasks.orEmpty().associateBy { it.id }
        val fingerprints = mutableMapOf<String, String>()
        val mastered = mutableSetOf<String>()
        var unverifiedAttempts = 0
        for (attempt in state.attempts) {
            val task = tasks[attempt.taskId]
            val verified = task != null && attempt.taskFingerprint != null && attempt.courseReleaseVersion != null &&
                attempt.taskFingerprint == fingerprints.getOrPut(task.id) { PortableFiles.fingerprint(task) } &&
                PortableFiles.isCompatibleAttempt(task, attempt)
            if (verified) {
                counts[attempt.format.ordinal][attempt.rating.ordinal]++
                if (attempt.rating == Rating.CORRECT) mastered.add(attempt.taskId) else mastered.remove(attempt.taskId)
            } else {
                unverifiedAttempts++
                mastered.remove(attempt.taskId)
            }
            activityDates[attempt.date]?.let { activity[it] = activity.getValue(it) + 1 }
        }
        fun mastery(tasks: List<Task>) = Mastery(tasks.count { it.id in mastered }, tasks.size)
        fun count(format: TaskFormat, rating: Rating) = counts[format.ordinal][rating.ordinal]
        val activeReviews = activeReviews(state)
        val due = activeReviews.count { isDue(it, state, today) }
        return Statistics(
            topicProgress = topics.associate { it.id to mastery(tasksByTopic[it.id].orEmpty()) },
            levelProgress = course?.levels.orEmpty().associate { level ->
                level.id to mastery(topics.filter { it.levelId == level.id }
                    .flatMap { tasksByTopic[it.id].orEmpty() })
            },
            quizCorrect = count(TaskFormat.QUIZ, Rating.CORRECT),
            quizTotal = counts[TaskFormat.QUIZ.ordinal].sum(),
            cardRemembered = count(TaskFormat.CARD, Rating.CORRECT),
            cardForgotten = count(TaskFormat.CARD, Rating.INCORRECT),
            freeCorrect = count(TaskFormat.FREE, Rating.CORRECT),
            freePartial = count(TaskFormat.FREE, Rating.PARTIAL),
            freeIncorrect = count(TaskFormat.FREE, Rating.INCORRECT),
            dailyGoal = state.settings.dailyGoal,
            todayAttempts = activity.getValue(today),
            dueReviews = due,
            waitingReviews = activeReviews.size - due,
            activity = activity,
            unverifiedAttempts = unverifiedAttempts,
        )
    }

    fun startStudy(
        state: LearningState,
        today: LocalDate,
        topicId: String? = null,
        format: TaskFormat? = null,
        taskId: String? = null,
        reviewsOnly: Boolean = false,
    ): LearningState {
        val course = state.course ?: return state
        val task = taskId?.let { id ->
            course.tasks.find { it.id == id } ?: error("Задание недоступно.")
        }
        val effectiveTopic = task?.topicId ?: topicId ?: if (reviewsOnly) null else defaultTopic(state)
        require(effectiveTopic == null || course.topics.any { it.id == effectiveTopic }) {
            "Тема недоступна."
        }
        val ended = endStudy(state)
        val session = StudySession(newId(), effectiveTopic, format, reviewsOnly)
        val started = ended.copy(session = session, notice = null)
        return if (task == null) nextStep(started, today)
        else started.copy(session = session.copy(step = stepFor(task)))
    }

    fun continueStudy(state: LearningState, today: LocalDate): LearningState {
        val session = state.session
        return when {
            session == null -> startStudy(state, today)
            session.finished -> state
            session.step == null || session.step.phase == StepPhase.RESULT -> nextStep(state, today)
            else -> state
        }
    }

    fun endStudy(state: LearningState): LearningState {
        val session = state.session ?: return state
        return state.copy(
            session = session.copy(step = null, finished = true),
            reviews = state.reviews.mapValues { (_, review) ->
                if (review.sessionId == session.id) review.copy(sessionId = null, otherCompletedIds = emptySet())
                else review
            },
        )
    }

    fun draft(state: LearningState, stepId: String, text: String): LearningState =
        updateStep(state, stepId) { step, task ->
            if (task.format == TaskFormat.FREE && step.phase == StepPhase.QUESTION)
                step.copy(draft = text.take(MAX_NOTE_LENGTH))
            else step
        }

    fun reveal(state: LearningState, stepId: String): LearningState =
        updateStep(state, stepId) { step, task ->
            if (task.format != TaskFormat.QUIZ && step.phase == StepPhase.QUESTION)
                step.copy(phase = StepPhase.REVEALED)
            else step
        }

    fun answer(
        state: LearningState,
        today: LocalDate,
        stepId: String,
        selectedOption: Int? = null,
        rating: Rating? = null,
    ): LearningState {
        val session = state.session ?: return state
        val step = session.step?.takeIf { it.id == stepId && it.phase != StepPhase.RESULT }
            ?: return state
        val task = state.course?.tasks?.find { it.id == step.taskId } ?: return state
        val result = when (task.format) {
            TaskFormat.QUIZ -> {
                if (selectedOption == null || selectedOption !in task.options.indices) return state
                if (selectedOption == task.correctOption) Rating.CORRECT else Rating.INCORRECT
            }
            TaskFormat.CARD, TaskFormat.FREE -> {
                if (step.phase != StepPhase.REVEALED || rating == null ||
                    (task.format == TaskFormat.CARD && rating == Rating.PARTIAL)
                ) return state
                rating
            }
        }
        val attempt = Attempt(
            stepId, task.id, task.format, result, today.toString(),
            selectedOption.takeIf { task.format == TaskFormat.QUIZ },
            step.draft.takeIf { task.format == TaskFormat.FREE },
            taskFingerprint = step.taskFingerprint,
            courseReleaseVersion = state.course?.releaseVersion,
        )
        val reviews = state.reviews.mapValuesTo(mutableMapOf()) { (id, review) ->
            if (id != task.id && review.sessionId == session.id && review.otherCompletedIds.size < REQUIRED_OTHER_TASKS) {
                review.copy(otherCompletedIds = review.otherCompletedIds + task.id)
            } else review
        }
        val status = statusFor(result)
        when {
            status == TaskStatus.CORRECT -> reviews.remove(task.id)
            else -> reviews[task.id] = Review(
                task.id,
                today.plusDays(1).toString(),
                session.id.takeUnless { task.id in session.completedTaskIds },
            )
        }
        return state.copy(
            attempts = state.attempts + attempt,
            statuses = state.statuses + (task.id to status),
            reviews = reviews,
            session = session.copy(
                step = step.copy(phase = StepPhase.RESULT, rating = result, selectedOption = attempt.selectedOption),
                completedTaskIds = if (task.id in session.completedTaskIds) session.completedTaskIds else session.completedTaskIds + task.id,
            ),
        )
    }

    fun startDiagnostic(state: LearningState, random: Random): LearningState {
        val course = state.course ?: return state
        val firstLevel = course.levels.minBy { it.order }
        val previous = state.lastDiagnostic?.answers.orEmpty().mapTo(hashSetOf()) { it.questionId }
        val session = DiagnosticSession(newId(), firstLevel.id, null, previousQuestionIds = previous,
            courseReleaseVersion = course.releaseVersion)
        return state.copy(diagnostic = nextDiagnosticQuestion(course, session, random), notice = null)
    }

    fun answerDiagnostic(
        state: LearningState,
        questionId: String,
        selectedOption: Int,
        random: Random,
    ): LearningState {
        val course = state.course ?: return state
        val session = state.diagnostic?.takeIf { !it.finished && it.questionId == questionId }
            ?: return state
        val question = course.diagnostics.find { it.id == questionId } ?: return state
        if (selectedOption !in question.options.indices) return state
        val answer = DiagnosticAnswer(
            question.id, question.topicId, question.levelId, selectedOption, selectedOption == question.correctOption,
            questionFingerprint = PortableFiles.fingerprint(question),
        )
        var updated = session.copy(answers = session.answers + answer)
        val stageAnswers = updated.answers.filter { it.levelId == session.levelId }
        if (stageAnswers.size == DIAGNOSTIC_QUESTIONS_PER_LEVEL) {
            val nextLevel = course.levels.sortedBy { it.order }
                .dropWhile { it.id != session.levelId }.drop(1).firstOrNull()
            val passed = diagnosticStagePassed(stageAnswers)
            if (!passed || nextLevel == null) {
                updated = updated.copy(
                    questionId = null,
                    questionFingerprint = null,
                    recommendedLevelId = session.levelId,
                    passedAll = passed,
                )
                return state.copy(diagnostic = updated, lastDiagnostic = updated)
            }
            updated = updated.copy(levelId = nextLevel.id)
        }
        return state.copy(diagnostic = nextDiagnosticQuestion(course, updated, random))
    }

    private fun nextDiagnosticQuestion(
        course: Course,
        session: DiagnosticSession,
        random: Random,
    ): DiagnosticSession {
        val stageAnswers = session.answers.filter { it.levelId == session.levelId }
        val used = session.answers.mapTo(hashSetOf()) { it.questionId }
        val candidates = diagnosticCandidates(course, session.levelId, stageAnswers).filter { it.id !in used }
        val question = candidates.filter { it.id !in session.previousQuestionIds }
            .ifEmpty { candidates }.random(random)
        return session.copy(questionId = question.id, questionFingerprint = PortableFiles.fingerprint(question))
    }

    internal fun diagnosticCandidates(
        course: Course,
        levelId: String,
        stageAnswers: List<DiagnosticAnswer>,
    ): List<DiagnosticQuestion> {
        val pool = course.diagnostics.filter { it.levelId == levelId }
        val diagnosticTopicIds = pool.mapTo(hashSetOf()) { it.topicId }
        val topics = course.topics.filter { it.id in diagnosticTopicIds }.sortedBy { it.order }
        val topicId = topics.getOrNull(stageAnswers.size / DIAGNOSTIC_QUESTIONS_PER_TOPIC)?.id ?: return emptyList()
        val difficulty = if (stageAnswers.lastOrNull()?.let { it.topicId == topicId && it.correct } == true)
            Difficulty.ADVANCED else Difficulty.BASIC
        return pool.filter { it.topicId == topicId && it.difficulty == difficulty }
    }

    private fun nextStep(state: LearningState, today: LocalDate): LearningState {
        val session = state.session ?: return state
        val tasks = state.course?.tasks.orEmpty()
        val byId = tasks.associateBy { it.id }
        val due = dueReviews(state, today).asSequence()
            .sortedWith(compareBy<Review> { it.availableDate }.thenBy { it.taskId })
            .mapNotNull { byId[it.taskId] }.firstOrNull { session.format == null || it.format == session.format }
        val next = due ?: tasks.firstOrNull {
            !session.reviewsOnly && it.topicId == session.topicId &&
                (session.format == null || it.format == session.format) &&
                (state.statuses[it.id] ?: TaskStatus.NEW) == TaskStatus.NEW
        }
        return if (next == null) endStudy(state) else state.copy(session = session.copy(step = stepFor(next)))
    }

    private fun defaultTopic(state: LearningState): String? {
        val course = state.course ?: return null
        val levelId = state.settings.levelId ?: course.levels.minBy { it.order }.id
        val topics = course.topics.filter { it.levelId == levelId }.sortedBy { it.order }
        return topics.firstOrNull { topic ->
            course.tasks.any { it.topicId == topic.id && state.statuses[it.id] == null }
        }?.id ?: topics.firstOrNull()?.id
    }

    private fun updateStep(
        state: LearningState,
        stepId: String,
        transform: (StudyStep, Task) -> StudyStep,
    ): LearningState {
        val session = state.session ?: return state
        val step = session.step?.takeIf { it.id == stepId } ?: return state
        val task = state.course?.tasks?.find { it.id == step.taskId } ?: return state
        return state.copy(session = session.copy(step = transform(step, task)))
    }

    private fun stepFor(task: Task) = StudyStep(newId(), task.id, taskFingerprint = PortableFiles.fingerprint(task))
    private fun newId() = UUID.randomUUID().toString()

    internal const val MAX_NOTE_LENGTH = 100_000
}

