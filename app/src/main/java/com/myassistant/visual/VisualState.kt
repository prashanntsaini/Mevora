package com.myassistant.visual

import android.content.Context
import android.content.res.Configuration
import com.myassistant.data.VisualTheme

/** What the colourful assistant screen is showing right now. */
enum class VisualState { IDLE, LISTENING, THINKING, SPEAKING, CONFIRMING, ERROR }

object VisualColors {
    /** Auto follows the phone's dark mode; Light and Dark force one. */
    fun isDark(context: Context, theme: VisualTheme): Boolean = when (theme) {
        VisualTheme.DARK -> true
        VisualTheme.LIGHT -> false
        VisualTheme.AUTO ->
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
}

/** One short Hinglish line for the tool that is running, shown under the assistant's name. */
object ToolStatus {
    fun line(tool: String): String = when (tool) {
        "open_app" -> "Opening app…"
        "open_url" -> "Opening link…"
        "youtube_search" -> "Searching YouTube…"
        "search_contact" -> "Finding contact…"
        "phone_call", "whatsapp_call" -> "Preparing call…"
        "send_sms" -> "Preparing SMS…"
        "send_message" -> "Sending message…"
        "end_call" -> "Ending call…"
        "answer_call" -> "Answering call…"
        "speaker_on" -> "Turning speaker on…"
        "open_profile" -> "Opening profile…"
        "read_screen" -> "Reading screen…"
        "click", "long_press" -> "Tapping…"
        "type_text" -> "Typing…"
        "press_enter" -> "Pressing Enter…"
        "scroll", "swipe" -> "Scrolling…"
        "back" -> "Going back…"
        "home" -> "Going home…"
        "wait_for_text" -> "Waiting for screen…"
        "remember" -> "Remembering…"
        "recall" -> "Checking memory…"
        "forget" -> "Removing memory…"
        "save_macro", "delete_macro", "list_macros" -> "Checking macros…"
        "set_alarm" -> "Setting alarm…"
        "set_timer" -> "Starting timer…"
        "create_reminder", "list_reminders", "cancel_reminder" -> "Checking reminders…"
        "add_calendar_event" -> "Adding to calendar…"
        "read_calendar" -> "Checking calendar…"
        "read_notifications" -> "Checking notifications…"
        "toggle_setting" -> "Changing setting…"
        "media_control" -> "Controlling music…"
        "play_store_install" -> "Opening Play Store…"
        "wait_until_installed" -> "Waiting for install…"
        else -> "Working…"
    }
}
