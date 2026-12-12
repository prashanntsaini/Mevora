package com.myassistant.actions

import java.net.URLEncoder

object Links {
    private val allowedSchemes = setOf("http", "https", "market", "tg", "geo")

    fun isAllowed(url: String): Boolean {
        val scheme = url.trim().substringBefore(':', "").lowercase()
        return scheme in allowedSchemes
    }

    fun youtubeSearch(query: String): String =
        "https://www.youtube.com/results?search_query=" + URLEncoder.encode(query.trim(), "UTF-8")
}
