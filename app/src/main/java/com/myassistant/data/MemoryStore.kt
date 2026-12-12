package com.myassistant.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.myassistant.actions.ContactMatcher

data class Note(val key: String, val value: String)
data class Macro(val trigger: String, val steps: String)
data class Reminder(val id: Long, val text: String, val atMillis: Long)

/**
 * Everything the assistant remembers lives in one private SQLite file on the phone:
 * notes (remember / recall), macros and reminders. Plain SQLite is used instead of Room
 * so the project needs no extra annotation-processor plugin.
 */
class MemoryStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "assistant.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE notes (k TEXT PRIMARY KEY, v TEXT NOT NULL, updated INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE macros (trigger_text TEXT PRIMARY KEY, steps TEXT NOT NULL)")
        db.execSQL("CREATE TABLE reminders (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, at INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    // ---- notes ----

    fun remember(key: String, value: String) {
        val values = ContentValues().apply {
            put("k", key.trim().lowercase().take(60))
            put("v", value.trim().take(300))
            put("updated", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("notes", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun notes(): List<Note> = readableDatabase.query("notes", arrayOf("k", "v"), null, null, null, null, "updated DESC")
        .use { c -> buildList { while (c.moveToNext()) add(Note(c.getString(0), c.getString(1))) } }

    /** Notes whose key or value matches the query, best first. An empty query returns the newest notes. */
    fun recall(query: String, limit: Int = 8): List<Note> {
        val all = notes()
        if (query.isBlank()) return all.take(limit)
        val q = query.trim().lowercase()
        return all.map { note ->
            val contains = note.key.contains(q) || note.value.lowercase().contains(q)
            val score = if (contains) 1.0 else maxOf(ContactMatcher.score(q, note.key), ContactMatcher.score(q, note.value.take(40)))
            note to score
        }.filter { it.second >= 0.7 }.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    fun forget(key: String): Boolean = writableDatabase.delete("notes", "k = ?", arrayOf(key.trim().lowercase())) > 0

    // ---- macros ----

    fun saveMacro(trigger: String, steps: String) {
        val values = ContentValues().apply {
            put("trigger_text", normalizeTrigger(trigger))
            put("steps", steps.trim().take(600))
        }
        writableDatabase.insertWithOnConflict("macros", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun macros(): List<Macro> = readableDatabase.query("macros", arrayOf("trigger_text", "steps"), null, null, null, null, "trigger_text")
        .use { c -> buildList { while (c.moveToNext()) add(Macro(c.getString(0), c.getString(1))) } }

    fun deleteMacro(trigger: String): Boolean =
        writableDatabase.delete("macros", "trigger_text = ?", arrayOf(normalizeTrigger(trigger))) > 0

    /** The macro whose trigger phrase is exactly what the owner said, or null. */
    fun macroFor(spoken: String): Macro? {
        val key = normalizeTrigger(spoken)
        if (key.isEmpty()) return null
        return macros().firstOrNull { it.trigger == key }
    }

    // ---- reminders ----

    fun addReminder(text: String, atMillis: Long): Long {
        val values = ContentValues().apply { put("text", text.trim().take(200)); put("at", atMillis) }
        return writableDatabase.insert("reminders", null, values)
    }

    fun reminders(): List<Reminder> = readableDatabase.query("reminders", arrayOf("id", "text", "at"), null, null, null, null, "at")
        .use { c -> buildList { while (c.moveToNext()) add(Reminder(c.getLong(0), c.getString(1), c.getLong(2))) } }

    fun reminder(id: Long): Reminder? = reminders().firstOrNull { it.id == id }

    fun deleteReminder(id: Long): Boolean = writableDatabase.delete("reminders", "id = ?", arrayOf(id.toString())) > 0

    /** Deletes all saved notes (not macros or reminders). Used by the one-tap delete on the Skills screen. */
    fun clearNotes() { writableDatabase.delete("notes", null, null) }

    companion object {
        fun normalizeTrigger(text: String): String =
            text.lowercase().trim().trimEnd('.', '!', '?', '।', ',')
                .replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), "")
                .replace(Regex("\\s+"), " ").trim()
    }
}
