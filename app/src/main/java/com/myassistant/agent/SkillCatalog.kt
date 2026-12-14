package com.myassistant.agent

/** A switch on the Skills screen. Turning it off hides its tools from the AI and blocks them in the app. */
data class Skill(val id: String, val title: String, val tools: Set<String>)

object SkillCatalog {
    val all = listOf(
        Skill("apps", "Open apps and links, YouTube", setOf("open_app", "open_url", "youtube_search")),
        Skill("calls", "Contacts and calls (SIM, WhatsApp)", setOf("search_contact", "phone_call", "whatsapp_call", "end_call", "answer_call", "speaker_on")),
        Skill("sms", "SMS bhejna", setOf("send_sms")),
        Skill("chat", "Chat messages and profiles (WhatsApp, Telegram, Instagram...)", setOf("send_message", "open_profile")),
        Skill("screen", "Screen control (padhna, tap, type)", setOf("read_screen", "click", "long_press", "type_text", "press_enter", "scroll", "swipe", "back", "home", "wait_for_text")),
        Skill("memory", "Yaaddasht (remember, recall, forget)", setOf("remember", "recall", "forget")),
        Skill("macros", "Macros (ek phrase, kai kaam)", setOf("save_macro", "delete_macro", "list_macros")),
        Skill("alarms", "Alarms and timers", setOf("set_alarm", "set_timer")),
        Skill("reminders", "Reminders", setOf("create_reminder", "list_reminders", "cancel_reminder")),
        Skill("calendar", "Calendar events", setOf("add_calendar_event", "read_calendar")),
        Skill("notifications", "Notifications padhna", setOf("read_notifications")),
        Skill("toggles", "Phone settings and music control", setOf("toggle_setting", "media_control")),
        Skill("playstore", "Install apps from Play Store (screen control must be on)", setOf("play_store_install", "wait_until_installed"))
    )

    fun disabledTools(disabledSkills: Set<String>): Set<String> =
        all.filter { it.id in disabledSkills }.flatMapTo(mutableSetOf()) { it.tools }
}
