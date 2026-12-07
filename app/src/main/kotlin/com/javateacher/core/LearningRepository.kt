package com.javateacher.core

import android.content.Context
import androidx.room3.Room
import androidx.room3.withWriteTransaction
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.encodeToStream

class LearningRepository internal constructor(
    private val database: LearningDatabase,
    private val bundledCourse: () -> ByteArray,
    private val today: () -> LocalDate = LocalDate::now,
    private val random: Random = Random.Default,
    private val backupSizeLimit: Int = PortableFiles.MAX_BACKUP_BYTES,
) {
    private val lock = Mutex()
    private val mutableSnapshot = MutableStateFlow(LearningState())
    val snapshot = mutableSnapshot.asStateFlow()
    private val dao = database.learningDao()
    private var loaded = false
    @Volatile private var initialized = false
    private var coursePinned = false
    private var legacyUpgradePending = false
    private var legacyRelease: Int? = null
    private var historyBytes = 0L

    suspend fun initialize() {
        if (initialized) return
        mutate(finishLegacyUpgrade = true) { stored ->
            val bundled = PortableFiles.readCourse(bundledCourse())
            // Version 1 did not persist the installed course. Only use the bundled content
            // to verify legacy results if it is the same release recorded by the migration.
            val legacyCourse = stored.course ?: bundled.takeIf { it.releaseVersion == legacyRelease }
            val migrated = if (legacyUpgradePending && legacyCourse != null) {
                verifyLocalLegacy(stored, legacyCourse)
            } else stored
            val current = migrated.course
            if (current == null || !coursePinned && bundled.releaseVersion > current.releaseVersion) {
                PortableFiles.reconcileCourseChange(migrated.copy(course = bundled))
            } else migrated
        }
        initialized = true
    }

    /** One-time upgrade of already trusted app-private history, never external backups.
     * Existing compatible outcomes become verifiable against the installed legacy course.
     * Missing tasks and changed or inconsistent results retain their original history. */
    private fun verifyLocalLegacy(stored: LearningState, course: Course): LearningState {
        val tasks = course.tasks.associateBy { it.id }
        val fingerprints = mutableMapOf<String, String>()
        val questions = course.diagnostics.associateBy { it.id }
        val questionFingerprints = mutableMapOf<String, String>()
        fun diagnostic(session: DiagnosticSession?): DiagnosticSession? {
            if (session == null || session.courseReleaseVersion != null) return session
            val updated = session.copy(
                courseReleaseVersion = course.releaseVersion,
                answers = session.answers.map { answer ->
                    val question = questions[answer.questionId] ?: return session
                    answer.copy(questionFingerprint = questionFingerprints.getOrPut(question.id) { PortableFiles.fingerprint(question) })
                },
            )
            return if (PortableFiles.isVerifiedDiagnostic(course, updated)) updated else session
        }
        return stored.copy(
            attempts = stored.attempts.map { attempt ->
                val task = tasks[attempt.taskId]
                if (attempt.courseReleaseVersion == null && attempt.taskFingerprint == null && task != null &&
                    PortableFiles.isCompatibleAttempt(task, attempt)) {
                    attempt.copy(
                        courseReleaseVersion = course.releaseVersion,
                        taskFingerprint = fingerprints.getOrPut(task.id) { PortableFiles.fingerprint(task) },
                    )
                } else attempt
            },
            diagnostic = diagnostic(stored.diagnostic),
            lastDiagnostic = diagnostic(stored.lastDiagnostic),
        )
    }

    suspend fun chooseLevel(levelId: String) {
        mutate { state ->
            require(state.course?.levels?.any { it.id == levelId } == true) { "Уровень недоступен." }
            state.copy(settings = state.settings.copy(levelId = levelId))
        }
    }

    suspend fun startStudy(
        topicId: String? = null,
        format: TaskFormat? = null,
        taskId: String? = null,
        reviewsOnly: Boolean = false,
    ) {
        mutate { LearningRules.startStudy(it, today(), topicId, format, taskId, reviewsOnly) }
    }

    suspend fun continueStudy() {
        mutate { LearningRules.continueStudy(it, today()) }
    }

    suspend fun endStudy() {
        mutate(transform = LearningRules::endStudy)
    }

    suspend fun draft(stepId: String, text: String) {
        mutate { LearningRules.draft(it, stepId, text) }
    }

    suspend fun reveal(stepId: String) {
        mutate { LearningRules.reveal(it, stepId) }
    }

    suspend fun answer(stepId: String, selectedOption: Int? = null, rating: Rating? = null) {
        mutate { LearningRules.answer(it, today(), stepId, selectedOption, rating) }
    }

    suspend fun startDiagnostic() {
        mutate { LearningRules.startDiagnostic(it, random) }
    }

    suspend fun answerDiagnostic(questionId: String, selectedOption: Int) {
        mutate { LearningRules.answerDiagnostic(it, questionId, selectedOption, random) }
    }

    suspend fun saveNote(taskId: String, text: String, marked: Boolean) {
        require(text.length <= LearningRules.MAX_NOTE_LENGTH) { "Заметка слишком длинная." }
        mutate { state ->
            require(state.course?.tasks?.any { it.id == taskId } == true || taskId in state.notes) {
                "Задание недоступно."
            }
            val notes = if (text.isBlank() && !marked) state.notes - taskId
            else state.notes + (taskId to Note(text, marked))
            state.copy(notes = notes)
        }
    }

    suspend fun saveSettings(settings: Settings) {
        PortableFiles.validateSettings(settings)
        mutate { state ->
            state.copy(settings = settings.copy(
                levelId = state.settings.levelId,
                lastReminderDate = state.settings.lastReminderDate,
            ))
        }
    }

    suspend fun clearNotice() {
        mutate { it.copy(notice = null) }
    }

    suspend fun importCourse(bytes: ByteArray, allowOlderRelease: Boolean = false) {
        check(initialized) { "Сначала дождитесь загрузки курса." }
        val course = withContext(Dispatchers.IO) { PortableFiles.readCourse(bytes) }
        mutate(pinCourse = allowOlderRelease) { state ->
            val current = state.course
            require(current == null || course.releaseVersion > current.releaseVersion || course == current ||
                (allowOlderRelease && course.releaseVersion < current.releaseVersion)) {
                "Для обновления курса увеличьте номер выпуска. Установлен выпуск ${current?.releaseVersion}."
            }
            PortableFiles.reconcileCourseChange(state.copy(course = course, notice = null))
        }
    }

    private fun backup(state: LearningState) = PortableFiles.progress(state).let {
        it.copy(statuses = it.statuses.toSortedMap(), reviews = it.reviews.toSortedMap(), notes = it.notes.toSortedMap())
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun exportProgress(): ByteArray = withContext(Dispatchers.IO) {
        val (progress, capacity) = lock.withLock {
            val state = mutableSnapshot.value
            checkNotNull(state.course) { "Курс ещё загружается." }
            require(!state.backupArchiveOnly) { "Размер старой истории превышает предел восстановления. Сохраните архив JSON." }
            backup(state) to (historyBytes + encodedSize(header(state))).toInt()
        }
        ByteArrayOutputStream(capacity).use { output ->
            PortableFiles.json.encodeToStream(progress, output)
            require(output.size() <= backupSizeLimit) { "Резервная копия превышает допустимый размер." }
            output.toByteArray()
        }
    }

    /** Preserve older oversized progress externally without creating a giant JSON string or byte array.
     * Such an archive may exceed the safe import limit on the current device. */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun writeArchive(output: OutputStream) = withContext(Dispatchers.IO) {
        val progress = lock.withLock {
            val state = mutableSnapshot.value
            checkNotNull(state.course) { "Курс ещё загружается." }
            backup(state)
        }
        PortableFiles.json.encodeToStream(progress, output)
    }

    suspend fun previewProgress(bytes: ByteArray): RestorePreview = withContext(Dispatchers.IO) {
        val backup = PortableFiles.readBackup(bytes)
        lock.withLock {
            val course = checkNotNull(mutableSnapshot.value.course) { "Сначала дождитесь загрузки курса." }
            PortableFiles.preview(PortableFiles.prepareBackup(backup, course, today()), course)
        }
    }

    suspend fun restoreProgress(bytes: ByteArray) {
        check(initialized) { "Сначала дождитесь загрузки курса." }
        val backup = withContext(Dispatchers.IO) { PortableFiles.readBackup(bytes) }
        mutate { state ->
            val course = checkNotNull(state.course) { "Сначала дождитесь загрузки курса." }
            val prepared = PortableFiles.prepareBackup(backup, course, today())
            val preview = PortableFiles.preview(prepared, course)
            val notice = if (preview.differentRelease || preview.missingTaskCount > 0) {
                "Копия из выпуска ${preview.courseReleaseVersion}. Недоступных заданий: ${preview.missingTaskCount}. Их история сохранена."
            } else null
            val restored = PortableFiles.reconcile(PortableFiles.state(course, prepared))
            restored.copy(notice = listOfNotNull(notice, restored.notice).joinToString(" ").ifEmpty { null })
        }
    }

    suspend fun resetProgress() {
        mutate { LearningState(course = it.course) }
    }

    suspend fun claimReminder(now: ZonedDateTime): Boolean {
        var claimed = false
        mutate { state ->
            val updated = LearningRules.claimReminder(state, now) ?: return@mutate state
            claimed = true
            updated
        }
        return claimed
    }

    /** Read the normalized database once. Production uses the singleton repository for all writers. */
    private suspend fun load(): LearningState {
        val course = dao.course()?.let { PortableFiles.json.decodeFromString<Course>(it) }
        val progress = dao.progress()?.let { PortableFiles.json.decodeFromString<ProgressBackup>(it) }
        val selection = dao.courseSelection()
        coursePinned = selection?.pinned == true
        legacyUpgradePending = selection?.legacyUpgradePending == true
        legacyRelease = progress?.courseReleaseVersion
        if (progress == null) return LearningState(course = course)
        return PortableFiles.state(course, progress).copy(
            attempts = dao.attempts().map { PortableFiles.json.decodeFromString(it.json) },
            statuses = dao.statuses().associate { it.taskId to TaskStatus.valueOf(it.status) },
            reviews = dao.reviews().associate { it.taskId to PortableFiles.json.decodeFromString<Review>(it.json) },
            notes = dao.notes().associate { it.taskId to Note(it.text, it.marked) },
        )
    }

    private fun header(state: LearningState) = PortableFiles.progress(state).copy(
        attempts = emptyList(), statuses = emptyMap(), reviews = emptyMap(), notes = emptyMap(),
    )

    private inline fun <reified T> encodedSize(value: T): Long =
        PortableFiles.json.encodeToString(value).encodeToByteArray().size.toLong()

    // Account for every UTF-8 byte in the export, including map keys and delimiters. One extra
    // comma per nonempty collection makes the estimate conservative by at most four bytes.
    private inline fun <reified T> entrySize(id: String, value: T) = encodedSize(id) + encodedSize(value) + 2

    private fun initialHistorySize(state: LearningState): Long =
        state.attempts.sumOf { encodedSize(it) + 1 } +
            state.statuses.entries.sumOf { entrySize(it.key, it.value) } +
            state.reviews.entries.sumOf { entrySize(it.key, it.value) } +
            state.notes.entries.sumOf { entrySize(it.key, it.value) }

    private inline fun <reified T> mapSizeDelta(old: Map<String, T>, new: Map<String, T>): Long {
        if (old === new) return 0
        val removed = old.entries.filter { new[it.key] != it.value }.sumOf { entrySize(it.key, it.value) }
        val added = new.entries.filter { old[it.key] != it.value }.sumOf { entrySize(it.key, it.value) }
        return added - removed
    }

    private fun commonAttempts(old: List<Attempt>, new: List<Attempt>): Int {
        if (old === new) return old.size
        var index = 0
        while (index < minOf(old.size, new.size) && old[index] == new[index]) index++
        return index
    }

    private suspend fun persistChanges(old: LearningState, new: LearningState, common: Int) {
        if (new.course != null && new.course != old.course) {
            dao.saveCourse(CourseRecord(json = PortableFiles.json.encodeToString(new.course)))
        }
        val newHeader = header(new)
        if (new.course != null && (old.course == null || newHeader != header(old))) {
            dao.saveProgress(ProgressRecord(json = PortableFiles.json.encodeToString(newHeader)))
        }
        if (common < old.attempts.size) dao.deleteAttemptsFrom(common)
        if (common < new.attempts.size) {
            val additions = new.attempts.subList(common, new.attempts.size)
            additions.chunked(256).forEachIndexed { chunkIndex, chunk ->
                dao.saveAttempts(chunk.mapIndexed { index, attempt ->
                    AttemptRecord(common + chunkIndex * 256 + index, attempt.taskId, PortableFiles.json.encodeToString(attempt))
                })
            }
        }
        if (old.statuses !== new.statuses) {
            (old.statuses.keys - new.statuses.keys).forEach { dao.deleteStatus(it) }
            new.statuses.entries.filter { old.statuses[it.key] != it.value }.chunked(256).forEach { entries ->
                dao.saveStatuses(entries.map { StatusRecord(it.key, it.value.name) })
            }
        }
        if (old.reviews !== new.reviews) {
            (old.reviews.keys - new.reviews.keys).forEach { dao.deleteReview(it) }
            new.reviews.entries.filter { old.reviews[it.key] != it.value }.chunked(256).forEach { entries ->
                dao.saveReviews(entries.map { ReviewRecord(it.key, PortableFiles.json.encodeToString(it.value)) })
            }
        }
        if (old.notes !== new.notes) {
            (old.notes.keys - new.notes.keys).forEach { dao.deleteNote(it) }
            new.notes.entries.filter { old.notes[it.key] != it.value }.chunked(256).forEach { entries ->
                dao.saveNotes(entries.map { NoteRecord(it.key, it.value.text, it.value.marked) })
            }
        }
    }

    private suspend fun mutate(
        pinCourse: Boolean? = null,
        finishLegacyUpgrade: Boolean = false,
        transform: (LearningState) -> LearningState,
    ) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                withContext(NonCancellable) {
                    if (!loaded) {
                        val stored = database.withWriteTransaction { load() }
                        historyBytes = initialHistorySize(stored)
                        mutableSnapshot.value = stored
                        loaded = true
                    }
                    val old = mutableSnapshot.value
                    val updated = transform(old)
                    val common = commonAttempts(old.attempts, updated.attempts)
                    val updatedHistoryBytes = historyBytes +
                        updated.attempts.subList(common, updated.attempts.size).sumOf { encodedSize(it) + 1 } -
                        old.attempts.subList(common, old.attempts.size).sumOf { encodedSize(it) + 1 } +
                        mapSizeDelta(old.statuses, updated.statuses) + mapSizeDelta(old.reviews, updated.reviews) +
                        mapSizeDelta(old.notes, updated.notes)
                    fun boundedGrowth(before: Int, after: Int, max: Int) = after <= max || after <= before
                    require(boundedGrowth(old.attempts.size, updated.attempts.size, PortableFiles.MAX_ATTEMPTS) &&
                        boundedGrowth(old.statuses.size, updated.statuses.size, PortableFiles.MAX_HISTORY_TASKS) &&
                        boundedGrowth(old.reviews.size, updated.reviews.size, PortableFiles.MAX_HISTORY_TASKS) &&
                        boundedGrowth(old.notes.size, updated.notes.size, PortableFiles.MAX_HISTORY_TASKS)) {
                        "Достигнут предел количества записей. Экспортируйте прогресс перед началом новой истории."
                    }
                    val oldSize = historyBytes + encodedSize(header(old))
                    val newSize = updatedHistoryBytes + encodedSize(header(updated))
                    // Never automatically discard attempts or notes. Stop growing the history before
                    // it exceeds the backup's import limit; allow old databases to shrink safely.
                    require(newSize <= backupSizeLimit || newSize <= oldSize || finishLegacyUpgrade && legacyUpgradePending) {
                        "Достигнут предел размера резервной копии. Экспортируйте прогресс и удалите ненужные заметки или начните новую историю после сохранения копии."
                    }
                    val nextPinned = when {
                        pinCourse == true && (updated.course?.releaseVersion ?: 0) < (old.course?.releaseVersion ?: 0) -> true
                        pinCourse != null && (updated.course?.releaseVersion ?: 0) > (old.course?.releaseVersion ?: 0) -> false
                        else -> coursePinned
                    }
                    val nextLegacyPending = legacyUpgradePending && !finishLegacyUpgrade
                    database.withWriteTransaction {
                        persistChanges(old, updated, common)
                        if (nextPinned != coursePinned || nextLegacyPending != legacyUpgradePending) {
                            dao.saveCourseSelection(CourseSelectionRecord(pinned = nextPinned, legacyUpgradePending = nextLegacyPending))
                        }
                    }
                    historyBytes = updatedHistoryBytes
                    coursePinned = nextPinned
                    legacyUpgradePending = nextLegacyPending
                    val taskCount = maxOf(updated.statuses.size, updated.reviews.size, updated.notes.size)
                    mutableSnapshot.value = updated.copy(
                        backupNearLimit = newSize >= backupSizeLimit * 9L / 10L ||
                            updated.attempts.size >= PortableFiles.MAX_ATTEMPTS * 9 / 10 ||
                            taskCount >= PortableFiles.MAX_HISTORY_TASKS * 9 / 10,
                        backupArchiveOnly = newSize > backupSizeLimit ||
                            updated.attempts.size > PortableFiles.MAX_ATTEMPTS || taskCount > PortableFiles.MAX_HISTORY_TASKS,
                    )
                }
            }
        }
    }

    companion object {
        const val MAX_FILE_BYTES = PortableFiles.MAX_FILE_BYTES
        @Volatile private var instance: LearningRepository? = null

        fun open(context: Context): LearningRepository = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(context: Context): LearningRepository {
            val database = Room.databaseBuilder<LearningDatabase>(context, "java-teacher.db")
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(LearningDatabase.ADD_COURSE, LearningDatabase.NORMALIZE_PROGRESS)
                .build()
            return LearningRepository(database, bundledCourse = {
                context.assets.open("course.json").use { PortableFiles.readBounded(it, MAX_FILE_BYTES) }
            })
        }

    }
}
