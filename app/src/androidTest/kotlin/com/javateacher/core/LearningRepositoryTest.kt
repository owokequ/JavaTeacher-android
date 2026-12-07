package com.javateacher.core

import androidx.room3.Room
import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LearningRepositoryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val name = "learning-migration-test.db"

    @get:Rule
    val migrations = MigrationTestHelper(
        instrumentation = instrumentation,
        databaseClass = LearningDatabase::class,
        driver = BundledSQLiteDriver(),
        file = context.getDatabasePath(name),
    )

    @Test
    fun restoreBeforeCourseInstallationFailsWithoutChangingProgress() = runBlocking {
        val asset = context.assets.open("course.json").use { it.readBytes() }
        val course = PortableFiles.readCourse(asset)
        val backup = PortableFiles.json.encodeToString(
            PortableFiles.progress(LearningState(course, Settings(dailyGoal = 6))),
        ).encodeToByteArray()
        val database = Room.inMemoryDatabaseBuilder<LearningDatabase>(context)
            .setDriver(BundledSQLiteDriver())
            .build()
        try {
            val repository = LearningRepository(database, { asset })
            assertTrue(runCatching { repository.restoreProgress(backup) }.exceptionOrNull() is IllegalStateException)
            repository.initialize()
            assertEquals(Settings(), repository.snapshot.value.settings)
        } finally {
            database.close()
        }
    }

    @Test
    fun migrationImportAndRestorePreserveProgress() = runBlocking {
        context.deleteDatabase(name)
        val asset = context.assets.open("course.json").use { it.readBytes() }
        val course = PortableFiles.readCourse(asset)
        val task = course.tasks.first { it.format == TaskFormat.QUIZ }
        val topic = course.topics.first { it.id == task.topicId }
        val today = LocalDate.of(2026, 12, 3)
        val base = LearningState(course, Settings(topic.levelId, dailyGoal = 6))
        val active = LearningRules.startStudy(base, today, taskId = task.id)
        val incorrectOption = task.options.indices.first { it != task.correctOption }
        val scored = LearningRules.answer(active, today, active.session!!.step!!.id, incorrectOption)
            .copy(notes = mapOf(task.id to Note("Проверить ещё раз", true)))
        val legacyState = scored.copy(attempts = scored.attempts.map {
            it.copy(taskFingerprint = null, courseReleaseVersion = null)
        })
        val progress = PortableFiles.json.encodeToString(PortableFiles.progress(legacyState))
        migrations.createDatabase(1).use { connection ->
            connection.prepare("INSERT INTO local_progress (id,json) VALUES (0,?)").use { statement ->
                statement.bindText(1, progress)
                statement.step()
            }
        }
        migrations.runMigrationsAndValidate(3, listOf(LearningDatabase.ADD_COURSE, LearningDatabase.NORMALIZE_PROGRESS)).close()

        val database = Room.databaseBuilder<LearningDatabase>(context, name)
            .setDriver(BundledSQLiteDriver())
            .addMigrations(LearningDatabase.ADD_COURSE, LearningDatabase.NORMALIZE_PROGRESS)
            .build()
        try {
            val repository = LearningRepository(database, { asset }, today = { today })
            repository.initialize()
            assertEquals(scored, repository.snapshot.value)
            assertEquals(1, LearningRules.statistics(repository.snapshot.value, today).quizTotal)
            assertEquals(0, LearningRules.statistics(repository.snapshot.value, today).unverifiedAttempts)
            val backup = repository.exportProgress()
            val correctedTask = task.copy(explanation = "Уточнённое объяснение.")
            val update = course.copy(
                releaseVersion = course.releaseVersion + 1,
                tasks = course.tasks.map { if (it.id == task.id) correctedTask else it },
            )
            val updateBytes = PortableFiles.json.encodeToString(update).encodeToByteArray()
            val corrupt = "{".encodeToByteArray()
            assertTrue(runCatching { repository.importCourse(corrupt) }.isFailure)
            assertArrayEquals(backup, repository.exportProgress())

            repository.importCourse(updateBytes)
            assertEquals(scored.attempts, repository.snapshot.value.attempts)
            assertEquals(scored.notes, repository.snapshot.value.notes)
            assertEquals(scored.reviews, repository.snapshot.value.reviews)
            assertEquals(scored.statuses, repository.snapshot.value.statuses)
            assertNull(repository.snapshot.value.session!!.step)
            assertNotNull(repository.snapshot.value.notice)

            repository.resetProgress()
            assertTrue(repository.snapshot.value.attempts.isEmpty())
            assertTrue(repository.previewProgress(backup).differentRelease)
            repository.restoreProgress(backup)
            assertEquals(scored.settings, repository.snapshot.value.settings)
            assertEquals(scored.attempts, repository.snapshot.value.attempts)
            assertEquals(scored.reviews, repository.snapshot.value.reviews)
            val restored = repository.exportProgress()
            assertTrue(runCatching { repository.restoreProgress(corrupt) }.isFailure)
            assertArrayEquals(restored, repository.exportProgress())

            val reopened = LearningRepository(database, { asset }, today = { today })
            reopened.initialize()
            assertEquals(update.releaseVersion, reopened.snapshot.value.course!!.releaseVersion)
            assertArrayEquals(restored, reopened.exportProgress())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }
    @Test
    fun olderCourseRequiresConfirmationAndIsRememberedAfterReopening() = runBlocking {
        val asset = context.assets.open("course.json").use { it.readBytes() }
        val base = PortableFiles.readCourse(asset)
        val newer = base.copy(releaseVersion = base.releaseVersion + 1)
        val newerBytes = PortableFiles.json.encodeToString(newer).encodeToByteArray()
        val database = Room.inMemoryDatabaseBuilder<LearningDatabase>(context).setDriver(BundledSQLiteDriver()).build()
        try {
            val repository = LearningRepository(database, { newerBytes })
            repository.initialize()
            val task = base.tasks.first { it.format == TaskFormat.QUIZ }
            repository.startStudy(taskId = task.id)
            repository.answer(repository.snapshot.value.session!!.step!!.id, selectedOption = task.correctOption)
            val previous = repository.snapshot.value.attempts
            assertTrue(runCatching { repository.importCourse(asset) }.isFailure)
            repository.importCourse(asset, allowOlderRelease = true)
            assertEquals(previous, repository.snapshot.value.attempts)
            val reopened = LearningRepository(database, { newerBytes })
            reopened.initialize()
            assertEquals(base.releaseVersion, reopened.snapshot.value.course!!.releaseVersion)
            assertEquals(previous, reopened.snapshot.value.attempts)
            reopened.importCourse(newerBytes)
            assertEquals(newer.releaseVersion, reopened.snapshot.value.course!!.releaseVersion)
        } finally { database.close() }
    }

    @Test
    fun quotaRejectsGrowthWithoutChangingExistingBackup() = runBlocking {
        val asset = context.assets.open("course.json").use { it.readBytes() }
        val database = Room.inMemoryDatabaseBuilder<LearningDatabase>(context).setDriver(BundledSQLiteDriver()).build()
        try {
            val repository = LearningRepository(database, { asset }, backupSizeLimit = 2500)
            repository.initialize()
            val task = repository.snapshot.value.course!!.tasks.first()
            val initialSize = repository.exportProgress().size
            val text = "a".repeat(2500 - initialSize - 120)
            repository.saveNote(task.id, text, true)
            assertTrue(repository.snapshot.value.backupNearLimit)
            val backup = repository.exportProgress()
            assertTrue(runCatching { repository.saveNote(task.id, "b".repeat(2500), true) }.isFailure)
            assertArrayEquals(backup, repository.exportProgress())
            val reopened = LearningRepository(database, { asset }, backupSizeLimit = 2500)
            reopened.initialize()
            assertArrayEquals(backup, reopened.exportProgress())
            reopened.saveNote(task.id, "", false)
            assertTrue(reopened.snapshot.value.notes.isEmpty())
            reopened.restoreProgress(backup)
            assertEquals(text, reopened.snapshot.value.notes.getValue(task.id).text)
            assertArrayEquals(backup, reopened.exportProgress())
        } finally { database.close() }
    }

    @Test
    fun reminderClaimPersistsAcrossRepositoryReopening() = runBlocking {
        val asset = context.assets.open("course.json").use { it.readBytes() }
        val date = LocalDate.of(2026, 12, 3)
        val now = ZonedDateTime.parse("2026-12-04T20:00:00+03:00")
        val database = Room.inMemoryDatabaseBuilder<LearningDatabase>(context).setDriver(BundledSQLiteDriver()).build()
        try {
            val repository = LearningRepository(database, { asset }, today = { date })
            repository.initialize()
            val task = repository.snapshot.value.course!!.tasks.first { it.format == TaskFormat.QUIZ }
            repository.startStudy(taskId = task.id)
            repository.answer(repository.snapshot.value.session!!.step!!.id, selectedOption = task.options.indices.first { it != task.correctOption })
            repository.saveSettings(Settings(reminderEnabled = true))
            assertTrue(repository.claimReminder(now))
            val reopened = LearningRepository(database, { asset }, today = { date })
            reopened.initialize()
            assertEquals(now.toLocalDate().toString(), reopened.snapshot.value.settings.lastReminderDate)
            assertTrue(!reopened.claimReminder(now))
        } finally { database.close() }
    }

    @Test
    fun oversizedLegacyProgressCanBeArchivedWithoutDeletingIt() = runBlocking {
        val asset = context.assets.open("course.json").use { it.readBytes() }
        val database = Room.inMemoryDatabaseBuilder<LearningDatabase>(context).setDriver(BundledSQLiteDriver()).build()
        try {
            val repository = LearningRepository(database, { asset })
            repository.initialize()
            val task = repository.snapshot.value.course!!.tasks.first()
            repository.saveNote(task.id, "старый ответ".repeat(500), true)
            val original = repository.exportProgress()
            // Emulate a pre-upgrade history already exceeding the new local quota.
            val reopened = LearningRepository(database, { asset }, backupSizeLimit = 2500)
            reopened.initialize()
            assertTrue(reopened.snapshot.value.backupArchiveOnly)
            assertTrue(runCatching { reopened.exportProgress() }.isFailure)
            val archive = ByteArrayOutputStream().use { output ->
                reopened.writeArchive(output)
                output.toByteArray()
            }
            assertArrayEquals(original, archive)
            assertEquals(repository.snapshot.value.notes, reopened.snapshot.value.notes)
        } finally { database.close() }
    }

    @Test
    fun trustedLocalLegacyCompatibleAttemptsRemainMasteredButExternalLegacyDoesNot() = runBlocking {
        context.deleteDatabase(name)
        val asset = context.assets.open("course.json").use { it.readBytes() }
        val course = PortableFiles.readCourse(asset)
        val task = course.tasks.first { it.format == TaskFormat.QUIZ }
        val date = LocalDate.of(2026, 12, 3)
        val active = LearningRules.startStudy(LearningState(course), date, taskId = task.id)
        val scored = LearningRules.answer(active, date, active.session!!.step!!.id, selectedOption = task.correctOption)
        val legacy = scored.copy(attempts = scored.attempts.map { it.copy(taskFingerprint = null, courseReleaseVersion = null) })
        val legacyJson = PortableFiles.json.encodeToString(PortableFiles.progress(legacy))
        migrations.createDatabase(2).use { connection ->
            connection.prepare("INSERT INTO local_progress (id,json) VALUES (0,?)").use { statement ->
                statement.bindText(1, legacyJson)
                statement.step()
            }
            connection.prepare("INSERT INTO local_course (id,json) VALUES (0,?)").use { statement ->
                statement.bindText(1, PortableFiles.json.encodeToString(course))
                statement.step()
            }
        }
        migrations.runMigrationsAndValidate(3, listOf(LearningDatabase.NORMALIZE_PROGRESS)).close()
        val database = Room.databaseBuilder<LearningDatabase>(context, name).setDriver(BundledSQLiteDriver())
            .addMigrations(LearningDatabase.NORMALIZE_PROGRESS).build()
        try {
            val repository = LearningRepository(database, { asset }, today = { date })
            repository.initialize()
            val local = LearningRules.statistics(repository.snapshot.value, date)
            assertEquals(1, local.quizCorrect)
            assertEquals(1, local.topicProgress.getValue(task.topicId).correct)
            assertEquals(0, local.unverifiedAttempts)
            repository.restoreProgress(legacyJson.encodeToByteArray())
            val reopened = LearningRepository(database, { asset }, today = { date })
            reopened.initialize()
            val external = LearningRules.statistics(reopened.snapshot.value, date)
            assertEquals(0, external.quizCorrect)
            assertEquals(0, external.topicProgress.getValue(task.topicId).correct)
            assertEquals(1, external.unverifiedAttempts)
            assertEquals(legacy.attempts, reopened.snapshot.value.attempts)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

}
