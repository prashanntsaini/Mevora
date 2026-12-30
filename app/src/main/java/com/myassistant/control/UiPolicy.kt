package com.myassistant.control

/** Pure Kotlin safety rules for screen control. Enforced by the app, not by the model. */
object UiPolicy {
    enum class Risk { NONE, SEND, FOLLOW, OTHER }

    /** Apps where delays and daily caps apply. */
    val socialApps = setOf(
        "com.whatsapp", "org.telegram.messenger", "com.instagram.android",
        "com.snapchat.android", "com.linkedin.android"
    )
    val defaultAllowed = socialApps + setOf("com.google.android.youtube", "com.google.android.apps.maps")

    /** Never controllable: these could grant permissions, install software or approve our own questions. */
    fun neverAllowed(packageName: String, ownPackage: String): Boolean =
        packageName == ownPackage || packageName == "android" ||
            packageName == "com.android.systemui" || packageName.endsWith(".settings") ||
            packageName.contains("packageinstaller") || packageName.contains("permissioncontroller") ||
            packageName.contains("securitycenter")

    private val send = setOf("send", "भेजें", "भेजो", "भेजे")
    private val follow = setOf("follow", "connect", "add", "फ़ॉलो", "फॉलो", "जोड़ें")
    private val other = setOf(
        "pay", "buy", "purchase", "install", "delete", "remove", "unfollow", "unfriend", "block", "report",
        "post", "share", "publish", "call", "confirm", "accept", "submit", "order", "book", "subscribe",
        "checkout", "transfer", "कॉल", "logout", "uninstall", "allow", "हटाएं", "खरीदें", "भुगतान"
    )

    private fun words(text: String): List<String> =
        text.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase()
            .split(Regex("[^\\p{L}\\p{M}]+")).filter { it.isNotEmpty() }

    /** What tapping an element might do, judged from its short labels and its view id. */
    fun classify(labels: List<String>, viewId: String): Risk {
        // Long text is content (a message, a post), not a button caption.
        val label = labels.filter { it.length <= 40 }.flatMap { words(it) }.toSet()
        val id = words(viewId.substringAfterLast('/')).toSet()
        return when {
            label.any { it in send } || "send" in id -> Risk.SEND
            label.any { it in follow } || "follow" in id || "connect" in id -> Risk.FOLLOW
            label.any { it in other } || id.any { it == "pay" || it == "delete" || it == "install" } -> Risk.OTHER
            else -> Risk.NONE
        }
    }

    private val price = Regex("[₹$€£]\\s?\\d|\\d\\s?[₹$€£]|\\b(?:rs|inr)\\.?\\s?\\d", RegexOption.IGNORE_CASE)

    /** A button label such as "₹149" or "Buy ₹99": a purchase, not a free install. */
    fun looksLikePrice(label: String) = price.containsMatchIn(label)

    private val secretHint = Regex("(?i)\\b(otp|password|passcode|pin|cvv|one[- ]time)\\b|पासवर्ड|ओटीपी")
    private val code = Regex("(?<![\\d+])\\d{4,8}(?!\\d)")

    fun isSecretField(hint: String, viewId: String) =
        secretHint.containsMatchIn(hint) || secretHint.containsMatchIn(words(viewId).joinToString(" "))

    private val money = Regex("(?i)[₹$€£]|\\b(rs|inr|debit\\w*|credit\\w*|txn|transaction|payment|upi|bank|a/c|card|transfer)\\b|बैंक|भुगतान")

    /** The code in a one-time-password message. Null for anything about money. */
    fun otpIn(text: String): String? =
        if (!secretHint.containsMatchIn(text) || money.containsMatchIn(text)) null else code.find(text)?.value

    /** Hides one-time codes before screen text leaves the phone. */
    fun redact(text: String): String =
        if (secretHint.containsMatchIn(text) || text.contains("verification code", ignoreCase = true))
            code.replace(text, "[hidden]")
        else text

    /** wa.me needs a country code. A bare 10-digit number is taken to be Indian. */
    fun whatsAppDigits(number: String): String? {
        val trimmed = number.trim()
        var digits = trimmed.filter { it.isDigit() }
        if (!trimmed.startsWith("+")) {
            digits = digits.trimStart('0')
            if (digits.length == 10) digits = "91$digits"
        }
        return digits.takeIf { it.length in 11..15 }
    }

    fun isUsername(text: String) = Regex("[A-Za-z0-9._-]{2,60}").matches(text)
}
