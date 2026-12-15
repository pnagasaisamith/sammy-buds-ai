package ai.sammybuds.app

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Shared pause so other mic users (Talk button, room-loudness meter, calls) can borrow the microphone. */
object WakeState {
    @Volatile var pauseUntil = 0L
    @Volatile var readyAt = 0L
    @Volatile var lastError = ""
    @Volatile var busy = false
    val listening get() = System.currentTimeMillis() - readyAt < 6000
    fun pause(ms: Long) { pauseUntil = System.currentTimeMillis() + ms }
}

/**
 * "Hey Sammy". A small offline speech model (Vosk, runs on the phone, no network) listens continuously for only the words
 * "hey/ok/hi Sammy", so there are no gaps between listening bursts. Audio is analysed in memory and never stored or sent.
 * When it hears the wake word it beeps and Android's recogniser captures the command that follows.
 */
class WakeWord(private val ctx: Context, private val inCall: () -> Boolean, private val onWake: () -> Unit, private val onCommand: (String) -> Unit) {
    private val h = Handler(Looper.getMainLooper())
    @Volatile private var on = false
    private var worker: Thread? = null

    fun start() { if (on) return; on = true; worker = Thread({ run() }, "hey-sammy").also { it.isDaemon = true; it.start() } }
    fun stop() { on = false }

    private fun model(): Model? = runCatching {
        val dst = File(ctx.filesDir, "vosk-model")
        val stamp = File(dst, "uuid")
        val want = ctx.assets.open("model-en-us/uuid").bufferedReader().readText().trim()
        if (!stamp.exists() || stamp.readText().trim() != want) { dst.deleteRecursively(); copyAsset("model-en-us", dst) }
        Model(dst.absolutePath)
    }.onFailure { WakeState.lastError = "Model: ${it.message?.take(40)}"; Auto.log("Hey Sammy: model failed") }.getOrNull()

    private fun copyAsset(path: String, dst: File) {
        val kids = ctx.assets.list(path) ?: emptyArray()
        if (kids.isEmpty()) { dst.parentFile?.mkdirs(); ctx.assets.open(path).use { i -> dst.outputStream().use { o -> i.copyTo(o) } } }
        else { dst.mkdirs(); kids.forEach { copyAsset("$path/$it", File(dst, it)) } }
    }

    private fun run() {
        val m = model() ?: run { android.util.Log.e("HeySammy", "model failed"); return }
        android.util.Log.i("HeySammy", "model ready")
        Auto.log("Hey Sammy is listening")
        val minBuf = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val buf = ShortArray(3200)
        while (on) {
            if (System.currentTimeMillis() < WakeState.pauseUntil || inCall()) { android.util.Log.i("HeySammy", "waiting: paused=${System.currentTimeMillis() < WakeState.pauseUntil} call=${inCall()}"); Thread.sleep(500); continue }
            var woke = false
            var lastTxt = ""
            val ar = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, 16000)) }.getOrNull()
            if (ar == null || ar.state != AudioRecord.STATE_INITIALIZED) { WakeState.lastError = "Mic busy"; runCatching { ar?.release() }; Thread.sleep(2000); continue }
            val rec = Recognizer(m, 16000f, """["hey sammy","hi sammy","ok sammy","okay sammy","sammy","[unk]"]""")
            runCatching {
                ar.startRecording(); WakeState.lastError = ""
                while (on && !woke && System.currentTimeMillis() >= WakeState.pauseUntil && !inCall()) {
                    val n = ar.read(buf, 0, buf.size)
                    if (n <= 0) { Thread.sleep(50); continue }
                    WakeState.readyAt = System.currentTimeMillis()
                    val txt = if (rec.acceptWaveForm(buf, n)) JSONObject(rec.result).optString("text") else JSONObject(rec.partialResult).optString("partial")
                    if (txt.isNotBlank() && txt != lastTxt) { lastTxt = txt; android.util.Log.i("HeySammy", "vosk: $txt") }
                    if (txt.contains("sammy")) woke = true
                }
            }.onFailure { WakeState.lastError = "Mic error"; Thread.sleep(1500) }
            runCatching { ar.stop() }; ar.release(); rec.close()
            android.util.Log.i("HeySammy", "burst ended woke=$woke on=$on")
            if (woke && on) command()
        }
    }

    /** Beep, then capture what you say next with Android's recogniser and hand it on. */
    private fun command() {
        WakeState.busy = true
        runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70).startTone(ToneGenerator.TONE_PROP_ACK, 120) }
        onWake()
        val latch = CountDownLatch(1); var text = ""
        h.post {
            val r = SpeechRecognizer.createSpeechRecognizer(ctx)
            r.setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: Bundle?) { text = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty(); r.destroy(); latch.countDown() }
                override fun onError(error: Int) { r.destroy(); latch.countDown() }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            runCatching {
                r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L))
            }.onFailure { r.destroy(); latch.countDown() }
        }
        latch.await(9, TimeUnit.SECONDS)
        WakeState.busy = false
        android.util.Log.i("HeySammy", "command text: $text")
        val t = text.lowercase().trim().replace(Regex("^(?:hey|hi|ok|okay) sammy[ ,.!?]*"), "")
        if (t.isNotEmpty()) onCommand(t) else Auto.log("Hey Sammy: heard you, but no command")
    }
}
