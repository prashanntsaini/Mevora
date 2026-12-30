package com.myassistant.control

import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.myassistant.App
import android.os.SystemClock
import com.myassistant.device.NotificationStore
import com.myassistant.device.SensitiveApps
import android.view.accessibility.AccessibilityNodeInfo
import com.myassistant.actions.ActionResult
import com.myassistant.actions.PLAY_STORE
import com.myassistant.actions.PhoneActions
import com.myassistant.agent.Confirmer
import com.myassistant.data.Settings
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.random.Random

private const val MAX_NODES = 90
private const val NOT_ENABLED =
    "Screen control is off. The owner must enable the assistant under Accessibility (Permissions wizard)."

class UiController(
    private val context: Context,
    private val phone: PhoneActions,
    private val caps: ActionCaps,
    private val confirmer: Confirmer
) {
    private var settings = Settings()
    private var nodes = listOf<AccessibilityNodeInfo>()
    private var snapshotPackage = ""
    private var socialActions = 0
    private val maxSocialActions = 5
    private var filledOtp = ""

    /** What Mevora says it is doing; shown in the bubble while it works. */
    var statusText = ""

    /** True once screen content has been sent to the model in this command. */
    var screenWasRead = false
        private set

    /** Name of the app the owner asked to install. While set, the Play Store (and only then) may be controlled. */
    var installTarget: String? = null
        private set

    fun newCommand(current: Settings) {
        settings = current
        nodes = emptyList()
        socialActions = 0
        filledOtp = ""
        statusText = ""
        screenWasRead = false
        installTarget = null
    }

    fun beginInstall(appName: String) {
        installTarget = appName
    }

    /** True when the Accessibility service is running. */
    val screenControlOn: Boolean get() = service != null

    /** Text from outside (notifications, calendar) reached the model, so links need the owner's OK like after a screen read. */
    fun markExternalContent() {
        screenWasRead = true
    }

    private val service get() = AssistantAccessibilityService.instance

    fun foregroundApp(): String = service?.lastPackage?.takeIf { it.isNotEmpty() }?.let { label(it) }.orEmpty()

    private fun label(packageName: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)

    private fun blocked(packageName: String): String? = when {
        UiPolicy.neverAllowed(packageName, context.packageName) ->
            "Screen control is never allowed in ${label(packageName)}."
        packageName == PLAY_STORE && installTarget != null -> null
        SensitiveApps.isSensitive(packageName) -> "Banking and payment apps are never controlled."
        settings.controlAllApps -> null
        packageName !in settings.allowedApps ->
            "Screen control is not allowed in ${label(packageName)}. The owner can allow it in Settings."
        else -> null
    }

    private fun root(): AccessibilityNodeInfo? = service?.rootInActiveWindow

    private fun walk(node: AccessibilityNodeInfo, visit: (AccessibilityNodeInfo) -> Unit) {
        visit(node)
        for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, visit) }
    }

    private fun visibleNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> =
        mutableListOf<AccessibilityNodeInfo>().also { list -> walk(root) { if (it.isVisibleToUser) list.add(it) } }

    fun readScreen(): ActionResult {
        if (service == null) return ActionResult(false, NOT_ENABLED)
        val root = root() ?: return ActionResult(false, "The screen cannot be read right now.")
        val packageName = root.packageName?.toString().orEmpty()
        nodes = emptyList()
        blocked(packageName)?.let { return ActionResult(false, it) }
        service?.showOverlay(statusText.ifEmpty { "Mevora is using the phone: ${label(packageName)}" })
        val useful = visibleNodes(root).filter {
            !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank() || it.isClickable || it.isEditable || it.isScrollable
        }.take(MAX_NODES)
        nodes = useful
        snapshotPackage = packageName
        screenWasRead = true
        val array = JSONArray()
        useful.forEachIndexed { index, node ->
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            val flags = listOfNotNull(
                "click".takeIf { node.isClickable },
                "edit".takeIf { node.isEditable },
                "scroll".takeIf { node.isScrollable },
                "password".takeIf { node.isPassword }
            )
            val item = JSONObject().put("i", index)
            val typedCode = node.isEditable && filledOtp.isNotEmpty() &&
                node.text?.toString()?.let { it.isNotEmpty() && it.all(Char::isDigit) && it in filledOtp } == true
            if (!node.isPassword) node.text?.let { item.put("text", if (typedCode) "[hidden]" else UiPolicy.redact(it.toString()).replace(filledOtp.ifEmpty { "\u0000" }, "[hidden]").take(120)) }
            node.contentDescription?.let { item.put("desc", UiPolicy.redact(it.toString()).take(120)) }
            node.viewIdResourceName?.let { item.put("id", it.substringAfterLast('/')) }
            if (flags.isNotEmpty()) item.put("can", flags.joinToString(","))
            item.put("at", "${bounds.centerX()},${bounds.centerY()}")
            array.put(item)
        }
        return ActionResult(true, JSONObject().put("app", label(packageName)).put("nodes", array).toString())
    }

    /** Checks that node [index] still belongs to an allowed app in front. */
    private fun target(index: Int): Pair<AccessibilityNodeInfo?, ActionResult?> {
        if (service == null) return null to ActionResult(false, NOT_ENABLED)
        val node = nodes.getOrNull(index) ?: return null to ActionResult(false, "No such node. Call read_screen again.")
        val current = root()?.packageName?.toString().orEmpty()
        if (current != snapshotPackage || !node.refresh()) {
            return null to ActionResult(false, "The screen changed. Call read_screen again.")
        }
        blocked(current)?.let { return null to ActionResult(false, it) }
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        (context.applicationContext as App).overlayHost.moveNear(bounds.top)
        return node to null
    }

    private fun labels(node: AccessibilityNodeInfo): List<String> {
        val result = mutableListOf<String>()
        walk(node) { child ->
            if (result.size < 6) {
                child.text?.let { result.add(it.toString()) }
                child.contentDescription?.let { result.add(it.toString()) }
            }
        }
        return result
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo, long: Boolean): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        repeat(5) {
            val c = current ?: return null
            if (if (long) c.isLongClickable else c.isClickable) return c
            current = c.parent
        }
        return null
    }

    /** Cap and one-per-command checks, then the owner's confirmation. Null means go ahead. */
    private suspend fun gate(packageName: String, risk: UiPolicy.Risk, hindi: String, english: String): ActionResult? {
        if (risk == UiPolicy.Risk.NONE) return null
        val counted = packageName in UiPolicy.socialApps && (risk == UiPolicy.Risk.SEND || risk == UiPolicy.Risk.FOLLOW)
        if (counted) {
            if (socialActions >= maxSocialActions) {
                return ActionResult(false, "At most $maxSocialActions messages or follows per command.")
            }
            val cap = if (risk == UiPolicy.Risk.SEND) settings.dmCap else settings.followCap
            if (caps.used(packageName, risk) >= cap) {
                return ActionResult(false, "Daily limit of $cap reached for ${label(packageName)}. Warn the owner and stop.")
            }
        }
        if (!confirmer.confirm(hindi, english)) {
            return ActionResult(false, "The owner did not confirm. Do not retry.")
        }
        service?.showOverlay("Mevora is using the phone: ${label(packageName)}")
        // Tapping our banner can briefly make it the active window.
        delay(250)
        return null
    }

    private fun record(packageName: String, risk: UiPolicy.Risk) {
        if (packageName in UiPolicy.socialApps && (risk == UiPolicy.Risk.SEND || risk == UiPolicy.Risk.FOLLOW)) {
            socialActions++
            caps.add(packageName, risk)
        }
    }

    private suspend fun humanDelay(packageName: String) {
        if (packageName in UiPolicy.socialApps) delay(Random.nextLong(250, 600))
    }

    /** Waits only until the screen stops changing, instead of a fixed pause. */
    private suspend fun settle(maxMs: Long = 900) {
        val start = SystemClock.uptimeMillis()
        delay(150)
        while (SystemClock.uptimeMillis() - start < maxMs &&
            SystemClock.uptimeMillis() - (service?.lastChange ?: 0L) < 200
        ) delay(50)
    }

    private suspend fun afterAction(done: String): ActionResult {
        settle()
        val screen = readScreen()
        return ActionResult(true, "$done Screen now: ${screen.message}")
    }

    suspend fun click(index: Int, long: Boolean): ActionResult {
        val (node, problem) = target(index)
        if (node == null) return problem!!
        val packageName = snapshotPackage
        val clickable = clickableAncestor(node, long)
        val labels = labels(node) + clickable?.let { labels(it) }.orEmpty()
        val viewId = listOfNotNull(node.viewIdResourceName, clickable?.viewIdResourceName).joinToString("_") { it.substringAfterLast('/') }
        var risk = UiPolicy.classify(labels, viewId)
        // An unlabelled button in a social app could be anything, so ask.
        if (risk == UiPolicy.Risk.NONE && packageName in UiPolicy.socialApps && labels.isEmpty() && viewId.isEmpty()) {
            risk = UiPolicy.Risk.OTHER
        }
        val name = labels.firstOrNull()?.take(60) ?: viewId.ifEmpty { "unnamed button" }
        val typed = typedText()
        val extra = if (risk == UiPolicy.Risk.SEND && typed.isNotEmpty()) " Message: $typed" else ""
        val installing = packageName == PLAY_STORE && installTarget != null
        // A price on the button means money. That is never done by the assistant.
        if (installing && labels.any { UiPolicy.looksLikePrice(it) }) {
            return ActionResult(false, "This button shows a price, so it would buy something. The assistant never buys. " +
                "Do not tap it; tell the owner the app is paid.")
        }
        val wantedHindi = if (installing) " आपने माँगा: $installTarget। स्क्रीन पर नाम देख लो।" else ""
        val wantedEnglish = if (installing) " You asked for: $installTarget. Check the name on screen." else ""
        gate(
            packageName, risk,
            "${label(packageName)} में '$name' दबाऊँ?$extra$wantedHindi",
            "Tap '$name' in ${label(packageName)}?$extra$wantedEnglish"
        )?.let { return it }
        humanDelay(packageName)
        // Re-check: the screen may have moved while we waited.
        val (again, changed) = target(index)
        if (again == null) return changed!!
        if (risk == UiPolicy.Risk.SEND && typedText() != typed) {
            return ActionResult(false, "The message box changed after confirmation. Nothing was sent.")
        }
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var ok = clickableAncestor(again, long)?.performAction(action) == true
        if (!ok) {
            val b = Rect().also { again.getBoundsInScreen(it) }
            val path = Path().apply { moveTo(b.exactCenterX(), b.exactCenterY()) }
            ok = service?.gesture(path, if (long) 800 else 60) == true
        }
        if (!ok) return ActionResult(false, "The tap did not work.")
        record(packageName, risk)
        return afterAction("Tapped.")
    }

    private fun typedText(): String {
        val root = root() ?: return ""
        val box = visibleNodes(root).firstOrNull { it.isEditable && !it.isPassword } ?: return ""
        return if (box.isShowingHintText) "" else box.text?.toString().orEmpty()
    }

    private fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun isSecret(node: AccessibilityNodeInfo) = node.isPassword ||
        UiPolicy.isSecretField("${node.hintText ?: ""} ${node.contentDescription ?: ""}", node.viewIdResourceName.orEmpty())

    suspend fun typeText(index: Int, text: String): ActionResult {
        val (node, problem) = target(index)
        if (node == null) return problem!!
        if (!node.isEditable) return ActionResult(false, "That element does not accept text.")
        if (isSecret(node)) return ActionResult(false, "The assistant never types passwords, PINs or OTPs.")
        humanDelay(snapshotPackage)
        return if (setText(node, text)) afterAction("Typed.") else ActionResult(false, "Typing failed.")
    }

    /** Types the newest SMS code on the phone itself, after the owner agrees. The model never sees it. */
    suspend fun fillOtp(index: Int): ActionResult {
        val (node, problem) = target(index)
        if (node == null) return problem!!
        if (!node.isEditable || node.isPassword) return ActionResult(false, "That is not an OTP box.")
        var otp = NotificationStore.otp
        for (i in 0 until 60) {
            if (otp != null && System.currentTimeMillis() - otp.time < 180_000) break
            delay(500)
            otp = NotificationStore.otp
        }
        if (otp == null || System.currentTimeMillis() - otp.time >= 180_000) {
            return ActionResult(false, "No new OTP seen. Use wait_for_owner.")
        }
        val app = label(snapshotPackage)
        if (!confirmer.confirm(
                "${otp.sender} से आया OTP $app में भर दूँ? पहले वेबसाइट का पता देख लो।",
                "Fill the OTP from ${otp.sender} into $app? Check the site address first."
            )
        ) return ActionResult(false, "The owner did not confirm. Do not retry.")
        delay(250)
        val (again, changed) = target(index)
        if (again == null) return changed!!
        // Six separate one-digit boxes, or a single box.
        val boxes = nodes.drop(index).filter { it.isEditable && it.maxTextLength == 1 }.take(otp.code.length)
        filledOtp = otp.code
        val ok = if (again.maxTextLength == 1 && boxes.size == otp.code.length) {
            boxes.withIndex().all { (i, box) -> setText(box, otp.code[i].toString()) }
        } else setText(again, otp.code)
        if (!ok) return ActionResult(false, "Could not fill it. Use wait_for_owner.")
        NotificationStore.otp = null
        return ActionResult(true, "OTP filled. Read the screen and continue.")
    }

    /** Presses the keyboard's enter or send key on a text box. */
    suspend fun pressEnter(index: Int): ActionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ActionResult(false, "press_enter needs Android 11.")
        val (node, problem) = target(index)
        if (node == null) return problem!!
        if (isSecret(node)) return ActionResult(false, "The assistant never submits passwords, PINs or OTPs.")
        val packageName = snapshotPackage
        val search = "${node.hintText ?: ""} ${node.viewIdResourceName ?: ""}".contains("search", ignoreCase = true)
        val risk = when {
            search -> UiPolicy.Risk.NONE
            packageName in UiPolicy.socialApps -> UiPolicy.Risk.SEND
            else -> UiPolicy.Risk.OTHER
        }
        val typed = node.text?.toString().orEmpty()
        gate(packageName, risk, "${label(packageName)} में यह भेजूँ: $typed", "Submit in ${label(packageName)}: $typed")
            ?.let { return it }
        humanDelay(packageName)
        val (again, changed) = target(index)
        if (again == null) return changed!!
        if (again.text?.toString().orEmpty() != typed) return ActionResult(false, "The text changed. Nothing was sent.")
        if (!again.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
            return ActionResult(false, "Enter did not work here.")
        }
        record(packageName, risk)
        return afterAction("Pressed enter.")
    }

    /** Swipes inside the middle of the screen, so the notification shade is never pulled down. */
    suspend fun swipe(direction: String): ActionResult {
        val s = service ?: return ActionResult(false, NOT_ENABLED)
        val packageName = root()?.packageName?.toString().orEmpty()
        blocked(packageName)?.let { return ActionResult(false, it) }
        val w = context.resources.displayMetrics.widthPixels.toFloat()
        val h = context.resources.displayMetrics.heightPixels.toFloat()
        val path = Path()
        when (direction) {
            "up" -> { path.moveTo(w / 2, h * 0.7f); path.lineTo(w / 2, h * 0.3f) }
            "down" -> { path.moveTo(w / 2, h * 0.3f); path.lineTo(w / 2, h * 0.7f) }
            "left" -> { path.moveTo(w * 0.8f, h / 2); path.lineTo(w * 0.2f, h / 2) }
            "right" -> { path.moveTo(w * 0.2f, h / 2); path.lineTo(w * 0.8f, h / 2) }
            else -> return ActionResult(false, "direction must be up, down, left or right")
        }
        humanDelay(packageName)
        return if (s.gesture(path, 300)) afterAction("Swiped $direction.") else ActionResult(false, "Swipe failed.")
    }

    suspend fun scroll(index: Int, forward: Boolean): ActionResult {
        val (node, problem) = target(index)
        if (node == null) return problem!!
        humanDelay(snapshotPackage)
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return if (node.performAction(action)) afterAction("Scrolled.") else ActionResult(false, "It cannot scroll further.")
    }

    suspend fun global(action: Int, done: String): ActionResult {
        val s = service ?: return ActionResult(false, NOT_ENABLED)
        if (!s.performGlobalAction(action)) return ActionResult(false, "That did not work.")
        settle()
        return ActionResult(true, done)
    }

    suspend fun waitForText(text: String, seconds: Int): ActionResult {
        if (service == null) return ActionResult(false, NOT_ENABLED)
        repeat(seconds.coerceIn(1, 20) * 5) {
            val root = root()
            val packageName = root?.packageName?.toString().orEmpty()
            if (root != null && blocked(packageName) == null && visibleNodes(root).any {
                    "${it.text ?: ""} ${it.contentDescription ?: ""}".contains(text, ignoreCase = true)
                }
            ) return readScreen()
            delay(200)
        }
        return ActionResult(false, "'$text' did not appear.")
    }

    private fun openInApp(url: String, packageName: String): ActionResult =
        phone.start(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(packageName), "Opened.")

    suspend fun openProfile(app: String, user: String): ActionResult {
        val name = user.trim().removePrefix("@")
        val encoded = URLEncoder.encode(name, "UTF-8")
        val (packageName, url) = when (app) {
            "instagram" -> "com.instagram.android" to "https://www.instagram.com/$encoded/"
            "telegram" -> "org.telegram.messenger" to "tg://resolve?domain=$encoded"
            "snapchat" -> "com.snapchat.android" to "https://www.snapchat.com/add/$encoded"
            "linkedin" -> "com.linkedin.android" to
                if (UiPolicy.isUsername(name)) "https://www.linkedin.com/in/$encoded/"
                else "https://www.linkedin.com/search/results/people/?keywords=$encoded"
            else -> return ActionResult(false, "app must be instagram, telegram, snapchat or linkedin")
        }
        if (app != "linkedin" && !UiPolicy.isUsername(name)) {
            return ActionResult(false, "Need the exact $app username, not '$user'. Ask the owner.")
        }
        blocked(packageName)?.let { return ActionResult(false, it) }
        val opened = openInApp(url, packageName)
        if (!opened.ok) return opened
        delay(500)
        settle(2500)
        return if (service == null) ActionResult(true, "Opened the profile. $NOT_ENABLED") else readScreen()
    }

    private suspend fun waitFor(packageName: String, find: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        repeat(66) {
            val root = root()
            if (root?.packageName?.toString() == packageName) visibleNodes(root).firstOrNull(find)?.let { return it }
            delay(150)
        }
        return null
    }

    /** Opens the chat, types, asks the owner, then taps Send. */
    suspend fun sendMessage(app: String, to: String, text: String): ActionResult {
        if (service == null) return ActionResult(false, NOT_ENABLED)
        val (packageName, url) = when (app) {
            "whatsapp" -> {
                val digits = UiPolicy.whatsAppDigits(to)
                    ?: return ActionResult(false, "For WhatsApp, 'to' must be a phone number from search_contact.")
                "com.whatsapp" to "https://wa.me/$digits?text=" + URLEncoder.encode(text, "UTF-8").replace("+", "%20")
            }
            "telegram", "instagram" -> {
                val user = to.trim().removePrefix("@")
                if (!UiPolicy.isUsername(user)) return ActionResult(false, "Need the exact $app username. Ask the owner.")
                if (app == "telegram") "org.telegram.messenger" to "tg://resolve?domain=$user"
                else "com.instagram.android" to "https://ig.me/m/$user"
            }
            else -> return ActionResult(false, "send_message supports whatsapp, telegram and instagram.")
        }
        blocked(packageName)?.let { return ActionResult(false, it) }
        if (socialActions >= maxSocialActions) return ActionResult(false, "Message limit for this command reached.")
        if (caps.used(packageName, UiPolicy.Risk.SEND) >= settings.dmCap) {
            return ActionResult(false, "Daily message limit of ${settings.dmCap} reached for $app. Warn the owner.")
        }
        val opened = openInApp(url, packageName)
        if (!opened.ok) return opened
        service?.showOverlay("Mevora is using the phone: opening $app chat")
        val box = waitFor(packageName) { it.isEditable && !it.isPassword }
            ?: return ActionResult(false, "No message box appeared. Use read_screen to see what is there.")
        humanDelay(packageName)
        if (!setText(box, text)) return ActionResult(false, "Could not type the message.")
        val who = if (app == "whatsapp") phone.contactName(to) ?: to else to
        gate(
            packageName, UiPolicy.Risk.SEND,
            "स्क्रीन पर चैट देख लो। $who को $app पर भेज दूँ: $text",
            "Check the chat on screen. Send to $who on $app: $text"
        )?.let { return it }
        humanDelay(packageName)
        if (root()?.packageName?.toString() != packageName || !box.refresh() || box.text?.toString() != text) {
            return ActionResult(false, "The chat changed after confirmation. Nothing was sent.")
        }
        val button = waitFor(packageName) {
            it.isClickable && UiPolicy.classify(labels(it), it.viewIdResourceName.orEmpty()) == UiPolicy.Risk.SEND
        } ?: return ActionResult(false, "Send button not found. The message is typed but not sent.")
        if (!button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return ActionResult(false, "Send could not be tapped. The message is typed but not sent.")
        }
        record(packageName, UiPolicy.Risk.SEND)
        delay(1200)
        val cleared = !box.refresh() || box.isShowingHintText || box.text?.toString() != text
        return ActionResult(true, if (cleared) "Message sent." else "Tapped Send, but could not verify it left.")
    }
}
