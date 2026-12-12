package com.myassistant.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class LogEntry(val id: Long, val time: Long, val heard: String, val actions: String, val spoken: String)

/**
 * The action log: what was heard, what was done, what was spoken. One private SQLite file on the phone.
 * Only the newest [MAX_ROWS] commands are kept, and the owner can delete one entry or everything.
 */
class ActionLog(context: Context) : SQLiteOpenHelper(context.applicationContext, "actionlog.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE log (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, " +
                "heard TEXT NOT NULL, actions TEXT NOT NULL, spoken TEXT NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun add(heard: String, actions: List<String>, spoken: String) {
        val values = ContentValues().apply {
            put("ts", System.currentTimeMillis())
            put("heard", heard.take(500))
            put("actions", actions.joinToString("\n").take(1500))
            put("spoken", spoken.take(800))
        }
        val db = writableDatabase
        db.insert("log", null, values)
        db.execSQL("DELETE FROM log WHERE id NOT IN (SELECT id FROM log ORDER BY id DESC LIMIT $MAX_ROWS)")
    }

    fun recent(limit: Int = 200): List<LogEntry> =
        readableDatabase.query("log", arrayOf("id", "ts", "heard", "actions", "spoken"), null, null, null, null, "id DESC", limit.toString())
            .use { c ->
                buildList {
                    while (c.moveToNext()) add(LogEntry(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4)))
                }
            }

    fun delete(id: Long) { writableDatabase.delete("log", "id = ?", arrayOf(id.toString())) }

    fun clear() { writableDatabase.delete("log", null, null) }

    companion object { const val MAX_ROWS = 500 }
}
