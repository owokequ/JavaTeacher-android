package com.javateacher.core

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

// The course is an immutable versioned document; mutable progress is stored in separate rows.
@Entity(tableName = "local_progress")
internal data class ProgressRecord(@PrimaryKey val id: Int = 0, val json: String)

@Entity(tableName = "local_course")
internal data class CourseRecord(@PrimaryKey val id: Int = 0, val json: String)

@Entity(tableName = "course_selection")
internal data class CourseSelectionRecord(
    @PrimaryKey val id: Int = 0,
    val pinned: Boolean,
    val legacyUpgradePending: Boolean = false,
)

@Entity(tableName = "attempts")
internal data class AttemptRecord(@PrimaryKey val ordinal: Int, val taskId: String, val json: String)

@Entity(tableName = "task_statuses")
internal data class StatusRecord(@PrimaryKey val taskId: String, val status: String)

@Entity(tableName = "reviews")
internal data class ReviewRecord(@PrimaryKey val taskId: String, val json: String)

@Entity(tableName = "notes")
internal data class NoteRecord(@PrimaryKey val taskId: String, val text: String, val marked: Boolean)

@Dao
internal interface LearningDao {
    @Query("SELECT json FROM local_progress WHERE id = 0")
    suspend fun progress(): String?

    @Query("SELECT json FROM local_course WHERE id = 0")
    suspend fun course(): String?

    @Query("SELECT * FROM course_selection WHERE id = 0")
    suspend fun courseSelection(): CourseSelectionRecord?

    @Query("SELECT * FROM attempts ORDER BY ordinal")
    suspend fun attempts(): List<AttemptRecord>

    @Query("SELECT * FROM task_statuses ORDER BY taskId")
    suspend fun statuses(): List<StatusRecord>

    @Query("SELECT * FROM reviews ORDER BY taskId")
    suspend fun reviews(): List<ReviewRecord>

    @Query("SELECT * FROM notes ORDER BY taskId")
    suspend fun notes(): List<NoteRecord>

    @Upsert
    suspend fun saveProgress(record: ProgressRecord)
    @Upsert
    suspend fun saveCourse(record: CourseRecord)
    @Upsert
    suspend fun saveCourseSelection(record: CourseSelectionRecord)
    @Upsert
    suspend fun saveAttempts(records: List<AttemptRecord>)
    @Upsert
    suspend fun saveStatuses(records: List<StatusRecord>)
    @Upsert
    suspend fun saveReviews(records: List<ReviewRecord>)
    @Upsert
    suspend fun saveNotes(records: List<NoteRecord>)

    @Query("DELETE FROM attempts WHERE ordinal >= :start")
    suspend fun deleteAttemptsFrom(start: Int)
    @Query("DELETE FROM task_statuses WHERE taskId = :taskId")
    suspend fun deleteStatus(taskId: String)
    @Query("DELETE FROM reviews WHERE taskId = :taskId")
    suspend fun deleteReview(taskId: String)
    @Query("DELETE FROM notes WHERE taskId = :taskId")
    suspend fun deleteNote(taskId: String)
}

@Database(
    entities = [ProgressRecord::class, CourseRecord::class, CourseSelectionRecord::class,
        AttemptRecord::class, StatusRecord::class, ReviewRecord::class, NoteRecord::class],
    version = 3, exportSchema = true,
)
internal abstract class LearningDatabase : RoomDatabase() {
    abstract fun learningDao(): LearningDao

    companion object {
        // Version 1 stored progress for the bundled course. Local course updates have their own row.
        val ADD_COURSE = object : Migration(1, 2) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `local_course` (`id` INTEGER NOT NULL, `json` TEXT NOT NULL, PRIMARY KEY(`id`))",
                )
            }
        }

        val NORMALIZE_PROGRESS = object : Migration(2, 3) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE TABLE IF NOT EXISTS `course_selection` (`id` INTEGER NOT NULL, `pinned` INTEGER NOT NULL, `legacyUpgradePending` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                connection.execSQL("CREATE TABLE IF NOT EXISTS `attempts` (`ordinal` INTEGER NOT NULL, `taskId` TEXT NOT NULL, `json` TEXT NOT NULL, PRIMARY KEY(`ordinal`))")
                connection.execSQL("CREATE TABLE IF NOT EXISTS `task_statuses` (`taskId` TEXT NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`taskId`))")
                connection.execSQL("CREATE TABLE IF NOT EXISTS `reviews` (`taskId` TEXT NOT NULL, `json` TEXT NOT NULL, PRIMARY KEY(`taskId`))")
                connection.execSQL("CREATE TABLE IF NOT EXISTS `notes` (`taskId` TEXT NOT NULL, `text` TEXT NOT NULL, `marked` INTEGER NOT NULL, PRIMARY KEY(`taskId`))")
                val progress = connection.prepare("SELECT json FROM local_progress WHERE id = 0").use { statement ->
                    if (statement.step()) PortableFiles.json.decodeFromString<ProgressBackup>(statement.getText(0)) else null
                } ?: return
                connection.execSQL("INSERT INTO course_selection (id, pinned, legacyUpgradePending) VALUES (0, 0, 1)")
                // Decode legacy data without applying the newer external import policy. A migration
                // must preserve old data, even if it would not be permitted as a new external import.
                progress.attempts.forEachIndexed { index, attempt ->
                    connection.prepare("INSERT INTO attempts (ordinal, taskId, json) VALUES (?, ?, ?)").use { statement ->
                        statement.bindLong(1, index.toLong())
                        statement.bindText(2, attempt.taskId)
                        statement.bindText(3, PortableFiles.json.encodeToString(attempt))
                        statement.step()
                    }
                }
                progress.statuses.forEach { (id, status) ->
                    connection.prepare("INSERT INTO task_statuses (taskId, status) VALUES (?, ?)").use { statement ->
                        statement.bindText(1, id)
                        statement.bindText(2, status.name)
                        statement.step()
                    }
                }
                progress.reviews.forEach { (id, review) ->
                    connection.prepare("INSERT INTO reviews (taskId, json) VALUES (?, ?)").use { statement ->
                        statement.bindText(1, id)
                        statement.bindText(2, PortableFiles.json.encodeToString(review))
                        statement.step()
                    }
                }
                progress.notes.forEach { (id, note) ->
                    connection.prepare("INSERT INTO notes (taskId, text, marked) VALUES (?, ?, ?)").use { statement ->
                        statement.bindText(1, id)
                        statement.bindText(2, note.text)
                        statement.bindLong(3, if (note.marked) 1L else 0L)
                        statement.step()
                    }
                }
                val header = progress.copy(attempts = emptyList(), statuses = emptyMap(), reviews = emptyMap(), notes = emptyMap())
                connection.prepare("UPDATE local_progress SET json = ? WHERE id = 0").use { statement ->
                    statement.bindText(1, PortableFiles.json.encodeToString(header))
                    statement.step()
                }
            }
        }
    }
}
