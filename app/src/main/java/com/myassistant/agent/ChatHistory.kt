package com.myassistant.agent

import org.json.JSONArray
import java.io.File

/** Recent exchanges, saved on the phone so they survive an app restart, and shared by every model. */
class ChatHistory(private val file: File? = null) {
    private val items = ArrayDeque<Pair<String, String>>()

    init {
        runCatching {
            val a = JSONArray(file!!.readText())
            for (i in 0 until a.length()) a.getJSONArray(i).let { items.addLast(it.getString(0) to it.getString(1)) }
        }
    }

    fun all(): List<Pair<String, String>> = items.toList()

    fun add(command: String, reply: String) {
        items.addLast(command to reply)
        // Capped by count and size so free models are not overloaded.
        while (items.size > 30 || (items.size > 1 && items.sumOf { it.first.length + it.second.length } > 16_000)) items.removeFirst()
        save()
    }

    fun clear() {
        items.clear()
        save()
    }

    private fun save() {
        runCatching { file?.writeText(JSONArray(items.map { JSONArray().put(it.first).put(it.second) }).toString()) }
    }
}
