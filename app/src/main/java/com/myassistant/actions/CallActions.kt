package com.myassistant.actions

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.TelecomManager

@SuppressLint("MissingPermission")
class CallActions(private val context: Context, private val phone: PhoneActions) {
    private val telecom get() = context.getSystemService(TelecomManager::class.java)

    fun call(number: String): ActionResult {
        if (!context.hasPermission(Manifest.permission.CALL_PHONE)) return missing("Phone")
        return phone.start(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)), "Calling $number.")
    }

    fun whatsAppCall(dataId: Long, video: Boolean): ActionResult {
        val uri = ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, dataId)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, whatsAppMime(video))
            .setPackage("com.whatsapp")
        return phone.start(intent, "WhatsApp ${if (video) "video " else ""}call started.")
    }

    @Suppress("DEPRECATION")
    fun end(): ActionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return ActionResult(false, "Ending calls needs Android 9 or newer.")
        }
        if (!context.hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) return missing("Phone")
        return if (telecom.endCall()) ActionResult(true, "Call ended.")
        else ActionResult(false, "No call to end, or the phone refused.")
    }

    @Suppress("DEPRECATION")
    fun answer(): ActionResult {
        if (!context.hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) return missing("Phone")
        telecom.acceptRingingCall()
        return ActionResult(true, "Sent the answer request. This only has an effect if a call is ringing.")
    }

    /** Best effort: Android gives the dialer, not us, control of call audio. */
    @Suppress("DEPRECATION")
    fun speakerOn(): ActionResult {
        if (!context.hasPermission(Manifest.permission.READ_PHONE_STATE)) return missing("Phone")
        if (!telecom.isInCall) return ActionResult(false, "There is no active call.")
        val audio = context.getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audio.availableCommunicationDevices
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?.let { audio.setCommunicationDevice(it) }
        } else {
            audio.isSpeakerphoneOn = true
        }
        return ActionResult(true, "Speaker requested, but it cannot be verified. Ask the owner to tap Speaker if unchanged.")
    }

    private fun missing(name: String) =
        ActionResult(false, "$name permission is missing. The owner can allow it in the Permissions wizard.")

    companion object {
        fun whatsAppMime(video: Boolean) =
            if (video) "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
            else "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
    }
}
