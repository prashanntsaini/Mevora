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
        "open_app" -> "App khol raha hoon…"
        "open_url" -> "Link khol raha hoon…"
        "youtube_search" -> "YouTube par dhoondh raha hoon…"
        "search_contact" -> "Contact dhoondh raha hoon…"
        "phone_call", "whatsapp_call" -> "Call lagane ki taiyari…"
        "send_sms" -> "SMS taiyar kar raha hoon…"
        "send_message" -> "Message bhej raha hoon…"
        "end_call" -> "Call kaat raha hoon…"
        "answer_call" -> "Call utha raha hoon…"
        "speaker_on" -> "Speaker on kar raha hoon…"
        "open_profile" -> "Profile khol raha hoon…"
        "read_screen" -> "Screen padh raha hoon…"
        "click", "long_press" -> "Tap kar raha hoon…"
        "type_text" -> "Type kar raha hoon…"
        "press_enter" -> "Enter dabaa raha hoon…"
        "scroll", "swipe" -> "Scroll kar raha hoon…"
        "back" -> "Peeche ja raha hoon…"
        "home" -> "Home par ja raha hoon…"
        "wait_for_text" -> "Screen ka intezaar kar raha hoon…"
        "remember" -> "Yaad rakh raha hoon…"
        "recall" -> "Yaaddasht dekh raha hoon…"
        "forget" -> "Yaaddasht hata raha hoon…"
        "save_macro", "delete_macro", "list_macros" -> "Macro dekh raha hoon…"
        "set_alarm" -> "Alarm laga raha hoon…"
        "set_timer" -> "Timer chala raha hoon…"
        "create_reminder", "list_reminders", "cancel_reminder" -> "Reminder dekh raha hoon…"
        "add_calendar_event" -> "Calendar mein jod raha hoon…"
        "read_calendar" -> "Calendar dekh raha hoon…"
        "read_notifications" -> "Notifications dekh raha hoon…"
        "toggle_setting" -> "Setting badal raha hoon…"
        "media_control" -> "Music control kar raha hoon…"
        "play_store_install" -> "Play Store khol raha hoon…"
        "wait_until_installed" -> "Install hone ka intezaar…"
        else -> "Kaam kar raha hoon…"
    }
}
