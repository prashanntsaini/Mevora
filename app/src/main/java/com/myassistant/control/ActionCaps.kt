package com.myassistant.control

import android.content.Context
import java.time.LocalDate

/** Counts messages and follows per app per day. */
class ActionCaps(context: Context) {
    private val prefs = context.getSharedPreferences("caps", Context.MODE_PRIVATE)

    private fun key(packageName: String, risk: UiPolicy.Risk) = "${LocalDate.now()}|$packageName|${risk.name}"

    fun used(packageName: String, risk: UiPolicy.Risk) = prefs.getInt(key(packageName, risk), 0)

    fun add(packageName: String, risk: UiPolicy.Risk) {
        val today = LocalDate.now().toString()
        val editor = prefs.edit()
        prefs.all.keys.filterNot { it.startsWith(today) }.forEach { editor.remove(it) }
        editor.putInt(key(packageName, risk), used(packageName, risk) + 1).apply()
    }
}
