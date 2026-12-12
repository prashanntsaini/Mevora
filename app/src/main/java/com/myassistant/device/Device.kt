package com.myassistant.device

import android.content.Context
import com.myassistant.actions.PhoneActions
import com.myassistant.data.MemoryStore

/** Everything Phase 5 adds, created once and handed to Tools. */
class Device(context: Context, phone: PhoneActions) {
    val memory = MemoryStore(context)
    val clock = ClockActions(phone)
    val reminders = ReminderScheduler(context.applicationContext, memory)
    val calendar = CalendarActions(context, phone)
    val toggles = SystemToggles(context, phone)
    val appContext: Context = context.applicationContext
}
