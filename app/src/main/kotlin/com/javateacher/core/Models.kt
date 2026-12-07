package com.javateacher.core

import kotlinx.serialization.Serializable

@Serializable
data class Course(
    val schemaVersion: Int,
    val releaseVersion: Int,
    val levels: List<Level>,
    val topics: List<Topic>,
    val tasks: List<Task>,
    val diagnostics: List<DiagnosticQuestion>,
)

@Serializable data class Level(val id: String, val title: String, val order: Int)
@Serializable data class Topic(
    val id: String,
    val levelId: String,
    val title: String,
    val order: Int,
    val theory: List<TheoryBlock>,
)
@Serializable data class TheoryBlock(val text: String, val code: String? = null)
@Serializable enum class TaskFormat { QUIZ, CARD, FREE }

@Serializable
data class Task(
    val id: String,
    val topicId: String,
    val format: TaskFormat,
    val prompt: String,
    val code: String? = null,
    val options: List<String> = emptyList(),
    val correctOption: Int? = null,
    val answer: String? = null,
    val criteria: List<String> = emptyList(),
    val explanation: String,
    val jdk: String? = null,
)

@Serializable enum class Difficulty { BASIC, ADVANCED }

@Serializable
data class DiagnosticQuestion(
    val id: String,
    val topicId: String,
    val levelId: String,
    val difficulty: Difficulty,
    val prompt: String,
    val code: String? = null,
    val options: List<String>,
    val correctOption: Int,
    val explanation: String,
    val jdk: String? = null,
)

@Serializable enum class TaskStatus { NEW, REVIEW, CORRECT }
@Serializable enum class Rating { CORRECT, PARTIAL, INCORRECT }
@Serializable enum class StepPhase { QUESTION, REVEALED, RESULT }

@Serializable
data class Settings(
    val levelId: String? = null,
    val dailyGoal: Int = 10,
    val reminderEnabled: Boolean = false,
    val reminderHour: Int = 19,
    val reminderMinute: Int = 0,
    val lastReminderDate: String? = null,
)

@Serializable data class Note(val text: String, val marked: Boolean)

@Serializable
data class StudyStep(
    val id: String,
    val taskId: String,
    val phase: StepPhase = StepPhase.QUESTION,
    val draft: String = "",
    val selectedOption: Int? = null,
    val rating: Rating? = null,
    val taskFingerprint: String,
)

@Serializable
data class StudySession(
    val id: String,
    val topicId: String?,
    val format: TaskFormat?,
    val reviewsOnly: Boolean,
    val step: StudyStep? = null,
    val completedTaskIds: List<String> = emptyList(),
    val finished: Boolean = false,
)

@Serializable
data class Review(
    val taskId: String,
    val availableDate: String,
    val sessionId: String? = null,
    val otherCompletedIds: Set<String> = emptySet(),
)

@Serializable
data class Attempt(
    val stepId: String,
    val taskId: String,
    val format: TaskFormat,
    val rating: Rating,
    val date: String,
    val selectedOption: Int? = null,
    val draft: String? = null,
    val taskFingerprint: String? = null,
    val courseReleaseVersion: Int? = null,
) {
    val selfRated: Boolean get() = format != TaskFormat.QUIZ
}

@Serializable
data class DiagnosticAnswer(
    val questionId: String,
    val topicId: String,
    val levelId: String,
    val selectedOption: Int,
    val correct: Boolean,
    val questionFingerprint: String? = null,
)

@Serializable
data class DiagnosticSession(
    val id: String,
    val levelId: String,
    val questionId: String?,
    val questionFingerprint: String? = null,
    val answers: List<DiagnosticAnswer> = emptyList(),
    val recommendedLevelId: String? = null,
    val passedAll: Boolean = false,
    val previousQuestionIds: Set<String> = emptySet(),
    val courseReleaseVersion: Int? = null,
) {
    val finished: Boolean get() = recommendedLevelId != null
}

data class LearningState(
    val course: Course? = null,
    val settings: Settings = Settings(),
    val session: StudySession? = null,
    val diagnostic: DiagnosticSession? = null,
    val lastDiagnostic: DiagnosticSession? = null,
    val attempts: List<Attempt> = emptyList(),
    val statuses: Map<String, TaskStatus> = emptyMap(),
    val reviews: Map<String, Review> = emptyMap(),
    val notes: Map<String, Note> = emptyMap(),
    val notice: String? = null,
    val backupNearLimit: Boolean = false,
    val backupArchiveOnly: Boolean = false,
)
