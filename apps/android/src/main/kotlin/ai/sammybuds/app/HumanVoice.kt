package ai.sammybuds.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import java.io.File

/**
 * A natural, human-sounding voice that runs entirely on the phone (Kokoro neural speech model via sherpa-onnx; free, offline,
 * nothing is sent anywhere). Audio is streamed out while it is still being generated, so it starts speaking quickly.
 * Falls back to Android's built-in voice if the model files are not on the phone.
 */
class HumanVoice(private val ctx: Context) {
    companion object {
        /** Kokoro v0.19 speaker ids: 0 af, 1 af_bella, 2 af_nicole, 3 af_sarah, 4 af_sky, 5 am_adam, 6 am_michael, 7 bf_emma, 8 bf_isabella, 9 bm_george, 10 bm_lewis. */
        const val SPEAKER = 1
        fun dir(ctx: Context) = File(ctx.filesDir, "kokoro")
        fun available(ctx: Context) = File(dir(ctx), "model.int8.onnx").exists() && File(dir(ctx), "voices.bin").exists()
    }
    @Volatile private var tts: OfflineTts? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var gen = 0
    private val lock = Any()

    private fun engine(): OfflineTts? = tts ?: synchronized(lock) {
        tts ?: runCatching {
            val d = dir(ctx).absolutePath
            OfflineTts(null, OfflineTtsConfig(model = OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(model = "$d/model.int8.onnx", voices = "$d/voices.bin", tokens = "$d/tokens.txt", dataDir = "$d/espeak-ng-data"),
                numThreads = 4, debug = false, provider = "cpu"))).also { tts = it }
        }.onFailure { android.util.Log.e("HumanVoice", "load failed", it) }.getOrNull()
    }

    fun say(text: String) {
        val my = ++gen
        stop(keepGen = true)
        Thread({
            val e = engine() ?: return@Thread
            val at = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(e.sampleRate()).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(e.sampleRate() * 4).setTransferMode(AudioTrack.MODE_STREAM).build()
            track = at; at.play()
            // One sentence at a time: the first sentence starts playing while the next is still being generated.
            val parts = text.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
            for (s in parts) {
                if (gen != my) break
                val g = runCatching { e.generate(s, SPEAKER, 1.0f) }.getOrNull() ?: break
                if (gen != my) break
                at.write(g.samples, 0, g.samples.size, AudioTrack.WRITE_BLOCKING)
            }
            runCatching { if (gen == my) { Thread.sleep(250); at.stop() } }
            runCatching { at.release() }; if (track === at) track = null
        }, "human-voice").also { it.isDaemon = true }.start()
    }

    fun stop(keepGen: Boolean = false) { if (!keepGen) gen++; runCatching { track?.pause(); track?.flush(); track?.stop() } }
    val speaking get() = track?.playState == AudioTrack.PLAYSTATE_PLAYING
}
