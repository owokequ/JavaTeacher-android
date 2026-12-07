package com.javateacher.core

import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PortableFilesTest {
    @Test
    fun courseReorderingDropsAnIncompatibleActiveDiagnostic() {
        val course = fixtureCourse()
        val state = LearningRules.startDiagnostic(LearningState(course), Random(10))
        val reordered = course.copy(
            releaseVersion = 2,
            topics = course.topics.map { if (it.levelId == "l1") it.copy(order = 3 - it.order) else it },
        )
        val updated = PortableFiles.reconcile(state.copy(course = reordered))
        assertNull(updated.diagnostic)
        assertNotNull(updated.notice)
    }

    @Test
    fun backupCannotResumeDiagnosticAtAnAdvancedQuestionAfterAnIncorrectAnswer() {
        val course = fixtureCourse()
        val random = Random(21)
        val state = LearningRules.startDiagnostic(LearningState(course), random)
        val firstId = state.diagnostic!!.questionId!!
        val next = LearningRules.answerDiagnostic(state, firstId, selectedOption = 1, random)
        val advanced = course.diagnostics.first { it.topicId == "t1a" && it.difficulty == Difficulty.ADVANCED }
        val invalidSession = next.diagnostic!!.copy(
            questionId = advanced.id,
            questionFingerprint = PortableFiles.fingerprint(advanced),
        )
        val backup = PortableFiles.progress(next.copy(diagnostic = invalidSession))
        val validated = PortableFiles.readBackup(PortableFiles.json.encodeToString(backup).encodeToByteArray())
        val restored = PortableFiles.reconcile(PortableFiles.state(course, validated))
        assertNull(restored.diagnostic)
        assertNotNull(restored.notice)
        assertEquals(next.diagnostic, PortableFiles.reconcile(next).diagnostic)
    }

    @Test
    fun backupCannotResumeAtHigherStageAfterFailingPreviousStage() {
        val course = fixtureCourse()
        val random = Random(19)
        var state = LearningRules.startDiagnostic(LearningState(course), random)
        repeat(4) {
            state = LearningRules.answerDiagnostic(state, state.diagnostic!!.questionId!!, 1, random)
        }
        val next = course.diagnostics.first { it.topicId == "t2a" && it.difficulty == Difficulty.BASIC }
        val rewritten = state.diagnostic!!.copy(
            levelId = next.levelId,
            questionId = next.id,
            questionFingerprint = PortableFiles.fingerprint(next),
            recommendedLevelId = null,
        )
        val restored = PortableFiles.reconcile(state.copy(diagnostic = rewritten))
        assertNull(restored.diagnostic)
        assertEquals(state.lastDiagnostic, restored.lastDiagnostic)
    }
    @Test
    fun bundledCourseHasAllTopicsAndExercises() {
        val path = sequenceOf(Path.of("content", "course.json"), Path.of("..", "content", "course.json"))
            .first(Files::isRegularFile)
        val course = PortableFiles.readCourse(Files.readAllBytes(path))
        assertEquals(4, course.levels.size)
        assertEquals(8, course.topics.size)
        assertEquals(96, course.tasks.size)
        assertEquals(48, course.diagnostics.size)
        for (topic in course.topics) {
            val counts = course.tasks.filter { it.topicId == topic.id }.groupingBy { it.format }.eachCount()
            assertEquals(mapOf(TaskFormat.QUIZ to 5, TaskFormat.CARD to 4, TaskFormat.FREE to 3), counts)
            assertEquals(6, course.diagnostics.count { it.topicId == topic.id })
        }
    }

    @Test
    fun ignoresNoDuplicateIdsAndRequiresAUsableDiagnosticPool() {
        val course = fixtureCourse()
        val invalidCourses = listOf(
            course.copy(schemaVersion = 2),
            course.copy(tasks = course.tasks + course.tasks.first()),
            course.copy(diagnostics = course.diagnostics.filter { it.difficulty == Difficulty.BASIC }),
            course.copy(tasks = course.tasks.map { it.copy(topicId = "absent") }),
        )
        invalidCourses.forEach {
            assertThrows(IllegalArgumentException::class.java) {
                PortableFiles.readCourse(PortableFiles.json.encodeToString(it).encodeToByteArray())
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            PortableFiles.readBackup("""{"schemaVersion":1,"courseReleaseVersion":1}""".encodeToByteArray())
        }
    }

    @Test
    fun backupPreservesStateAndSafelyClosesAnIncompatibleStep() {
        val course = fixtureCourse()
        var state = LearningRules.startStudy(LearningState(course), LocalDate.of(2026, 12, 3),
            taskId = "t1a-free")
        state = LearningRules.draft(state, state.session!!.step!!.id, "Черновик")
        state = state.copy(settings = Settings("l1", 12), notes = mapOf("t1a-free" to Note("Заметка", true)))
        val backup = PortableFiles.readBackup(
            PortableFiles.json.encodeToString(PortableFiles.progress(state)).encodeToByteArray(),
        )
        assertEquals(state, PortableFiles.reconcile(PortableFiles.state(course, backup)))

        val second = course.copy(releaseVersion = 2, tasks = course.tasks.filter { it.id != "t1a-free" })
        val restored = PortableFiles.reconcile(PortableFiles.state(second, backup))
        assertNull(restored.session!!.step)
        assertNotNull(restored.notice)
        assertEquals(state.notes, restored.notes)
        assertEquals(RestorePreview(1, 1, true), PortableFiles.preview(backup, second))
    }

    @Test
    fun parserRejectsDeepJsonAndMalformedUtf8BeforeDeserialization() {
        val deep = "[".repeat(1000) + "0" + "]".repeat(1000)
        assertThrows(IllegalArgumentException::class.java) {
            PortableFiles.readCourse(deep.encodeToByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            PortableFiles.readCourse(byteArrayOf(0xc0.toByte(), 0xaf.toByte()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PortableFiles.readCourse((PortableFiles.json.encodeToString(fixtureCourse()) + "{}").encodeToByteArray())
        }
    }

    @Test
    fun courseRejectsUnboundedReleaseAndLongFields() {
        val course = fixtureCourse()
        val invalid = listOf(
            course.copy(releaseVersion = Int.MAX_VALUE),
            course.copy(tasks = course.tasks.map { it.copy(prompt = "a".repeat(32_001)) }),
        )
        for (value in invalid) {
            assertThrows(IllegalArgumentException::class.java) {
                PortableFiles.readCourse(PortableFiles.json.encodeToString(value).encodeToByteArray())
            }
        }
    }

    @Test
    fun sameTaskFingerprintRequiresActualQuizResultAndValidActiveStep() {
        val course = fixtureCourse()
        val date = LocalDate.of(2026, 12, 3)
        val initial = LearningRules.startStudy(LearningState(course), date, taskId = "t1a-0")
        val scored = LearningRules.answer(initial, date, initial.session!!.step!!.id, 0)
        val original = PortableFiles.progress(scored)
        val prepared = PortableFiles.prepareBackup(original, course, date)
        assertEquals(original, prepared)

        // Keep a syntactically coherent but fraudulent history and active result:
        // changing both the selected answer and claimed score previously bypassed validation.
        val badAttempt = original.attempts.single().copy(selectedOption = 1)
        val badStep = original.session!!.step!!.copy(selectedOption = 1)
        val forged = original.copy(attempts = listOf(badAttempt),
            session = original.session.copy(step = badStep))
        assertThrows(IllegalArgumentException::class.java) {
            PortableFiles.prepareBackup(forged, course, date)
        }

        val invalidPhase = initial.copy(session = initial.session!!.copy(
            step = initial.session.step!!.copy(phase = StepPhase.REVEALED)))
        assertThrows(IllegalArgumentException::class.java) {
            PortableFiles.prepareBackup(PortableFiles.progress(invalidPhase), course, date)
        }
    }

    @Test
    fun completedDiagnosticCannotClaimUnpassedStagesOrWrongAnswers() {
        val course = fixtureCourse()
        val date = LocalDate.of(2026, 12, 3)
        val random = Random(73)
        var state = LearningRules.startDiagnostic(LearningState(course), random)
        repeat(LearningRules.DIAGNOSTIC_QUESTIONS_PER_LEVEL) {
            state = LearningRules.answerDiagnostic(state, state.diagnostic!!.questionId!!, 1, random)
        }
        val session = state.lastDiagnostic!!
        val original = PortableFiles.progress(state)
        assertEquals(original, PortableFiles.prepareBackup(original, course, date))

        val falsePass = session.copy(passedAll = true)
        val falseAnswer = session.copy(answers = session.answers.mapIndexed { index, answer ->
            if (index == 0) answer.copy(selectedOption = 0) else answer
        })
        for (invalid in listOf(falsePass, falseAnswer)) {
            assertThrows(IllegalArgumentException::class.java) {
                PortableFiles.prepareBackup(original.copy(diagnostic = invalid, lastDiagnostic = invalid), course, date)
            }
        }
    }

    @Test
    fun oldHistoryRemainsAvailableButIsReportedAsUnverified() {
        val course = fixtureCourse()
        val date = LocalDate.of(2026, 12, 3)
        val initial = LearningRules.startStudy(LearningState(course), date, taskId = "t1a-0")
        val scored = LearningRules.answer(initial, date, initial.session!!.step!!.id, 0)
        val original = PortableFiles.progress(scored)
        val changed = course.copy(releaseVersion = 2, tasks = course.tasks.map {
            if (it.id == "t1a-0") it.copy(correctOption = 1) else it
        })
        val prepared = PortableFiles.prepareBackup(original, changed, date)
        assertEquals(original.attempts, prepared.attempts)
        assertEquals(1, PortableFiles.preview(prepared, changed).unverifiedHistoryCount)
        assertNull(PortableFiles.reconcile(PortableFiles.state(changed, prepared)).session!!.step)
    }

    @Test
    fun importedFutureReminderCannotDisableNotifications() {
        val course = fixtureCourse()
        val today = LocalDate.of(2026, 12, 3)
        val backup = PortableFiles.progress(LearningState(course,
            settings = Settings(lastReminderDate = "9999-12-31")))
        assertNull(PortableFiles.prepareBackup(backup, course, today).settings.lastReminderDate)
        val past = backup.copy(settings = Settings(lastReminderDate = today.minusDays(1).toString()))
        assertEquals(past.settings, PortableFiles.prepareBackup(past, course, today).settings)
    }

    @Test
    fun boundedReaderRejectsOneExtraByteAndAcceptsExactLimit() {
        val expected = byteArrayOf(1, 2, 3)
        org.junit.Assert.assertArrayEquals(expected, PortableFiles.readBounded(expected.inputStream(), 3))
        assertThrows(IllegalArgumentException::class.java) {
            PortableFiles.readBounded(expected.inputStream(), 2)
        }
    }

    @Test
    fun importedFutureReviewDateCannotDisableReviewForever() {
        val course = fixtureCourse()
        val today = LocalDate.of(2026, 12, 3)
        val initial = LearningRules.startStudy(LearningState(course), today, taskId = "t1a-0")
        val scored = LearningRules.answer(initial, today, initial.session!!.step!!.id, 1)
        val backup = PortableFiles.progress(scored)
        val delayed = backup.copy(reviews = backup.reviews.mapValues { (_, review) ->
            review.copy(availableDate = "9999-12-31")
        })
        assertEquals(today.plusDays(1).toString(),
            PortableFiles.prepareBackup(delayed, course, today).reviews.getValue("t1a-0").availableDate)
    }

    @Test
    fun claimedCurrentReleaseCannotRemoveOrReplaceTaskFingerprint() {
        val course = fixtureCourse()
        val today = LocalDate.of(2026, 12, 3)
        val initial = LearningRules.startStudy(LearningState(course), today, taskId = "t1a-0")
        val scored = LearningRules.answer(initial, today, initial.session!!.step!!.id, 0)
        val original = PortableFiles.progress(LearningRules.endStudy(scored))
        val attempt = original.attempts.single()
        assertEquals(course.releaseVersion, attempt.courseReleaseVersion)
        for (fingerprint in listOf(null, "0".repeat(64))) {
            val invalid = original.copy(attempts = listOf(attempt.copy(taskFingerprint = fingerprint)))
            assertThrows(IllegalArgumentException::class.java) {
                PortableFiles.prepareBackup(invalid, course, today)
            }
        }

        // Schema-one legacy records do not claim a source release; preserve the
        // historical result but explicitly classify it as unverified.
        val legacy = original.copy(attempts = listOf(attempt.copy(
            taskFingerprint = null, courseReleaseVersion = null)))
        val restored = PortableFiles.prepareBackup(legacy, course, today)
        assertEquals(1, PortableFiles.preview(restored, course).unverifiedHistoryCount)
        assertEquals(legacy.statuses, restored.statuses)
    }

    @Test
    fun rollbackAndAlternateHigherReleaseKeepItsEarlierVariantAsHistory() {
        val first = fixtureCourse()
        val second = first.copy(releaseVersion = 2)
        val today = LocalDate.of(2026, 12, 3)
        val initial = LearningRules.startStudy(LearningState(second), today, taskId = "t1a-0")
        val answered = LearningRules.answer(initial, today, initial.session!!.step!!.id, 0)
        var scored = LearningRules.endStudy(answered)
        val random = Random(21)
        scored = LearningRules.startDiagnostic(scored, random)
        repeat(LearningRules.DIAGNOSTIC_QUESTIONS_PER_LEVEL) {
            scored = LearningRules.answerDiagnostic(scored, scored.diagnostic!!.questionId!!, 1, random)
        }
        val oldAttempt = scored.attempts.single()
        val oldDiagnostic = scored.lastDiagnostic!!
        val rolledBack = PortableFiles.reconcileCourseChange(scored.copy(course = first))
        assertEquals(oldAttempt, rolledBack.attempts.single())
        val alternate = second.copy(
            tasks = second.tasks.map { if (it.id == oldAttempt.taskId) it.copy(correctOption = 1) else it },
            diagnostics = second.diagnostics.map { it.copy(explanation = "Alternate release") },
        )
        val updated = PortableFiles.reconcileCourseChange(rolledBack.copy(course = alternate))
        assertEquals(oldAttempt.copy(courseReleaseVersion = null), updated.attempts.single())
        assertEquals(oldDiagnostic.copy(courseReleaseVersion = null), updated.lastDiagnostic)
        assertEquals(scored.statuses, updated.statuses)
        val backup = PortableFiles.readBackup(
            PortableFiles.json.encodeToString(PortableFiles.progress(updated)).encodeToByteArray(),
        )
        assertEquals(backup, PortableFiles.prepareBackup(backup, alternate, today))
        assertEquals(2, PortableFiles.preview(backup, alternate).unverifiedHistoryCount)
    }
}