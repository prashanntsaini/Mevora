package com.myassistant.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.myassistant.App
import com.myassistant.control.AssistantAccessibilityService

data class ActionResult(val ok: Boolean, val message: String)

const val PLAY_STORE = "com.android.vending"

class PhoneActions(private val context: Context) {
    private data class Installed(val label: String, val packageName: String)

    private fun installedApps(): List<Installed> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0)
            .map { Installed(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.packageName }
    }

    fun openApp(name: String): ActionResult {
        val apps = installedApps()
        val app = AppMatcher.best(name, apps, { it.label })
            ?: return ActionResult(
                false,
                "No installed app matches '$name'. Installed apps: " +
                    apps.map { it.label }.sorted().joinToString(", ")
            )
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
            ?: return ActionResult(false, "${app.label} cannot be launched.")
        return start(intent, "Opened ${app.label}.")
    }

    /** Label of an installed app that is a close match for [name], or null. Strict, so "Telegram X" is not taken for "Telegram". */
    fun installedLabel(name: String): String? =
        AppMatcher.best(name, installedApps(), { it.label }, threshold = 0.9)?.label

    /** Opens the Play Store's app search for [name]. */
    fun openPlayStoreSearch(name: String): ActionResult {
        val uri = Uri.parse("market://search?q=" + java.net.URLEncoder.encode(name.trim(), "UTF-8") + "&c=apps")
        return start(Intent(Intent.ACTION_VIEW, uri).setPackage(PLAY_STORE), "Opened the Play Store search for $name.")
    }

    fun contactName(number: String): String? = runCatching { ContactActions(context).nameFor(number) }.getOrNull()

    fun openUrl(url: String): ActionResult {
        if (!Links.isAllowed(url)) return ActionResult(false, "Only http, https, market, tg and geo links are allowed.")
        return start(Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())), "Opened $url")
    }

    fun start(intent: Intent, success: String): ActionResult {
        // An enabled accessibility service is allowed to open apps from the background.
        if (!(context.applicationContext as App).isInForeground && AssistantAccessibilityService.instance == null) {
            return ActionResult(
                false,
                "Not opened: the assistant is in the background and Android blocks opening another app from there. " +
                    "Ask the owner to come back to the assistant and repeat the command."
            )
        }
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionResult(true, success)
        } catch (e: Exception) {
            ActionResult(false, "Could not open: ${e.message}")
        }
    }
}
