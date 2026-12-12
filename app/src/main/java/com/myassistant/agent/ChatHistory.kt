package com.myassistant.agent

/** The last few plain-text exchanges, shared by every AI provider so a switch keeps the conversation. */
class ChatHistory {
    private val items = ArrayDeque<Pair<String, String>>()

    fun all(): List<Pair<String, String>> = items.toList()

    fun add(command: String, reply: String) {
        items.addLast(command to reply)
        while (items.size > 6) items.removeFirst()
    }

    fun clear() = items.clear()
}
