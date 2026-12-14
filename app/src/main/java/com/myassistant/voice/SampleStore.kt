package com.myassistant.voice

import android.content.Context
import java.io.File

data class ScriptLine(val language: String, val text: String)

/** The lines the owner reads. Mixed Hindi and English, with varied sounds, so the clone learns both. */
object StudioScript {
    val lines: List<ScriptLine> = listOf(
        ScriptLine("Hello, I am recording my voice so that my assistant can speak like me.", "नमस्ते, मैं अपनी आवाज़ रिकॉर्ड कर रहा हूँ ताकि मेरा असिस्टेंट मेरी ही आवाज़ में जवाब दे सके।"),
        ScriptLine("The weather is lovely today, so let's all go out for tea this evening.", "आज मौसम बहुत अच्छा है, शाम को हम सब मिलकर चाय पीने बाहर चलेंगे।"),
        ScriptLine("Please read all my messages carefully and show me the important ones first.", "कृपया मेरे सारे संदेश ध्यान से पढ़ो, और जो ज़रूरी हों उन्हें सबसे पहले बताओ।"),
        ScriptLine("Set an alarm for six tomorrow morning and remind me to call my mother.", "कल सुबह छह बजे का अलार्म लगा देना, और मुझे याद दिला देना कि माँ को फ़ोन करना है।"),
        ScriptLine("India is a large country where food and language change every few kilometers.", "भारत एक बहुत बड़ा देश है, जहाँ हर कुछ किलोमीटर पर भाषा और खाना बदल जाता है।"),
        ScriptLine("Can you tell me when the next meeting is and who will be attending it?", "क्या तुम बता सकते हो कि अगली बैठक कब है, और उसमें कौन-कौन आ रहा है?"),
        ScriptLine("English", "Hello, this is my own voice. I am reading these lines slowly and clearly so the assistant can learn how I speak."),
        ScriptLine("English", "Please open the map, find the nearest petrol pump, and tell me how long it will take to get there."),
        ScriptLine("English", "I usually start my day with a cup of tea, a quick look at the news, and a walk around the block."),
        ScriptLine("English", "Could you remind me to send the report before five o'clock, and also to buy milk on the way home?"),
        ScriptLine("Hinglish", "Hey, today's plan has changed a little, I will reach home by seven in the evening."),
        ScriptLine("Hinglish", "Tell Rahul to confirm the meeting time, or we will all be late."),
        ScriptLine("Hinglish", "I think this idea is quite good, let's check the budget once and then get started."),
        ScriptLine("Hinglish", "Thank you so much for doing this. See you tomorrow, take care until then.")
    )
}

/** The owner's recorded clips, one WAV per script line, inside the app's private storage. */
class SampleStore(context: Context) {
    private val dir = File(context.applicationContext.filesDir, "voice_samples").apply { mkdirs() }

    fun file(line: Int) = File(dir, "line_${"%02d".format(line)}.wav")

    fun save(line: Int, pcm: ByteArray) = writeWav(file(line), pcm, VoiceRecorder.SAMPLE_RATE)

    fun delete(line: Int) {
        file(line).delete()
    }

    /** Line index to clip length in seconds, for the clips that exist. */
    fun clips(): Map<Int, Float> =
        StudioScript.lines.indices.mapNotNull { i ->
            val f = file(i)
            if (f.exists() && f.length() > WAV_HEADER_BYTES) i to seconds(f) else null
        }.toMap()

    fun files(): List<File> = StudioScript.lines.indices.map { file(it) }.filter { it.exists() }

    fun pcm(line: Int): ByteArray? {
        val f = file(line)
        if (!f.exists() || f.length() <= WAV_HEADER_BYTES) return null
        return f.readBytes().copyOfRange(WAV_HEADER_BYTES, f.length().toInt())
    }

    fun deleteAll() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    private fun seconds(f: File): Float = (f.length() - WAV_HEADER_BYTES) / 2f / VoiceRecorder.SAMPLE_RATE
}
