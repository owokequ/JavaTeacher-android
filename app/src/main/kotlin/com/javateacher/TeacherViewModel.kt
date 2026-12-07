package com.javateacher

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javateacher.core.BackupEncryption
import com.javateacher.core.LearningRepository
import com.javateacher.core.LearningRules
import com.javateacher.core.PortableFiles
import com.javateacher.core.RestorePreview
import com.javateacher.core.StepPhase
import com.javateacher.reminder.configureReminders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class DraftEdit(val stepId: String, val text: String)
internal data class OlderCoursePreview(val installedRelease: Int, val importedRelease: Int)

internal class TeacherViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = LearningRepository.open(application)
    val state = repository.snapshot
    private val resolver: ContentResolver = application.contentResolver
    private val actions = Mutex()
    private val mutableReady = MutableStateFlow(false)
    val ready = mutableReady.asStateFlow()
    private val mutableFeedback = MutableStateFlow<String?>(null)
    val feedback = mutableFeedback.asStateFlow()
    private val mutableRestore = MutableStateFlow<RestorePreview?>(null)
    val restorePending = mutableRestore.asStateFlow()
    private var backupToRestore: ByteArray? = null
    private val mutableUnlockPending = MutableStateFlow(false)
    val unlockPending = mutableUnlockPending.asStateFlow()
    private val mutableUnlockBusy = MutableStateFlow(false)
    val unlockBusy = mutableUnlockBusy.asStateFlow()
    private val mutableUnlockError = MutableStateFlow<String?>(null)
    val unlockError = mutableUnlockError.asStateFlow()
    private var lockedBackup: ByteArray? = null
    private val mutableOlderCourse = MutableStateFlow<OlderCoursePreview?>(null)
    val olderCoursePending = mutableOlderCourse.asStateFlow()
    private var olderCourse: ByteArray? = null
    private var exportArmed = false
    private var exportPassword: CharArray? = null
    private val mutableDraft = MutableStateFlow<DraftEdit?>(null)
    val pendingDraft = mutableDraft.asStateFlow()
    private val mutableDraftFailed = MutableStateFlow(false)
    val draftFailed = mutableDraftFailed.asStateFlow()
    private val mutableActionActive = MutableStateFlow(false)
    val actionActive = mutableActionActive.asStateFlow()
    private var explicitActions = 0
    private var draftTimer: Job? = null

    init {
        reload()
        viewModelScope.launch {
            state.map { it.settings.reminderEnabled }.distinctUntilChanged().collect { enabled ->
                if (ready.value) configureReminders(application, enabled)
            }
        }
    }

    fun reload() = run("Не удалось загрузить курс") {
        try {
            initialize()
            configureReminders(getApplication(), state.value.settings.reminderEnabled)
        } finally {
            mutableReady.value = true
        }
    }

    fun dismissFeedback() {
        mutableFeedback.value = null
    }

    fun run(
        failure: String = "Не удалось выполнить действие",
        onSuccess: () -> Unit = {},
        onComplete: () -> Unit = {},
        action: suspend LearningRepository.() -> Unit,
    ) {
        explicitActions++
        mutableActionActive.value = true
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                actions.withLock {
                    persistDraft()
                    repository.action()
                    onSuccess()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableFeedback.value = error.message?.takeIf { it.any { char -> char in 'А'..'я' } } ?: failure
            } finally {
                explicitActions--
                mutableActionActive.value = explicitActions > 0
                onComplete()
            }
        }
    }

    /** The edit is held in this ViewModel across Activity recreation and written after an idle interval. */
    fun updateDraft(stepId: String, text: String) {
        if (mutableActionActive.value || state.value.session?.step?.let { it.id == stepId && it.phase == StepPhase.QUESTION } != true) return
        mutableDraftFailed.value = false
        mutableDraft.value = DraftEdit(stepId, text.take(LearningRules.MAX_NOTE_LENGTH))
        draftTimer?.cancel()
        draftTimer = viewModelScope.launch {
            delay(350)
            try {
                actions.withLock { persistDraft(untilStable = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableFeedback.value = "Не удалось сохранить черновик"
            }
        }
    }

    private suspend fun persistDraft(untilStable: Boolean = true) {
        do {
            val edit = mutableDraft.value ?: return
            try {
                repository.draft(edit.stepId, edit.text)
                if (mutableDraft.value === edit) {
                    mutableDraft.value = null
                    mutableDraftFailed.value = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableDraftFailed.value = true
                throw error
            }
        } while (untilStable && mutableDraft.value != null)
    }

    fun discardUnsavedDraft() {
        if (!mutableDraftFailed.value || mutableActionActive.value) return
        draftTimer?.cancel()
        mutableDraft.value = null
        mutableDraftFailed.value = false
    }

    /** Leaving an editor waits for the write; failures retain the in-memory edit and current page. */
    fun flushDraft(onSuccess: () -> Unit) {
        if (mutableDraft.value == null) onSuccess()
        else run("Не удалось сохранить черновик", onSuccess = onSuccess) {}
    }

    /** Complete the last edit even when the Activity is being finished and its ViewModel cleared. */
    fun flushDraftOnStop() {
        if (mutableDraft.value == null) return
        draftTimer?.cancel()
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                actions.withLock {
                    try {
                        persistDraft()
                    } catch (_: Exception) {
                        mutableFeedback.value = "Не удалось сохранить черновик"
                    }
                }
            }
        }
    }

    fun changeReminder(enabled: Boolean) = run {
        saveSettings(state.value.settings.copy(reminderEnabled = enabled))
    }

    fun changeReminderTime(hour: Int, minute: Int) = run {
        saveSettings(state.value.settings.copy(reminderHour = hour, reminderMinute = minute))
    }

    fun changeDailyGoal(goal: Int) = run {
        saveSettings(state.value.settings.copy(dailyGoal = goal))
    }

    fun importCourse(uri: Uri) = run("Не удалось прочитать пакет курса") {
        dismissOlderCourse()
        val bytes = readBounded(uri, PortableFiles.MAX_FILE_BYTES)
        val release = withContext(Dispatchers.IO) { PortableFiles.readCourse(bytes).releaseVersion }
        val current = state.value.course?.releaseVersion
        if (current != null && release < current) {
            olderCourse = bytes
            mutableOlderCourse.value = OlderCoursePreview(current, release)
        } else {
            importCourse(bytes)
            mutableFeedback.value = "Курс обновлён"
        }
    }

    fun dismissOlderCourse() {
        olderCourse = null
        mutableOlderCourse.value = null
    }

    fun confirmOlderCourse() {
        val bytes = olderCourse ?: return
        run("Не удалось переключить выпуск курса") {
            if (olderCourse !== bytes) return@run
            importCourse(bytes, allowOlderRelease = true)
            dismissOlderCourse()
            mutableFeedback.value = "Установлен предыдущий выпуск курса. История сохранена."
        }
    }

    fun prepareExport(password: CharArray?) {
        exportPassword?.fill('\u0000')
        exportPassword = password
        exportArmed = true
    }

    fun finishExport(uri: Uri?) {
        val armed = exportArmed
        val password = exportPassword
        exportArmed = false
        exportPassword = null
        if (uri == null || !armed) {
            password?.fill('\u0000')
            if (uri != null) mutableFeedback.value = "Экспорт прерван. Выберите способ защиты заново."
            return
        }
        // Use an explicit prepared mode; never silently fall back to plaintext after process recreation.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                actions.withLock {
                    persistDraft()
                    val plain = repository.exportProgress()
                    withContext(Dispatchers.IO) {
                        val bytes = if (password == null) plain else BackupEncryption.encrypt(plain, password)
                        checkNotNull(resolver.openOutputStream(uri, "wt")) { "Не удалось открыть файл для записи" }
                            .use { it.write(bytes) }
                    }
                    mutableFeedback.value = "Резервная копия сохранена"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableFeedback.value = "Не удалось записать резервную копию"
            } finally {
                password?.fill('\u0000')
            }
        }
    }

    fun exportArchive(uri: Uri) = run("Не удалось записать архив") {
        withContext(Dispatchers.IO) {
            checkNotNull(resolver.openOutputStream(uri, "wt")) { "Не удалось открыть файл для записи" }
                .use { writeArchive(it) }
        }
        mutableFeedback.value = "Архив сохранён"
    }

    fun stageRestore(uri: Uri) = run("Не удалось прочитать резервную копию") {
        dismissRestore()
        val bytes = readBounded(uri, PortableFiles.MAX_BACKUP_BYTES + BackupEncryption.overhead)
        if (BackupEncryption.isEncrypted(bytes)) {
            lockedBackup = bytes
            mutableUnlockPending.value = true
        } else stagePlainBackup(bytes)
    }

    fun unlockBackup(password: CharArray) {
        val encrypted = lockedBackup
        if (encrypted == null || mutableUnlockBusy.value) {
            password.fill('\u0000')
            return
        }
        mutableUnlockBusy.value = true
        mutableUnlockError.value = null
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                actions.withLock {
                    if (lockedBackup !== encrypted) return@withLock
                    val bytes = withContext(Dispatchers.IO) { BackupEncryption.decrypt(encrypted, password) }
                    val preview = repository.previewProgress(bytes)
                    if (lockedBackup !== encrypted) return@withLock
                    backupToRestore = bytes
                    mutableRestore.value = preview
                    lockedBackup = null
                    mutableUnlockPending.value = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (lockedBackup === encrypted) mutableUnlockError.value = "Неверный пароль или повреждённая копия."
            } finally {
                password.fill('\u0000')
                mutableUnlockBusy.value = false
            }
        }
    }

    private suspend fun stagePlainBackup(bytes: ByteArray) {
        val preview = repository.previewProgress(bytes)
        backupToRestore = bytes
        mutableRestore.value = preview
    }

    fun dismissRestore() {
        mutableRestore.value = null
        backupToRestore = null
        mutableUnlockPending.value = false
        mutableUnlockError.value = null
        lockedBackup = null
    }

    fun confirmRestore() {
        val bytes = backupToRestore ?: return
        run("Не удалось восстановить резервную копию") {
            if (backupToRestore !== bytes) return@run
            restoreProgress(bytes)
            dismissRestore()
            mutableFeedback.value = "Прогресс восстановлен"
        }
    }

    private suspend fun readBounded(uri: Uri, limit: Int): ByteArray = withContext(Dispatchers.IO) {
        checkNotNull(resolver.openInputStream(uri)) { "Не удалось открыть файл" }
            .use { PortableFiles.readBounded(it, limit) }
    }

    override fun onCleared() {
        exportPassword?.fill('\u0000')
        exportPassword = null
        super.onCleared()
    }
}

