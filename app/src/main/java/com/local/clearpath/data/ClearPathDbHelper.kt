package com.local.clearpath.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class ClearPathDbHelper(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_RULES (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                notes TEXT NOT NULL DEFAULT '',
                start_date TEXT NOT NULL,
                start_minute INTEGER NOT NULL,
                duration_minutes INTEGER NOT NULL,
                color_index INTEGER NOT NULL,
                reminder_minutes_before INTEGER,
                recurrence_type TEXT NOT NULL,
                recurrence_interval INTEGER NOT NULL DEFAULT 1,
                weekly_mask INTEGER NOT NULL DEFAULT 0,
                end_date TEXT,
                stopped INTEGER NOT NULL DEFAULT 0,
                reschedule_count INTEGER NOT NULL DEFAULT 0,
                previous_occurrence_id INTEGER REFERENCES $TABLE_OCCURRENCES(id),
                created_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE $TABLE_OCCURRENCES (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                rule_id INTEGER NOT NULL REFERENCES $TABLE_RULES(id) ON DELETE CASCADE,
                occurrence_date TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'PENDING',
                is_deleted INTEGER NOT NULL DEFAULT 0,
                override_title TEXT,
                override_notes TEXT,
                override_start_date TEXT,
                override_start_minute INTEGER,
                override_duration_minutes INTEGER,
                override_color_index INTEGER,
                override_reminder_minutes_before INTEGER,
                override_reminder_enabled INTEGER,
                status_updated_at_millis INTEGER,
                next_rule_id INTEGER REFERENCES $TABLE_RULES(id),
                UNIQUE(rule_id, occurrence_date)
            )
            """.trimIndent()
        )

        // Indexes keep daily/weekly/monthly queries fast across 10+ years of history.
        db.execSQL("CREATE INDEX idx_rules_active_dates ON $TABLE_RULES(stopped, start_date, end_date)")
        db.execSQL("CREATE INDEX idx_rules_prev_occ ON $TABLE_RULES(previous_occurrence_id)")
        db.execSQL("CREATE INDEX idx_occ_rule_date ON $TABLE_OCCURRENCES(rule_id, occurrence_date)")
        db.execSQL("CREATE INDEX idx_occ_override_start ON $TABLE_OCCURRENCES(override_start_date)")
        db.execSQL("CREATE INDEX idx_occ_status ON $TABLE_OCCURRENCES(status, is_deleted)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Explicit, lossless migrations go here when DB_VERSION increases.
    }

    companion object {
        const val DB_NAME = "clearpath.db"
        const val DB_VERSION = 1
        const val TABLE_RULES = "task_rules"
        const val TABLE_OCCURRENCES = "task_occurrences"
    }
}
