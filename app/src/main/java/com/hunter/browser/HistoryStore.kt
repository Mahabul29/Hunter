package com.hunter.browser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Visited pages, newest first. Kept on the phone only. */
class HistoryStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "history.db", null, 1) {

    data class Entry(val id: Long, val url: String, val title: String, val time: Long)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "url TEXT NOT NULL, title TEXT NOT NULL, time INTEGER NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    /** Adds a visit. Visiting the same address again moves it to the top. */
    fun add(url: String, title: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val db = writableDatabase
        db.delete("history", "url = ?", arrayOf(url))
        db.insert("history", null, ContentValues().apply {
            put("url", url)
            put("title", title)
            put("time", System.currentTimeMillis())
        })
        db.execSQL(
            "DELETE FROM history WHERE id NOT IN " +
                "(SELECT id FROM history ORDER BY id DESC LIMIT 2000)"
        )
    }

    fun setTitle(url: String, title: String) {
        writableDatabase.update(
            "history", ContentValues().apply { put("title", title) }, "url = ?", arrayOf(url)
        )
    }

    fun all(): List<Entry> {
        val list = mutableListOf<Entry>()
        readableDatabase.rawQuery(
            "SELECT id, url, title, time FROM history ORDER BY id DESC", null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(Entry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)))
            }
        }
        return list
    }

    fun delete(id: Long) {
        writableDatabase.delete("history", "id = ?", arrayOf(id.toString()))
    }

    fun clear() {
        writableDatabase.delete("history", null, null)
    }
}
