package com.myassistant.actions

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

class SmsActions(private val context: Context) {

    fun canSend() = context.hasPermission(Manifest.permission.SEND_SMS)

    /** Sends and waits for the radio to report the result of every part. */
    suspend fun send(number: String, text: String): ActionResult {
        val manager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
        val parts = manager.divideMessage(text)
        val action = "${context.packageName}.SMS_SENT.${UUID.randomUUID()}"
        val done = CompletableDeferred<Boolean>()
        var remaining = parts.size
        var allOk = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (resultCode != Activity.RESULT_OK) allOk = false
                if (--remaining == 0) done.complete(allOk)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val sent = ArrayList(
                parts.indices.map { i ->
                    PendingIntent.getBroadcast(
                        context, i, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE
                    )
                }
            )
            manager.sendMultipartTextMessage(number, null, parts, sent, null)
            return when (withTimeoutOrNull(30_000) { done.await() }) {
                true -> ActionResult(true, "SMS sent.")
                false -> ActionResult(false, "SMS failed. Check signal, balance and the default SIM for SMS.")
                null -> ActionResult(false, "No confirmation from the phone; the SMS may or may not have gone. Do not resend.")
            }
        } catch (e: Exception) {
            return ActionResult(false, "SMS failed: ${e.message}")
        } finally {
            context.unregisterReceiver(receiver)
        }
    }
}
