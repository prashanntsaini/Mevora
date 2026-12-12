package com.myassistant.device

import android.content.Intent
import android.provider.AlarmClock
import com.myassistant.actions.ActionResult
import com.myassistant.actions.PhoneActions
import java.util.Calendar

/** Alarms and timers through the phone's own Clock app, so they ring like any other alarm. */
class ClockActions(private val phone: PhoneActions) {

    fun setAlarm(hour: Int, minute: Int, label: String, days: String): ActionResult {
        if (hour !in 0..23 || minute !in 0..59) return ActionResult(false, "hour must be 0-23 and minute 0-59.")
        val repeat = parseDays(days)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label.take(60))
        if (repeat.isNotEmpty()) intent.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(repeat))
        val time = "%02d:%02d".format(hour, minute)
        val result = phone.start(intent, "Alarm set for $time${if (repeat.isEmpty()) "" else ", repeating"}.")
        return if (result.ok) result else ActionResult(false, "Could not set the alarm: ${result.message}")
    }

    fun setTimer(seconds: Int, label: String): ActionResult {
        if (seconds !in 1..86_400) return ActionResult(false, "seconds must be between 1 and 86400.")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label.take(60))
        val result = phone.start(intent, "Timer started for ${describeSeconds(seconds)}.")
        return if (result.ok) result else ActionResult(false, "Could not start the timer: ${result.message}")
    }

    private fun describeSeconds(s: Int): String = when {
        s % 3600 == 0 -> "${s / 3600} hour"
        s % 60 == 0 -> "${s / 60} minute"
        else -> "$s seconds"
    }

    /** "mon,tue", "weekdays" or "daily" to Calendar day numbers. Unknown words are ignored. */
    private fun parseDays(text: String): List<Int> {
        val words = text.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        val result = linkedSetOf<Int>()
        for (word in words) {
            when {
                word == "daily" || word == "everyday" -> return listOf(
                    Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY,
                    Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY
                )
                word == "weekdays" -> result.addAll(listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY))
                word == "weekends" -> result.addAll(listOf(Calendar.SATURDAY, Calendar.SUNDAY))
                word.startsWith("mon") -> result.add(Calendar.MONDAY)
                word.startsWith("tue") -> result.add(Calendar.TUESDAY)
                word.startsWith("wed") -> result.add(Calendar.WEDNESDAY)
                word.startsWith("thu") -> result.add(Calendar.THURSDAY)
                word.startsWith("fri") -> result.add(Calendar.FRIDAY)
                word.startsWith("sat") -> result.add(Calendar.SATURDAY)
                word.startsWith("sun") -> result.add(Calendar.SUNDAY)
            }
        }
        return result.toList()
    }
}
