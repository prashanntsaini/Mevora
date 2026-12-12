package com.myassistant.device

/**
 * Banking, payment and authenticator apps. Their notifications are never stored or read out,
 * because they carry OTPs and balances. There is no per-app override in this phase: always blocked.
 */
object SensitiveApps {
    private val hints = listOf(
        "bank", "paytm", "phonepe", "paisa", "upi", "bhim", "wallet", "sbi", "hdfc", "icici", "axis",
        "kotak", "mobikwik", "freecharge", "authenticator", "yono", "payments", "razorpay", "finance",
        "credit", "loan", "cred.club", "npci"
    )

    fun isSensitive(packageName: String): Boolean {
        val p = packageName.lowercase()
        return hints.any { p.contains(it) }
    }
}
