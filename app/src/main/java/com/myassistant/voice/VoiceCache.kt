package com.myassistant.voice

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Keeps synthesized phrases ("Theek hai", confirmations...) as raw PCM on disk so repeats play at once, with no
 * network and no quota use. The key covers voice, model, tuning and text, so changing any of them is never stale.
 */
class VoiceCache(context: Context) {
    private val dir = File(context.applicationContext.cacheDir, "voice_cache").apply { mkdirs() }

    companion object {
        const val MAX_BYTES = 40L * 1024 * 1024
        const val MAX_TEXT = 300 // long, one-off replies are not worth the disk space
    }

    fun worthCaching(text: String) = text.length <= MAX_TEXT

    fun key(voiceId: String, tuning: VoiceTuning, text: String): String {
        val raw = "$voiceId|${tuning.modelId}|${"%.2f".format(tuning.stability)}|${"%.2f".format(tuning.similarity)}|$text"
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun get(key: String): File? {
        val f = File(dir, "$key.pcm")
        if (!f.exists() || f.length() <= 0) return null
        f.setLastModified(System.currentTimeMillis()) // recently used phrases survive trimming
        return f
    }

    fun temp(key: String): File = File(dir, "$key.part")

    fun commit(temp: File, key: String) {
        val target = File(dir, "$key.pcm")
        if (temp.length() > 0 && temp.renameTo(target)) trim() else temp.delete()
    }

    fun sizeBytes(): Long = dir.listFiles().orEmpty().sumOf { it.length() }

    fun clear() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    private fun trim() {
        var total = sizeBytes()
        if (total <= MAX_BYTES) return
        for (f in dir.listFiles().orEmpty().sortedBy { it.lastModified() }) {
            if (total <= MAX_BYTES) break
            total -= f.length()
            f.delete()
        }
    }
}
