package com.myassistant.device

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.view.KeyEvent
import com.myassistant.actions.ActionResult
import com.myassistant.actions.PhoneActions
import com.myassistant.actions.hasPermission

/**
 * Wi-Fi, Bluetooth, flashlight, Do Not Disturb, brightness, volume and media keys.
 * Android no longer lets normal apps switch Wi-Fi (10+) or Bluetooth (13+) themselves. In those cases the
 * right Settings screen is opened and the result says so plainly, so the assistant never claims it was done.
 */
class SystemToggles(private val context: Context, private val phone: PhoneActions) {
    private val audio get() = context.getSystemService(AudioManager::class.java)

    fun toggle(setting: String, value: String, stream: String): ActionResult {
        return try {
        when (setting.lowercase().trim()) {
            "flashlight", "torch" -> flashlight(isOn(value) ?: return needOnOff("flashlight"))
            "wifi", "wi-fi" -> wifi(isOn(value) ?: return needOnOff("wifi"))
            "bluetooth" -> bluetooth(isOn(value) ?: return needOnOff("bluetooth"))
            "dnd", "do_not_disturb" -> dnd(isOn(value) ?: return needOnOff("dnd"))
            "brightness" -> brightness(value)
            "volume" -> volume(value, stream)
            else -> ActionResult(false, "Supported settings: wifi, bluetooth, flashlight, dnd, brightness, volume.")
        }
    } catch (e: SecurityException) {
        ActionResult(false, "Android refused: ${e.message}")
    }
    }

    private fun isOn(value: String): Boolean? = when (value.lowercase().trim()) {
        "on", "true", "enable", "enabled", "yes", "chalu" -> true
        "off", "false", "disable", "disabled", "no", "band" -> false
        else -> null
    }

    private fun needOnOff(name: String) = ActionResult(false, "value for $name must be on or off.")

    private fun flashlight(on: Boolean): ActionResult {
        val manager = context.getSystemService(CameraManager::class.java)
        return try {
            val id = manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ActionResult(false, "This phone has no flashlight.")
            manager.setTorchMode(id, on)
            ActionResult(true, "Flashlight is ${if (on) "on" else "off"}.")
        } catch (e: CameraAccessException) {
            ActionResult(false, "The flashlight is busy, probably because the camera is in use.")
        }
    }

    @Suppress("DEPRECATION")
    private fun wifi(on: Boolean): ActionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val manager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            return if (manager.setWifiEnabled(on)) ActionResult(true, "Wi-Fi turned ${if (on) "on" else "off"}.")
            else ActionResult(false, "Android did not change Wi-Fi.")
        }
        val opened = phone.start(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY), "Opened the internet panel.")
        return if (opened.ok) {
            ActionResult(false, "Android 10+ does not let apps switch Wi-Fi. The Internet panel is open: the owner must tap the Wi-Fi switch. " +
                "Tell the owner it is NOT switched yet.")
        } else opened
    }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun bluetooth(on: Boolean): ActionResult {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: return ActionResult(false, "This phone has no Bluetooth.")
        val allowed = Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2 &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.hasPermission(Manifest.permission.BLUETOOTH_CONNECT))
        if (allowed) {
            val accepted = if (on) adapter.enable() else adapter.disable()
            return if (accepted) ActionResult(true, "Bluetooth is being turned ${if (on) "on" else "off"}.")
            else ActionResult(false, "Android did not change Bluetooth (it may already be in that state).")
        }
        val opened = phone.start(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "Opened Bluetooth settings.")
        return if (opened.ok) {
            ActionResult(false, "Android 13+ does not let apps switch Bluetooth. Bluetooth settings are open: the owner must tap the switch. " +
                "Tell the owner it is NOT switched yet.")
        } else opened
    }

    private fun dnd(on: Boolean): ActionResult {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.isNotificationPolicyAccessGranted) {
            phone.start(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), "Opened.")
            return ActionResult(false, "Do Not Disturb access is not allowed yet. The access screen is open: the owner must switch " +
                "the assistant on there, then ask again.")
        }
        manager.setInterruptionFilter(
            if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        return ActionResult(true, "Do Not Disturb is ${if (on) "on (priority only: alarms and starred contacts still ring)" else "off"}.")
    }

    private fun brightness(value: String): ActionResult {
        if (!Settings.System.canWrite(context)) {
            phone.start(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")), "Opened."
            )
            return ActionResult(false, "Modify system settings is not allowed yet. The screen is open: the owner must switch it on " +
                "for this app, then ask again.")
        }
        val resolver = context.contentResolver
        val current = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128) * 100 / 255
        val target = when (value.lowercase().trim()) {
            "up", "increase", "badhao" -> current + 20
            "down", "decrease", "kam" -> current - 20
            "max", "full" -> 100
            "min", "low" -> 5
            else -> value.filter { it.isDigit() }.toIntOrNull()
                ?: return ActionResult(false, "value for brightness must be a percentage 0-100, up, down, max or min.")
        }.coerceIn(1, 100)
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, target * 255 / 100)
        return ActionResult(true, "Brightness set to $target%. Automatic brightness is now off.")
    }

    private fun volume(value: String, streamName: String): ActionResult {
        val (stream, name) = when (streamName.lowercase().trim()) {
            "ring", "ringtone", "ringer" -> AudioManager.STREAM_RING to "ringtone"
            "alarm" -> AudioManager.STREAM_ALARM to "alarm"
            "notification" -> AudioManager.STREAM_NOTIFICATION to "notification"
            else -> AudioManager.STREAM_MUSIC to "media"
        }
        val max = audio.getStreamMaxVolume(stream)
        when (val v = value.lowercase().trim()) {
            "up", "increase", "badhao" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "down", "decrease", "kam" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "mute" -> audio.setStreamVolume(stream, 0, AudioManager.FLAG_SHOW_UI)
            "max", "full" -> audio.setStreamVolume(stream, max, AudioManager.FLAG_SHOW_UI)
            else -> {
                val percent = v.filter { it.isDigit() }.toIntOrNull()
                    ?: return ActionResult(false, "value for volume must be a percentage 0-100, up, down, mute or max.")
                audio.setStreamVolume(stream, (percent.coerceIn(0, 100) * max + 50) / 100, AudioManager.FLAG_SHOW_UI)
            }
        }
        val now = audio.getStreamVolume(stream) * 100 / max
        return ActionResult(true, "The $name volume is now about $now%.")
    }

    /** Play, pause, next and previous go to whatever player was used last. Android gives no reply, so it cannot be verified. */
    fun media(action: String): ActionResult {
        val code = when (action.lowercase().trim()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle", "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return ActionResult(false, "action must be play, pause, toggle, next, previous or stop.")
        }
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return ActionResult(true, "Sent '$action' to the current media player. Android does not confirm whether a player reacted.")
    }
}
