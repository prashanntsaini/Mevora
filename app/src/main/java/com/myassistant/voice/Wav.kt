package com.myassistant.voice

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

const val WAV_HEADER_BYTES = 44

/** Writes 16-bit mono PCM as a standard WAV file, which every voice service accepts. */
fun writeWav(file: File, pcm: ByteArray, sampleRate: Int) {
    val header = ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    header.put("RIFF".toByteArray())
    header.putInt(36 + pcm.size)
    header.put("WAVE".toByteArray())
    header.put("fmt ".toByteArray())
    header.putInt(16)
    header.putShort(1) // PCM
    header.putShort(1) // mono
    header.putInt(sampleRate)
    header.putInt(sampleRate * 2) // byte rate
    header.putShort(2) // block align
    header.putShort(16) // bits per sample
    header.put("data".toByteArray())
    header.putInt(pcm.size)
    file.outputStream().buffered().use {
        it.write(header.array())
        it.write(pcm)
    }
}
