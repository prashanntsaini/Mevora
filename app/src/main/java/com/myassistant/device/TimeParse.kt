package com.myassistant.device

import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale

object TimeParse {
    /** "2026-12-13 09:30" (local time of the phone) to epoch milliseconds, or null if it is not in that form. */
    fun parse(text: String): Long? = runCatching {
        LocalDateTime.parse(text.trim().replace(' ', 'T'))
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.getOrNull()

    fun describe(millis: Long): String = SimpleDateFormat("EEE d MMM, h:mm a", Locale.ENGLISH).format(Date(millis))
}
