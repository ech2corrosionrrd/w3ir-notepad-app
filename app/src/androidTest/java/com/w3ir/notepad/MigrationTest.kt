package com.w3ir.notepad

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.w3ir.notepad.data.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Database migrations against the exported schemas in app/schemas.
 *
 * Only 2 -> 3 is checked: the app shipped under this package (com.w3ir.notepad) started at
 * schema 2, and no exported schema 1 exists (the old package never exported one), so
 * MIGRATION_1_2 cannot be exercised here.
 *
 * Needs a device or emulator: `gradlew connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    private val dbName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun migrate2To4_keepsNotesAndAddsRepeatColumnsAndIndexes() {
        helper.createDatabase(dbName, 2).use { db ->
            db.execSQL(
                """
                INSERT INTO notes (id, content, createdAt, updatedAt, isPinned, isLocked, isDeleted,
                                   deletedAt, tags, colorLabel, reminderAt)
                VALUES (1, 'Мама 12.03.1965 #родина', 100, 200, 1, 0, 0, NULL, '#родина', 3, 5000)
                """.trimIndent()
            )
        }

        helper.runMigrationsAndValidate(dbName, 4, true, *AppDatabase.ALL_MIGRATIONS)

        // And the real Room DAO can read the migrated data
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .build()
        try {
            val note = runBlocking { db.noteDao().getNoteById(1) }!!
            assertEquals("Мама 12.03.1965 #родина", note.content)
            assertEquals(true, note.isPinned)
            assertEquals(3, note.colorLabel)
            assertEquals(5000L, note.reminderAt)
            assertEquals(0, note.reminderRepeat) // existing reminders become one-off
            assertNull(note.reminderAnchor)
        } finally {
            db.close()
        }
    }
}
