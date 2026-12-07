package com.javateacher.core

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream

@Serializable
internal data class ProgressBackup(
    val schemaVersion: Int,
    val courseReleaseVersion: Int,
    val settings: Settings,
    val session: StudySession?,
    val diagnostic: DiagnosticSession?,
    val lastDiagnostic: DiagnosticSession?,
    val attempts: List<Attempt>,
    val statuses: Map<String, TaskStatus>,
    val reviews: Map<String, Review>,
    val notes: Map<String, Note>,
)

data class RestorePreview(
    val courseReleaseVersion: Int,
    val missingTaskCount: Int,
    val differentRelease: Boolean,
    val unverifiedHistoryCount: Int = 0,
)

object PortableFiles {
    const val MAX_FILE_BYTES = 16 * 1024 * 1024
    const val MAX_BACKUP_BYTES = 32 * 1024 * 1024
    internal const val MAX_ATTEMPTS = 250_000
    internal const val MAX_HISTORY_TASKS = 50_000
    private const val MAX_RELEASE_VERSION = 1_000_000
    private const val MAX_TOPICS = 256
    private const val MAX_TASKS = 5_000
    private const val MAX_DIAGNOSTICS = 1_000
    private const val MAX_TEXT_LENGTH = 32_000
    private const val MAX_TITLE_LENGTH = 256
    private const val MAX_OPTIONS = 12
    private const val MAX_JSON_DEPTH = 32
    private const val MAX_COURSE_JSON_MEMBERS = 200_000
    private const val MAX_BACKUP_JSON_MEMBERS = 2_000_000

    internal val json = Json { encodeDefaults = true }
    private val idPattern = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
    private val fingerprintPattern = Regex("[0-9a-f]{64}")

    fun readCourse(bytes: ByteArray): Course = decode<Course>(bytes, MAX_FILE_BYTES).also(::validateCourse)
    internal fun readBackup(bytes: ByteArray): ProgressBackup =
        decode<ProgressBackup>(bytes, MAX_BACKUP_BYTES).also(::validateBackup)

    // The caller owns the stream. Read at most limit + 1 bytes, even from
    // document providers that supply no trustworthy file length.
    fun readBounded(stream: InputStream, limit: Int): ByteArray {
        require(limit in 1..(MAX_BACKUP_BYTES + 1024))
        val chunks = mutableListOf<ByteArray>()
        var size = 0
        while (true) {
            val chunk = ByteArray(minOf(64 * 1024, limit - size + 1))
            var offset = 0
            while (offset < chunk.size) {
                val count = stream.read(chunk, offset, chunk.size - offset)
                if (count < 0) break
                if (count == 0) {
                    val byte = stream.read()
                    if (byte < 0) break
                    chunk[offset++] = byte.toByte()
                } else offset += count
            }
            require(offset <= limit - size) { "Размер файла превышает допустимый предел." }
            if (offset > 0) {
                chunks += if (offset == chunk.size) chunk else chunk.copyOf(offset)
                size += offset
            }
            if (offset < chunk.size) break
        }
        return ByteArray(size).also { bytes ->
            var offset = 0
            for (chunk in chunks) {
                chunk.copyInto(bytes, offset)
                offset += chunk.size
            }
        }
    }

    internal fun progress(state: LearningState) = ProgressBackup(
        schemaVersion = 1,
        courseReleaseVersion = state.course?.releaseVersion ?: 0,
        settings = state.settings,
        session = state.session,
        diagnostic = state.diagnostic,
        lastDiagnostic = state.lastDiagnostic,
        attempts = state.attempts,
        statuses = state.statuses,
        reviews = state.reviews,
        notes = state.notes,
    )

    internal fun state(course: Course?, progress: ProgressBackup): LearningState = LearningState(
        course, progress.settings, progress.session, progress.diagnostic, progress.lastDiagnostic,
        progress.attempts, progress.statuses, progress.reviews, progress.notes,
    )

    internal fun preview(backup: ProgressBackup, course: Course?): RestorePreview {
        val activeIds = course?.tasks.orEmpty().mapTo(hashSetOf()) { it.id }
        val taskFingerprints = mutableMapOf<String, String>()
        val tasks = course?.tasks.orEmpty().associateBy { it.id }
        val backedUpIds = backup.attempts.mapTo(hashSetOf()) { it.taskId } +
            backup.statuses.keys + backup.reviews.keys + backup.notes.keys +
            listOfNotNull(backup.session?.step?.taskId)
        val historicalAttempts = backup.attempts.count { attempt ->
            val task = tasks[attempt.taskId]
            task == null || attempt.courseReleaseVersion == null || attempt.taskFingerprint == null ||
                taskFingerprints.getOrPut(task.id) { fingerprint(task) } != attempt.taskFingerprint
        }
        val historicalDiagnostic = backup.lastDiagnostic?.let {
            if (course == null || !isVerifiedDiagnostic(course, it)) 1 else 0
        } ?: 0
        return RestorePreview(
            backup.courseReleaseVersion,
            backedUpIds.count { it !in activeIds },
            backup.courseReleaseVersion != course?.releaseVersion,
            historicalAttempts + historicalDiagnostic,
        )
    }

    /**
     * Validate results against the installed content only when the exact source
     * question/task is known. Legacy or changed-content history remains readable,
     * but is not represented as having been verified against the current course.
     */
    internal fun prepareBackup(backup: ProgressBackup, course: Course, today: LocalDate): ProgressBackup {
        validateBackup(backup)
        val tasks = course.tasks.associateBy { it.id }
        val fingerprints = mutableMapOf<String, String>()
        for (attempt in backup.attempts) {
            val task = tasks[attempt.taskId]
            val exactTask = task != null && attempt.taskFingerprint != null &&
                attempt.taskFingerprint == fingerprints.getOrPut(task.id) { fingerprint(task) }
            if (attempt.courseReleaseVersion == course.releaseVersion) {
                require(exactTask) { "Отпечаток попытки не соответствует заявленному выпуску курса." }
            }
            if (exactTask) {
                require(isCompatibleAttempt(checkNotNull(task), attempt)) { "Ответ не соответствует заданию." }
            }
        }
        backup.session?.step?.let { step ->
            val task = tasks[step.taskId]
            val exactTask = task != null &&
                step.taskFingerprint == fingerprints.getOrPut(task.id) { fingerprint(task) }
            if (backup.courseReleaseVersion == course.releaseVersion) {
                require(exactTask) { "Открытое задание не соответствует заявленному выпуску курса." }
            }
            if (exactTask) {
                val attempt = backup.attempts.find { it.stepId == step.id }
                require(isCompatibleStep(checkNotNull(task), step, attempt)) { "Открытое задание не соответствует курсу." }
            }
        }
        for (session in listOfNotNull(backup.diagnostic, backup.lastDiagnostic).distinct()) {
            if (session.courseReleaseVersion == course.releaseVersion) {
                require(isVerifiedDiagnostic(course, session)) { "Диагностика не соответствует заявленному выпуску курса." }
            }
        }
        // A restored future timestamp can suppress notifications for centuries.
        // Keep past timestamps, but clear a timestamp later than the device's date.
        val settings = backup.settings.copy(lastReminderDate = backup.settings.lastReminderDate
            ?.takeIf { LocalDate.parse(it) <= today })
        // Only the threshold matters; preserving more IDs increases backup size
        // without changing whether a review is unlocked. Future dates beyond the
        // next day are never generated by the repetition policy.
        val reviews = backup.reviews.mapValues { (_, review) ->
            review.copy(
                availableDate = minOf(LocalDate.parse(review.availableDate), today.plusDays(1)).toString(),
                otherCompletedIds = review.otherCompletedIds.take(LearningRules.REQUIRED_OTHER_TASKS).toSet(),
            )
        }
        return backup.copy(settings = settings, reviews = reviews)
    }

    /**
     * Explicit course changes may return to a release number whose content was
     * subsequently republished after a rollback. Local results from the previous
     * variant remain history, not claims about the newly installed variant.
     *
     * Only trusted local state goes through this path; external backup claims
     * must pass prepareBackup before their ordinary reconciliation.
     */
    internal fun reconcileCourseChange(state: LearningState): LearningState {
        val course = state.course ?: return state
        val tasks = course.tasks.associateBy { it.id }
        val fingerprints = mutableMapOf<String, String>()
        val attempts = state.attempts.map { attempt ->
            val task = tasks[attempt.taskId]
            if (attempt.courseReleaseVersion == course.releaseVersion &&
                (task == null || attempt.taskFingerprint != fingerprints.getOrPut(task.id) { fingerprint(task) })) {
                attempt.copy(courseReleaseVersion = null)
            } else attempt
        }
        fun historicalIfChanged(session: DiagnosticSession?): DiagnosticSession? =
            if (session != null && session.courseReleaseVersion == course.releaseVersion &&
                !isVerifiedDiagnostic(course, session)) session.copy(courseReleaseVersion = null)
            else session
        return reconcile(state.copy(
            attempts = attempts,
            diagnostic = historicalIfChanged(state.diagnostic),
            lastDiagnostic = historicalIfChanged(state.lastDiagnostic),
        ))
    }
    internal fun reconcile(state: LearningState): LearningState {
        val course = state.course ?: return state
        val step = state.session?.step
        val diagnostic = state.diagnostic
        val changedStep = step != null && (
            course.tasks.find { it.id == step.taskId }?.let { task ->
                fingerprint(task) == step.taskFingerprint &&
                    isCompatibleStep(task, step, state.attempts.find { it.stepId == step.id })
            } != true)
        val changedDiagnostic = diagnostic != null && !diagnostic.finished &&
            !isCompatibleDiagnostic(course, diagnostic)
        val validTopic = state.session?.topicId?.takeIf { id -> course.topics.any { it.id == id } }
        val validLevel = state.settings.levelId?.takeIf { id -> course.levels.any { it.id == id } }
        return state.copy(
            settings = state.settings.copy(levelId = validLevel),
            session = state.session?.copy(topicId = validTopic, step = step.takeUnless { changedStep }),
            diagnostic = diagnostic.takeUnless { changedDiagnostic },
            notice = when {
                changedStep && changedDiagnostic -> "Открытое задание и диагностика изменились. Продолжите занятие или начните тест заново."
                changedStep -> "Открытое задание изменилось или удалено. Продолжите обучение со следующего задания."
                changedDiagnostic -> "Вопросы диагностики изменились. Начните тест заново."
                else -> state.notice
            },
        )
    }

    internal fun isCompatibleAttempt(task: Task, attempt: Attempt): Boolean {
        if (attempt.taskId != task.id || attempt.format != task.format) return false
        if (task.format != TaskFormat.QUIZ) return true
        val option = attempt.selectedOption ?: return false
        return option in task.options.indices &&
            attempt.rating == if (option == task.correctOption) Rating.CORRECT else Rating.INCORRECT
    }

    private fun isCompatibleStep(task: Task, step: StudyStep, attempt: Attempt?): Boolean {
        if (step.phase == StepPhase.REVEALED && task.format == TaskFormat.QUIZ) return false
        if (task.format != TaskFormat.FREE && step.draft.isNotEmpty()) return false
        if (step.phase != StepPhase.RESULT) return attempt == null
        return attempt != null && isCompatibleAttempt(task, attempt) &&
            step.rating == attempt.rating && step.selectedOption == attempt.selectedOption &&
            (attempt.taskFingerprint == null || attempt.taskFingerprint == step.taskFingerprint) &&
            (task.format != TaskFormat.FREE || step.draft == attempt.draft)
    }

    internal fun isVerifiedDiagnostic(course: Course, session: DiagnosticSession): Boolean =
        session.courseReleaseVersion == course.releaseVersion &&
            session.answers.all { it.questionFingerprint != null } && isCompatibleDiagnostic(course, session)

    private fun isCompatibleDiagnostic(course: Course, session: DiagnosticSession): Boolean {
        val levels = course.levels.sortedBy { it.order }
        val stageAnswers = mutableListOf<DiagnosticAnswer>()
        val used = hashSetOf<String>()
        var levelIndex = 0
        for ((index, answer) in session.answers.withIndex()) {
            val level = levels.getOrNull(levelIndex) ?: return false
            val question = LearningRules.diagnosticCandidates(course, level.id, stageAnswers)
                .find { it.id == answer.questionId } ?: return false
            if (!used.add(question.id) || question.levelId != answer.levelId || question.topicId != answer.topicId ||
                answer.selectedOption !in question.options.indices ||
                (answer.selectedOption == question.correctOption) != answer.correct ||
                (answer.questionFingerprint != null && fingerprint(question) != answer.questionFingerprint)
            ) return false
            stageAnswers += answer
            if (stageAnswers.size == LearningRules.DIAGNOSTIC_QUESTIONS_PER_LEVEL) {
                val passed = LearningRules.diagnosticStagePassed(stageAnswers)
                if (!passed || levelIndex == levels.lastIndex) {
                    return session.finished && index == session.answers.lastIndex &&
                        session.levelId == level.id && session.recommendedLevelId == level.id &&
                        session.passedAll == (passed && levelIndex == levels.lastIndex)
                }
                levelIndex++
                stageAnswers.clear()
            }
        }
        if (session.finished) return false
        val level = levels.getOrNull(levelIndex)?.takeIf { it.id == session.levelId } ?: return false
        val current = LearningRules.diagnosticCandidates(course, level.id, stageAnswers)
            .find { it.id == session.questionId && it.id !in used } ?: return false
        return fingerprint(current) == session.questionFingerprint
    }

    @OptIn(ExperimentalSerializationApi::class)
    private inline fun <reified T> decode(bytes: ByteArray, limit: Int): T {
        require(bytes.isNotEmpty()) { "Файл пуст." }
        require(bytes.size <= limit) { "Размер файла превышает допустимый предел." }
        val offset = if (bytes.size >= 3 && bytes[0] == 0xef.toByte() &&
            bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte()) 3 else 0
        return try {
            verifyJsonEnvelope(bytes, offset,
                if (limit == MAX_FILE_BYTES) MAX_COURSE_JSON_MEMBERS else MAX_BACKUP_JSON_MEMBERS)
            ByteArrayInputStream(bytes, offset, bytes.size - offset).use { json.decodeFromStream<T>(it) }
        } catch (_: SerializationException) {
            throw IllegalArgumentException("Файл содержит повреждённый или несовместимый JSON.")
        } catch (_: CharacterCodingException) {
            throw IllegalArgumentException("Файл должен использовать кодировку UTF-8.")
        }
    }

    // Bound nesting, lexical token length and container members BEFORE creating
    // the object graph. Stream UTF-8 validation avoids a second full-size String.
    private fun verifyJsonEnvelope(bytes: ByteArray, offset: Int, maxMembers: Int) {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        InputStreamReader(ByteArrayInputStream(bytes, offset, bytes.size - offset), decoder).use { reader ->
            val buffer = CharArray(8192)
            var depth = 0
            var members = 0
            var inString = false
            var escaped = false
            var tokenLength = 0
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                for (index in 0 until count) {
                    val char = buffer[index]
                    if (inString) {
                        if (!escaped && char == '"') {
                            inString = false
                            tokenLength = 0
                        } else {
                            require(++tokenLength <= LearningRules.MAX_NOTE_LENGTH * 6) {
                                "Слишком длинное поле файла."
                            }
                            escaped = !escaped && char == '\\'
                        }
                    } else when (char) {
                        '"' -> {
                            inString = true
                            tokenLength = 0
                        }
                        '{', '[' -> {
                            require(++depth <= MAX_JSON_DEPTH) { "Слишком глубокая вложенность JSON." }
                            require(++members <= maxMembers) { "Слишком много элементов файла." }
                            tokenLength = 0
                        }
                        '}', ']' -> {
                            require(--depth >= 0) { "Повреждённый JSON." }
                            tokenLength = 0
                        }
                        ',' -> {
                            require(++members <= maxMembers) { "Слишком много элементов файла." }
                            tokenLength = 0
                        }
                        ':', ' ', '\r', '\n', '\t' -> tokenLength = 0
                        else -> require(++tokenLength <= 64) { "Недопустимое значение JSON." }
                    }
                }
            }
            require(depth == 0 && !inString) { "Повреждённый JSON." }
        }
    }

    private fun validateCourse(course: Course) {
        require(course.schemaVersion == 1) { "Версия схемы курса не поддерживается." }
        require(course.releaseVersion in 1..MAX_RELEASE_VERSION) { "Недопустимый номер выпуска курса." }
        require(course.levels.size == LearningRules.DIAGNOSTIC_LEVEL_COUNT) { "В курсе должны быть четыре уровня." }
        require(course.topics.size in 1..MAX_TOPICS && course.tasks.size in 1..MAX_TASKS &&
            course.diagnostics.size in 1..MAX_DIAGNOSTICS
        ) { "Недопустимое количество тем, заданий или вопросов." }
        requireIds(course.levels.map { it.id }, "уровней")
        requireIds(course.topics.map { it.id }, "тем")
        requireIds(course.tasks.map { it.id } + course.diagnostics.map { it.id }, "заданий")
        require(course.levels.map { it.order }.toSet().size == course.levels.size) {
            "Порядок уровней должен быть уникальным."
        }

        val levels = course.levels.associateBy { it.id }
        val topics = course.topics.associateBy { it.id }
        val tasksByTopic = course.tasks.groupBy { it.topicId }
        val topicsByLevel = course.topics.groupBy { it.levelId }
        val diagnosticByLevel = course.diagnostics.groupBy { it.levelId }
        for (level in course.levels) {
            require(validText(level.title, MAX_TITLE_LENGTH) && level.order > 0) { "Некорректный уровень ${level.id}." }
            val levelTopics = topicsByLevel[level.id].orEmpty()
            require(levelTopics.size >= LearningRules.DIAGNOSTIC_TOPICS_PER_LEVEL &&
                levelTopics.map { it.order }.toSet().size == levelTopics.size) {
                "Уровень ${level.id} должен содержать минимум две темы с уникальным порядком."
            }
            val pools = diagnosticByLevel[level.id].orEmpty().groupBy { it.topicId }
            require(pools.size == LearningRules.DIAGNOSTIC_TOPICS_PER_LEVEL && pools.values.all { pool ->
                pool.count { it.difficulty == Difficulty.BASIC } >= LearningRules.DIAGNOSTIC_QUESTIONS_PER_TOPIC &&
                    pool.any { it.difficulty == Difficulty.ADVANCED }
            }) { "Недостаточно вопросов диагностики уровня ${level.id}." }
        }

        for (topic in course.topics) {
            require(topic.levelId in levels && validText(topic.title, MAX_TITLE_LENGTH) && topic.order > 0 &&
                topic.theory.size in 1..100 && topic.theory.all { validText(it.text) && validOptionalText(it.code) } &&
                tasksByTopic[topic.id].orEmpty().isNotEmpty()
            ) { "Некорректная или неполная тема ${topic.id}." }
        }
        for (task in course.tasks) {
            require(task.topicId in topics && validText(task.prompt) && validText(task.explanation) &&
                validOptionalText(task.code) && validOptionalText(task.answer) &&
                validOptionalText(task.jdk, MAX_TITLE_LENGTH) &&
                task.criteria.size <= 32 && task.criteria.all { validText(it) } &&
                task.options.size <= MAX_OPTIONS && task.options.all { validText(it) }
            ) { "Некорректное задание ${task.id}." }
            when (task.format) {
                TaskFormat.QUIZ -> requireOptions(task.id, task.options, task.correctOption)
                TaskFormat.CARD -> require(!task.answer.isNullOrBlank() && task.options.isEmpty() &&
                    task.correctOption == null) { "Некорректная карточка ${task.id}." }
                TaskFormat.FREE -> require(!task.answer.isNullOrBlank() && task.criteria.isNotEmpty() &&
                    task.options.isEmpty() && task.correctOption == null) {
                    "Для задания ${task.id} укажите только эталон и критерии."
                }
            }
        }
        for (question in course.diagnostics) {
            require(question.levelId in levels && topics[question.topicId]?.levelId == question.levelId &&
                validText(question.prompt) && validText(question.explanation) &&
                validOptionalText(question.code) && validOptionalText(question.jdk, MAX_TITLE_LENGTH)
            ) { "Некорректный вопрос диагностики ${question.id}." }
            requireOptions(question.id, question.options, question.correctOption)
        }
    }

    internal fun validateSettings(settings: Settings) {
        require(settings.dailyGoal in 1..1000 && settings.reminderHour in 0..23 &&
            settings.reminderMinute in 0..59 && (settings.levelId == null || validId(settings.levelId)) &&
            (settings.lastReminderDate == null || validDate(settings.lastReminderDate))
        ) { "Некорректные настройки обучения." }
    }

    private fun validateBackup(backup: ProgressBackup) {
        // Older releases accepted any positive Int. Keep their export recoverable.
        require(backup.schemaVersion == 1 && backup.courseReleaseVersion > 0) {
            "Версия резервной копии не поддерживается."
        }
        require(backup.attempts.size <= MAX_ATTEMPTS && backup.statuses.size <= MAX_HISTORY_TASKS &&
            backup.reviews.size <= MAX_HISTORY_TASKS && backup.notes.size <= MAX_HISTORY_TASKS
        ) { "Резервная копия содержит слишком много записей." }
        validateSettings(backup.settings)
        requireIds(backup.attempts.map { it.stepId }, "попыток")
        require(backup.attempts.all { attempt ->
            validId(attempt.taskId) && validDate(attempt.date) &&
                (attempt.taskFingerprint == null || fingerprintPattern.matches(attempt.taskFingerprint)) &&
                (attempt.courseReleaseVersion == null || attempt.courseReleaseVersion > 0) &&
                when (attempt.format) {
                    TaskFormat.QUIZ -> attempt.selectedOption != null && attempt.selectedOption in 0 until MAX_OPTIONS &&
                        attempt.rating != Rating.PARTIAL && attempt.draft == null
                    TaskFormat.CARD -> attempt.rating != Rating.PARTIAL &&
                        attempt.selectedOption == null && attempt.draft == null
                    TaskFormat.FREE -> attempt.selectedOption == null &&
                        attempt.draft?.length?.let { it <= LearningRules.MAX_NOTE_LENGTH } == true
                }
        }) { "Некорректные попытки в резервной копии." }
        val lastAttempts = backup.attempts.associateBy { it.taskId }
        require(backup.statuses.size == lastAttempts.size &&
            lastAttempts.all { (id, attempt) -> backup.statuses[id] == LearningRules.statusFor(attempt.rating) }
        ) { "Результаты заданий не совпадают с историей попыток." }
        val completedTaskIds = backup.session?.completedTaskIds.orEmpty()
        require(completedTaskIds.size <= MAX_ATTEMPTS && completedTaskIds.all { it in lastAttempts }) {
            "Некорректная история занятия."
        }
        val completedIds = completedTaskIds.toHashSet()
        require(backup.reviews.keys == backup.statuses.filterValues { it == TaskStatus.REVIEW }.keys &&
            backup.reviews.all { (id, review) ->
                id == review.taskId && validDate(review.availableDate) &&
                    review.otherCompletedIds.size <= MAX_HISTORY_TASKS &&
                    review.otherCompletedIds.all { validId(it) && it != id } &&
                    (review.sessionId == null && review.otherCompletedIds.isEmpty() ||
                        review.sessionId != null && review.sessionId == backup.session?.id &&
                        !backup.session.finished && id in completedIds &&
                        review.otherCompletedIds.all { it in completedIds })
            }
        ) { "Некорректная очередь повторения." }
        require(backup.notes.all { (id, note) -> validId(id) && note.text.length <= LearningRules.MAX_NOTE_LENGTH }) {
            "Некорректные заметки."
        }
        backup.session?.let { session ->
            require(validId(session.id) && (session.topicId == null || validId(session.topicId)) &&
                (!session.finished || session.step == null)
            ) { "Некорректное занятие." }
            session.step?.let { step ->
                require(validId(step.id) && validId(step.taskId) && fingerprintPattern.matches(step.taskFingerprint) &&
                    step.draft.length <= LearningRules.MAX_NOTE_LENGTH &&
                    (step.selectedOption == null || step.selectedOption in 0 until MAX_OPTIONS)
                ) { "Некорректное открытое задание." }
                val matching = backup.attempts.find { it.stepId == step.id }
                require(if (step.phase == StepPhase.RESULT) {
                    matching != null && matching.taskId == step.taskId && step.taskId in completedIds &&
                        matching.rating == step.rating && matching.selectedOption == step.selectedOption &&
                        (matching.draft == null || matching.draft == step.draft)
                } else matching == null && step.rating == null && step.selectedOption == null) {
                    "Открытое задание не соответствует истории попыток."
                }
            }
        }
        val completed = backup.lastDiagnostic
        require(completed == null || completed.finished) { "Последняя диагностика не завершена." }
        require(backup.diagnostic?.finished != true || backup.diagnostic == completed) {
            "Завершённая диагностика отсутствует в результатах."
        }
        val stageSize = LearningRules.DIAGNOSTIC_QUESTIONS_PER_LEVEL
        val maxAnswers = stageSize * LearningRules.DIAGNOSTIC_LEVEL_COUNT
        listOfNotNull(backup.diagnostic, completed).forEach { session ->
            require(validId(session.id) && validId(session.levelId) &&
                (session.courseReleaseVersion == null || session.courseReleaseVersion > 0) &&
                if (session.finished) {
                    session.questionId == null && session.questionFingerprint == null &&
                        session.recommendedLevelId == session.levelId && session.answers.size in stageSize..maxAnswers &&
                        session.answers.size % stageSize == 0
                } else {
                    session.questionId?.let(::validId) == true &&
                        session.questionFingerprint?.let(fingerprintPattern::matches) == true &&
                        !session.passedAll && session.answers.size < maxAnswers
                }
            ) { "Некорректная диагностика." }
            val questionIds = session.answers.map { it.questionId } + listOfNotNull(session.questionId)
            requireIds(questionIds, "вопросов пройденной диагностики")
            require(session.answers.all {
                validId(it.levelId) && validId(it.topicId) && it.selectedOption in 0 until MAX_OPTIONS &&
                    (it.questionFingerprint == null || fingerprintPattern.matches(it.questionFingerprint))
            } && session.previousQuestionIds.size <= maxAnswers && session.previousQuestionIds.all(::validId)
            ) { "Некорректные ответы диагностики." }
            val stages = session.answers.chunked(stageSize)
            val stageLevels = stages.map { it.first().levelId }
            require(stageLevels.size == stageLevels.toSet().size &&
                stages.all { stage -> stage.all { it.levelId == stage.first().levelId } } &&
                stages.dropLast(1).all(LearningRules::diagnosticStagePassed)
            ) { "Некорректный порядок этапов диагностики." }
            val last = stages.lastOrNull().orEmpty()
            if (session.finished) {
                val lastPassed = LearningRules.diagnosticStagePassed(last)
                require(last.first().levelId == session.levelId &&
                    (if (session.passedAll) session.answers.size == maxAnswers && lastPassed else !lastPassed)
                ) { "Некорректный итог диагностики." }
            } else if (last.size == stageSize) {
                require(LearningRules.diagnosticStagePassed(last) && session.levelId !in stageLevels) {
                    "Некорректный следующий этап диагностики."
                }
            } else if (last.isNotEmpty()) {
                require(last.first().levelId == session.levelId) { "Некорректный этап диагностики." }
            }
        }
    }

    private fun requireOptions(id: String, options: List<String>, correct: Int?) {
        require(options.size in 2..MAX_OPTIONS && options.all { validText(it) } &&
            options.map(String::trim).toSet().size == options.size &&
            correct != null && correct in options.indices
        ) { "Некорректные варианты ответа в задании $id." }
    }

    private fun validText(text: String, maxLength: Int = MAX_TEXT_LENGTH) =
        text.length in 1..maxLength && text.isNotBlank()

    private fun validOptionalText(text: String?, maxLength: Int = MAX_TEXT_LENGTH) =
        text == null || text.length <= maxLength

    private fun requireIds(ids: List<String>, label: String) {
        require(ids.all(::validId) && ids.size == ids.toSet().size) { "Недопустимые или повторяющиеся ID $label." }
    }

    private fun validId(id: String): Boolean = idPattern.matches(id)

    private fun validDate(date: String): Boolean = try {
        date.length == 10 && LocalDate.parse(date).year in 1..9999
    } catch (_: DateTimeParseException) {
        false
    }

    internal fun fingerprint(task: Task) = hash(json.encodeToString(task))
    internal fun fingerprint(question: DiagnosticQuestion) = hash(json.encodeToString(question))

    private fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.encodeToByteArray()).joinToString("") { "%02x".format(it) }
}
